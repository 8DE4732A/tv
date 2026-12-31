package com.liuping.tvlivetv

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.recyclerview.widget.LinearLayoutManager
import com.liuping.tvlivetv.data.ChannelRepository
import com.liuping.tvlivetv.data.StreamInfo
import com.liuping.tvlivetv.data.StreamResult
import com.liuping.tvlivetv.data.VdnClient
import com.liuping.tvlivetv.databinding.ActivityMainBinding
import com.liuping.tvlivetv.ui.ChannelAdapter
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var adapter: ChannelAdapter

    private val vdnClient = VdnClient()
    private var player: ExoPlayer? = null
    private var resolveJob: Job? = null

    private var currentIndex = 0
    private var currentStream: StreamInfo? = null
    private var triedBackup = false
    private var retryAttempts = 0
    private var userPaused = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        adapter = ChannelAdapter(ChannelRepository.channels) { index ->
            selectChannel(index)
        }
        binding.channelList.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            setHasFixedSize(true)
        }

        binding.playerView.apply {
            useController = false
            isFocusable = true
            requestFocus()
        }
        binding.errorText.setOnClickListener { retryCurrent() }

        selectChannel(0)
        binding.root.postDelayed({
            if (!binding.channelList.hasFocus() && !isFinishing && !isDestroyed) {
                hidePanel()
            }
        }, 4_000L)
    }

    private fun selectChannel(index: Int) {
        if (index !in ChannelRepository.channels.indices) return

        currentIndex = index
        currentStream = null
        triedBackup = false
        retryAttempts = 0
        userPaused = false

        val channel = ChannelRepository.channels[index]
        adapter.setSelected(index)
        binding.channelList.scrollToPosition(index)
        binding.channelName.text = channel.title
        binding.statusText.text = getString(R.string.status_connecting)
        binding.errorText.visibility = View.GONE
        binding.progress.visibility = View.VISIBLE

        player?.let {
            it.stop()
            it.clearMediaItems()
        }

        if (binding.channelList.hasFocus()) {
            focusPlayer()
        }

        resolveJob?.cancel()
        resolveJob = lifecycleScope.launch {
            when (val result = vdnClient.resolve(channel)) {
                is StreamResult.Success -> {
                    if (currentIndex != index || isFinishing || isDestroyed) return@launch
                    playStream(result.stream)
                }

                is StreamResult.Failure -> {
                    if (currentIndex != index || isFinishing || isDestroyed) return@launch
                    showError(result.message)
                }
            }
        }
    }

    private fun playStream(stream: StreamInfo) {
        currentStream = stream
        ensurePlayer()
        playUrl(stream.primaryUrl, stream.channel.id)
    }

    private fun playUrl(url: String, channelId: String) {
        val p = player ?: return

        val headers = mapOf(
            "Referer" to "https://tv.cctv.com/live/$channelId/",
            "Origin" to "https://tv.cctv.com",
            "User-Agent" to USER_AGENT
        )
        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)

        val mediaSource = HlsMediaSource.Factory(dataSourceFactory)
            .createMediaSource(MediaItem.fromUri(url))

        p.stop()
        p.clearMediaItems()
        p.setMediaSource(mediaSource)
        p.prepare()
        p.playWhenReady = true

        userPaused = false
        binding.progress.visibility = View.VISIBLE
        binding.statusText.text = getString(R.string.status_live)
    }

    private fun ensurePlayer() {
        if (player != null) return

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000,
                60_000,
                2_500,
                5_000
            )
            .build()

        val p = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .build()

        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        binding.progress.visibility = View.VISIBLE
                    }

                    Player.STATE_READY -> {
                        binding.progress.visibility = View.GONE
                        binding.statusText.text = getString(R.string.status_live)
                        retryAttempts = 0
                    }

                    Player.STATE_ENDED -> scheduleReconnect()
                    else -> Unit
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                handlePlaybackError(error)
            }
        })

        binding.playerView.player = p
        player = p
    }

    private fun handlePlaybackError(error: PlaybackException) {
        val stream = currentStream ?: return
        val backupUrl = stream.backupUrl

        if (!triedBackup && !backupUrl.isNullOrBlank()) {
            triedBackup = true
            binding.statusText.text = getString(R.string.status_backup)
            playUrl(backupUrl, stream.channel.id)
            return
        }

        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        if (retryAttempts >= 3) {
            showError(getString(R.string.error_playback))
            return
        }
        retryAttempts++
        binding.statusText.text = getString(R.string.status_reconnecting, retryAttempts)
        binding.progress.visibility = View.VISIBLE
        binding.root.postDelayed({
            if (!isFinishing && !isDestroyed) {
                selectChannel(currentIndex)
            }
        }, 3_000L)
    }

    private fun showError(message: String) {
        binding.progress.visibility = View.GONE
        binding.statusText.text = getString(R.string.status_error)
        binding.errorText.text = message
        binding.errorText.visibility = View.VISIBLE
        player?.pause()
    }

    private fun retryCurrent() {
        binding.errorText.visibility = View.GONE
        selectChannel(currentIndex)
    }

    private fun togglePlayPause() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause()
            userPaused = true
            binding.statusText.text = getString(R.string.status_paused)
        } else {
            p.play()
            userPaused = false
            binding.statusText.text = getString(R.string.status_live)
        }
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
        binding.playerView.requestFocus()
        binding.sidePanel.visibility = View.GONE
    }

    private fun showPanel() {
        binding.sidePanel.visibility = View.VISIBLE
        binding.sidePanel.alpha = 1f
    }

    private fun hidePanel() {
        if (binding.channelList.hasFocus()) return
        binding.sidePanel.visibility = View.GONE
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
                    player?.play()
                    userPaused = false
                    return true
                }

                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    player?.pause()
                    userPaused = true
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

    override fun onStart() {
        super.onStart()
        if (!userPaused) {
            player?.play()
        }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        resolveJob?.cancel()
        binding.playerView.player = null
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 11; Android TV) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
