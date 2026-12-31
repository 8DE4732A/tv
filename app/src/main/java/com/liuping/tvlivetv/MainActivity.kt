package com.liuping.tvlivetv

import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.liuping.tvlivetv.data.ChannelRepository
import com.liuping.tvlivetv.databinding.ActivityMainBinding
import com.liuping.tvlivetv.ui.ChannelAdapter
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView

/**
 * 使用 GeckoView（Firefox 同款引擎）加载 CCTV 官方直播页。
 *
 * 设备是 Android 6 + 系统 WebView 56，缺少 WebAssembly，官方播放器会拒绝播放；
 * GeckoView 自带现代 JS/WASM/MSE 引擎，可以正常解密 cdrm 视频。
 * 外层保留原生频道列表、遥控器切台和状态提示。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: ChannelAdapter
    private lateinit var session: GeckoSession

    private var currentIndex = 0
    private var mainPageLoading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_FULLSCREEN
        )

        adapter = ChannelAdapter(ChannelRepository.channels) { index ->
            selectChannel(index)
        }
        binding.channelList.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            setHasFixedSize(true)
        }

        binding.errorText.setOnClickListener { retryCurrent() }
        setupGeckoView()
        showPanel()
        binding.geckoView.requestFocus()

        selectChannel(0)
        binding.root.postDelayed({
            if (!binding.channelList.hasFocus() && !isFinishing && !isDestroyed) {
                hidePanel()
            }
        }, 4_000L)
    }

    private fun setupGeckoView() {
        val settings = GeckoSessionSettings().apply {
            allowJavascript = true
            userAgentMode = GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
            userAgentOverride = DESKTOP_UA
            viewportMode = GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
            displayMode = GeckoSessionSettings.DISPLAY_MODE_FULLSCREEN
            suspendMediaWhenInactive = true
        }

        session = GeckoSession(settings)

        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                // javascript: 注入也会触发 PageStart，不能覆盖主页面状态。
                if (!url.startsWith("http")) return
                mainPageLoading = true
                binding.loadingOverlay.visibility = View.VISIBLE
                binding.progress.visibility = View.VISIBLE
                binding.errorText.visibility = View.GONE
                binding.statusText.text = getString(R.string.status_connecting)
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                if (mainPageLoading && progress >= 80) {
                    binding.progress.visibility = View.GONE
                }
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (!mainPageLoading) return
                mainPageLoading = false
                binding.progress.visibility = View.GONE
                if (!success) {
                    showError(getString(R.string.error_page_load, getString(R.string.error_network)))
                    return
                }
                binding.statusText.text = getString(R.string.status_live)
                injectPlayerScript()
                binding.geckoView.postDelayed({ injectPlayerScript() }, 1_000L)
                binding.geckoView.postDelayed({ injectPlayerScript() }, 3_000L)
                binding.geckoView.postDelayed({
                    if (!isFinishing && !isDestroyed) {
                        binding.loadingOverlay.visibility = View.GONE
                    }
                }, 800L)
            }
        }

        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny> {
                val uri = request.uri.orEmpty()
                return if (
                    uri.startsWith("http://") ||
                    uri.startsWith("https://") ||
                    uri.startsWith("javascript:") ||
                    uri.startsWith("about:") ||
                    uri.startsWith("data:")
                ) {
                    GeckoResult.allow()
                } else {
                    GeckoResult.deny()
                }
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onFirstContentfulPaint(session: GeckoSession) {
                injectPlayerScript()
            }

            override fun onCrash(session: GeckoSession) {
                showError(getString(R.string.error_browser_crash))
            }

            override fun onKill(session: GeckoSession) {
                showError(getString(R.string.error_browser_kill))
            }
        }

        session.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission
            ): GeckoResult<Int> {
                val value = when (perm.permission) {
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
                    GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                    GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS ->
                        GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW

                    else -> GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
                }
                return GeckoResult.fromValue(value)
            }
        }

        val rt = runtime ?: GeckoRuntime.create(
            applicationContext,
            GeckoRuntimeSettings.Builder()
                .javaScriptEnabled(true)
                .consoleOutput(false)
                .remoteDebuggingEnabled(false)
                .fissionEnabled(false)
                .extensionsProcessEnabled(false)
                .build()
        ).also { runtime = it }

        session.open(rt)

        // SurfaceView 后端比 TextureView 少一次 GPU 合成，在老电视盒子上更流畅。
        binding.geckoView.setViewBackend(GeckoView.BACKEND_SURFACE_VIEW)
        binding.geckoView.setSession(session)
    }

    private fun selectChannel(index: Int) {
        if (index !in ChannelRepository.channels.indices) return

        currentIndex = index
        val channel = ChannelRepository.channels[index]
        adapter.setSelected(index)
        binding.channelList.scrollToPosition(index)
        binding.channelName.text = channel.title
        binding.statusText.text = getString(R.string.status_connecting)
        binding.errorText.visibility = View.GONE
        binding.progress.visibility = View.VISIBLE
        binding.loadingOverlay.visibility = View.VISIBLE

        if (binding.channelList.hasFocus()) {
            focusPlayer()
        }

        mainPageLoading = true
        session.loadUri("https://tv.cctv.com/live/${channel.id}/")

        // 兜底：无论页面状态回调是否异常，加载遮罩最多保留 15 秒。
        binding.root.postDelayed({
            if (!isFinishing && !isDestroyed) {
                binding.loadingOverlay.visibility = View.GONE
            }
        }, 15_000L)
    }

    private fun injectPlayerScript() {
        if (isFinishing || isDestroyed) return
        loadJs(JS_PLAYER)
    }

    private fun loadJs(script: String) {
        if (isFinishing || isDestroyed) return
        val uri = "javascript:" + Uri.encode(script)
        session.load(
            GeckoSession.Loader()
                .uri(uri)
                .flags(
                    GeckoSession.LOAD_FLAGS_REPLACE_HISTORY or
                        GeckoSession.LOAD_FLAGS_BYPASS_CLASSIFIER
                )
        )
    }

    private fun togglePlayPause() {
        loadJs(JS_TOGGLE_PLAY)
    }

    private fun play() {
        loadJs(JS_PLAY)
    }

    private fun pause() {
        loadJs(JS_PAUSE)
    }

    private fun showError(message: String) {
        binding.progress.visibility = View.GONE
        binding.loadingOverlay.visibility = View.VISIBLE
        binding.statusText.text = getString(R.string.status_error)
        binding.errorText.text = message
        binding.errorText.visibility = View.VISIBLE
    }

    private fun retryCurrent() {
        binding.errorText.visibility = View.GONE
        selectChannel(currentIndex)
    }

    private fun changeChannel(delta: Int) {
        val size = ChannelRepository.channels.size
        if (size == 0) return
        hidePanel()
        selectChannel((currentIndex + delta + size) % size)
    }

    private fun focusChannelList() {
        showPanel()
        binding.channelList.requestFocus()
        binding.channelList.postDelayed({
            binding.channelList.scrollToPosition(currentIndex)
            binding.channelList
                .findViewHolderForAdapterPosition(currentIndex)
                ?.itemView
                ?.requestFocus()
        }, 50L)
    }

    private fun focusPlayer() {
        binding.geckoView.requestFocus()
        binding.sidePanel.visibility = View.GONE
        setGeckoViewInset(0)
    }

    private fun showPanel() {
        binding.sidePanel.visibility = View.VISIBLE
        binding.sidePanel.alpha = 1f
        setGeckoViewInset(dp(280))
    }

    private fun hidePanel() {
        if (binding.channelList.hasFocus()) return
        binding.sidePanel.visibility = View.GONE
        setGeckoViewInset(0)
    }

    /**
     * 频道列表显示时把 GeckoView 缩到右侧，避免视频层和原生控件互相遮挡。
     */
    private fun setGeckoViewInset(insetPx: Int) {
        val lp = binding.geckoView.layoutParams
        if (lp is ViewGroup.MarginLayoutParams) {
            lp.marginStart = insetPx
            binding.geckoView.layoutParams = lp
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val listFocused = binding.channelList.hasFocus()
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> if (!listFocused) {
                    changeChannel(-1)
                    return true
                }

                KeyEvent.KEYCODE_DPAD_DOWN -> if (!listFocused) {
                    changeChannel(1)
                    return true
                }

                KeyEvent.KEYCODE_DPAD_LEFT -> if (!listFocused) {
                    focusChannelList()
                    return true
                }

                KeyEvent.KEYCODE_DPAD_RIGHT -> if (listFocused) {
                    focusPlayer()
                    return true
                }

                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (binding.errorText.visibility == View.VISIBLE) {
                        retryCurrent()
                        return true
                    }
                    if (!listFocused) {
                        togglePlayPause()
                        return true
                    }
                }

                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_HEADSETHOOK -> {
                    togglePlayPause()
                    return true
                }

                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    play()
                    return true
                }

                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    pause()
                    return true
                }

                KeyEvent.KEYCODE_BACK -> if (listFocused) {
                    focusPlayer()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        session.setActive(true)
        session.setFocused(true)
        binding.geckoView.requestFocus()
        binding.geckoView.postDelayed({ injectPlayerScript() }, 300L)
    }

    override fun onPause() {
        session.setActive(false)
        session.setFocused(false)
        super.onPause()
    }

    override fun onDestroy() {
        if (::session.isInitialized) {
            try {
                binding.geckoView.releaseSession()
                session.close()
            } catch (_: Throwable) {
            }
        }
        super.onDestroy()
    }

    companion object {
        private var runtime: GeckoRuntime? = null

        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64; rv:143.0) Gecko/20100101 Firefox/143.0"

        /**
         * 把官方播放器扩展为全屏：
         * 对 #player 的每一级祖先，隐藏同级的其他元素，只保留播放器链路；
         * 同时把播放器链路设为 100vw x 100vh。
         */
        private const val JS_PLAYER = """
(function() {
  if (window.__tvLiveFull) return;
  window.__tvLiveFull = true;

  var style = document.createElement('style');
  style.textContent = 'html,body{margin:0!important;padding:0!important;background:#000!important;overflow:hidden!important;}'
    + '#player [id^="control_bar_"],#player [id^="timeshift_bar_"],#player [id^="timeshiftbtn_"],#player [id^="player_progress_"],#player [id^="player_sound_btn_"],#player [id^="player_fullscreen_"],#player [id^="player_pagefullscreen_"],#player .control_bar{display:none!important;}';
  document.documentElement.appendChild(style);

  function apply() {
    var player = document.getElementById('player')
      || document.querySelector('.video_flash')
      || document.querySelector('#video')
      || document.querySelector('video');
    if (!player) return false;

    var node = player;
    while (node && node.parentElement && node !== document.body) {
      var parent = node.parentElement;
      var kids = parent.children;
      for (var i = 0; i < kids.length; i++) {
        var sib = kids[i];
        if (sib !== node && sib.tagName !== 'SCRIPT' && sib.tagName !== 'STYLE') {
          sib.style.setProperty('display', 'none', 'important');
        }
      }
      node.style.setProperty('position', 'fixed', 'important');
      node.style.setProperty('top', '0', 'important');
      node.style.setProperty('left', '0', 'important');
      node.style.setProperty('right', '0', 'important');
      node.style.setProperty('bottom', '0', 'important');
      node.style.setProperty('width', '100vw', 'important');
      node.style.setProperty('height', '100vh', 'important');
      node.style.setProperty('margin', '0', 'important');
      node.style.setProperty('padding', '0', 'important');
      node.style.setProperty('background', '#000', 'important');
      node.style.setProperty('z-index', '2147483000', 'important');
      node = parent;
    }

    var videos = player.querySelectorAll('video');
    for (var j = 0; j < videos.length; j++) {
      var v = videos[j];
      v.style.setProperty('width', '100%', 'important');
      v.style.setProperty('height', '100%', 'important');
      v.style.setProperty('object-fit', 'contain', 'important');
      v.style.setProperty('background', '#000', 'important');
      if (v.paused) {
        v.play().catch(function() {});
      }
    }

    var canvases = player.querySelectorAll('canvas');
    for (var k = 0; k < canvases.length; k++) {
      canvases[k].style.setProperty('width', '100%', 'important');
      canvases[k].style.setProperty('height', '100%', 'important');
    }
    return true;
  }

  function cleanup() {
    var player = document.getElementById('player')
      || document.querySelector('.video_flash')
      || document.querySelector('#video')
      || document.querySelector('video');
    if (!player) return;

    // 删除播放器链路之外的兄弟节点，保留 <script>/<style>。
    var node = player;
    while (node && node.parentElement && node !== document.body) {
      var parent = node.parentElement;
      var kids = Array.prototype.slice.call(parent.children);
      for (var i = 0; i < kids.length; i++) {
        var sib = kids[i];
        if (sib !== node && sib.tagName !== 'SCRIPT' && sib.tagName !== 'STYLE') {
          try { sib.remove(); } catch (e) {}
        }
      }
      node = parent;
    }

    // 再清理页面其它无关区域，避免保留大量无用的 DOM 和 iframe。
    var extras = document.querySelectorAll(
      'iframe, .column_wrapper, .video_right, .video_btnBar, .floatNav, .footer, .vspace, header, .tvCCTV_nav'
    );
    for (var j = 0; j < extras.length; j++) {
      var el = extras[j];
      if (!el.contains(player) && !player.contains(el)) {
        try { el.remove(); } catch (e) {}
      }
    }
  }

  apply();
  var tries = 0;
  var found = 0;
  var timer = setInterval(function() {
    tries++;
    if (apply()) found++;
    if (found >= 4) {
      clearInterval(timer);
      setTimeout(cleanup, 4000);
    } else if (tries >= 40) {
      clearInterval(timer);
    }
  }, 1000);
})();
"""

        private const val JS_TOGGLE_PLAY = """
(function() {
  var v = document.querySelector('#player video') || document.querySelector('video');
  if (!v) return;
  if (v.paused) {
    v.play().catch(function() {});
  } else {
    v.pause();
  }
})();
"""

        private const val JS_PLAY = """
(function() {
  var v = document.querySelector('#player video') || document.querySelector('video');
  if (v) v.play().catch(function() {});
})();
"""

        private const val JS_PAUSE = """
(function() {
  var v = document.querySelector('#player video') || document.querySelector('video');
  if (v) v.pause();
})();
"""
    }
}
