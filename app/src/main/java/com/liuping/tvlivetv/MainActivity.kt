package com.liuping.tvlivetv

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.liuping.tvlivetv.data.ChannelRepository
import com.liuping.tvlivetv.databinding.ActivityMainBinding
import com.liuping.tvlivetv.ui.ChannelAdapter

/**
 * 使用 WebView 加载 CCTV 官方直播页。
 *
 * 原因：CCTV 的 cdrm/udrm 视频流视频部分经过私有 DRM 加扰，
 * 标准 ExoPlayer/HLS 只能解出明文 AAC 音频，视频会花屏。
 * 官方页面自带的 WASM 播放器负责解密，所以这里直接复用官方播放器，
 * 再用 CSS 将其扩展为全屏，外层保留原生频道列表和遥控器交互。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: ChannelAdapter
    private var currentIndex = 0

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
        setupWebView()
        showPanel()
        binding.webView.requestFocus()

        selectChannel(0)
        binding.root.postDelayed({
            if (!binding.channelList.hasFocus() && !isFinishing && !isDestroyed) {
                hidePanel()
            }
        }, 4_000L)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val web = binding.webView
        web.setBackgroundColor(Color.BLACK)
        web.isVerticalScrollBarEnabled = false
        web.isHorizontalScrollBarEnabled = false
        web.overScrollMode = View.OVER_SCROLL_NEVER

        val defaultUa = WebSettings.getDefaultUserAgent(this)
        val chromeToken = Regex("Chrome/[0-9.]+")
            .find(defaultUa)?.value ?: "Chrome/120.0.0.0"
        val desktopUa =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) $chromeToken Safari/537.36"

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = desktopUa
            cacheMode = WebSettings.LOAD_DEFAULT
            useWideViewPort = true
            loadWithOverviewMode = true
            loadsImagesAutomatically = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, true)
        }

        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                binding.progress.visibility = View.VISIBLE
                binding.errorText.visibility = View.GONE
                binding.statusText.text = getString(R.string.status_connecting)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                binding.progress.visibility = View.GONE
                binding.statusText.text = getString(R.string.status_live)
                injectPlayerScript()
                binding.webView.postDelayed({ injectPlayerScript() }, 1_000L)
                binding.webView.postDelayed({ injectPlayerScript() }, 3_000L)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    showError(
                        getString(
                            R.string.error_page_load,
                            error?.description?.toString().orEmpty()
                        )
                    )
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                val code = errorResponse?.statusCode ?: 0
                if (request?.isForMainFrame == true && code >= 400) {
                    showError(getString(R.string.error_page_load, "HTTP $code"))
                }
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                return !url.startsWith("http://") && !url.startsWith("https://")
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress >= 80) {
                    binding.progress.visibility = View.GONE
                }
            }
        }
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

        if (binding.channelList.hasFocus()) {
            focusPlayer()
        }

        binding.webView.stopLoading()
        binding.webView.loadUrl("https://tv.cctv.com/live/${channel.id}/")
    }

    private fun injectPlayerScript() {
        if (isFinishing || isDestroyed) return
        binding.webView.evaluateJavascript(JS_PLAYER, null)
    }

    private fun togglePlayPause() {
        binding.webView.evaluateJavascript(JS_TOGGLE_PLAY, null)
    }

    private fun play() {
        binding.webView.evaluateJavascript(JS_PLAY, null)
    }

    private fun pause() {
        binding.webView.evaluateJavascript(JS_PAUSE, null)
    }

    private fun showError(message: String) {
        binding.progress.visibility = View.GONE
        binding.statusText.text = getString(R.string.status_error)
        binding.errorText.text = message
        binding.errorText.visibility = View.VISIBLE
        binding.webView.stopLoading()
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
        binding.webView.requestFocus()
        binding.sidePanel.visibility = View.GONE
        setWebViewInset(0)
    }

    private fun showPanel() {
        binding.sidePanel.visibility = View.VISIBLE
        binding.sidePanel.alpha = 1f
        setWebViewInset(dp(280))
    }

    private fun hidePanel() {
        if (binding.channelList.hasFocus()) return
        binding.sidePanel.visibility = View.GONE
        setWebViewInset(0)
    }

    /**
     * 部分 Android TV 的 WebView 视频层会盖住同级原生 View，
     * 因此频道列表显示时把 WebView 缩到右侧，而不是直接叠加。
     */
    private fun setWebViewInset(insetPx: Int) {
        val lp = binding.webView.layoutParams
        if (lp is ViewGroup.MarginLayoutParams) {
            lp.marginStart = insetPx
            binding.webView.layoutParams = lp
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
        binding.webView.onResume()
        binding.webView.postDelayed({ injectPlayerScript() }, 300L)
    }

    override fun onPause() {
        binding.webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        binding.webView.stopLoading()
        binding.webView.loadUrl("about:blank")
        binding.webView.destroy()
        super.onDestroy()
    }

    companion object {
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
  style.textContent = 'html,body{margin:0!important;padding:0!important;background:#000!important;overflow:hidden!important;}';
  document.documentElement.appendChild(style);

  function apply() {
    var player = document.getElementById('player')
      || document.querySelector('.video_flash')
      || document.querySelector('#video')
      || document.querySelector('video');
    if (!player) return;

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
  }

  apply();
  setInterval(apply, 1000);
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
