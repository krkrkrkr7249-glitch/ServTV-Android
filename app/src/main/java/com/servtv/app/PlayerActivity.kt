package com.servtv.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private lateinit var exoPlayer: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var topOverlay: LinearLayout
    private lateinit var aspectBtn: TextView
    private lateinit var speedBtn: TextView

    private var itemTitle = "ServTV"
    private var primaryUrl = ""
    private var altUrl = ""
    private var isLive = false

    private var isAspectFill = true
    private var hasRestoredPos = false
    private var reconnectAttempts = 0
    private var usedAltUrl = false
    private var isClosing = false
    private var finalPercent = 0

    private val speeds = floatArrayOf(1.0f, 1.25f, 1.5f, 2.0f)
    private var speedIdx = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        itemTitle = intent.getStringExtra("title") ?: "ServTV"
        primaryUrl = intent.getStringExtra("url") ?: ""
        altUrl = intent.getStringExtra("altUrl") ?: ""
        isLive = intent.getBooleanExtra("isLive", false)

        if (primaryUrl.isEmpty()) {
            finish()
            return
        }

        setupUI()
        setupPlayer()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishWithProgress()
            }
        })
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun makePill(text: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#99000000"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#44FFFFFF"))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun setupUI() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        playerView = PlayerView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            useController = true
            controllerShowTimeoutMs = 4000
            setShowSubtitleButton(true)
            setShowNextButton(false)
            setShowPreviousButton(false)
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        }
        root.addView(playerView)

        // الشريط العلوي الخفيف (يتزامن إخفاؤه تلقائياً مع أزرار المشغل)
        topOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setBackgroundColor(Color.parseColor("#77000000"))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }

        val closeBtn = makePill("✕ إغلاق") { finishWithProgress() }

        val titleView = TextView(this).apply {
            text = if (isLive) "● $itemTitle" else itemTitle
            setTextColor(Color.WHITE)
            textSize = 14f
            maxLines = 1
            gravity = Gravity.END
            setPadding(dp(12), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        aspectBtn = makePill("ملء ✓") {
            isAspectFill = !isAspectFill
            applyAspectMode()
        }

        speedBtn = makePill("1x") {
            speedIdx = (speedIdx + 1) % speeds.size
            val rate = speeds[speedIdx]
            exoPlayer.playbackParameters = PlaybackParameters(rate)
            speedBtn.text = if (rate == 1.0f) "1x" else "${rate}x"
        }.apply {
            visibility = if (isLive) View.GONE else View.VISIBLE
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.marginEnd = dp(8)
            layoutParams = lp
        }

        topOverlay.addView(closeBtn)
        topOverlay.addView(titleView)
        topOverlay.addView(speedBtn)
        topOverlay.addView(aspectBtn)
        root.addView(topOverlay)

        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { vis ->
            topOverlay.visibility = vis
        })

        // إيماءة التكبير بإصبعين لملء الشاشة
        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isAspectFill = detector.scaleFactor > 1.0f
                applyAspectMode()
            }
        })
        playerView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            false
        }

        setContentView(root)
    }

    private fun applyAspectMode() {
        playerView.resizeMode = if (isAspectFill) {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        } else {
            AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        aspectBtn.text = if (isAspectFill) "ملء ✓" else "أصلي"
    }

    private fun setupPlayer() {
        exoPlayer = ExoPlayer.Builder(this).build()
        playerView.player = exoPlayer

        exoPlayer.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    reconnectAttempts = 0
                    restoreSavedPositionIfNeeded()
                } else if (state == Player.STATE_ENDED && !isLive) {
                    finalPercent = 100
                    getSharedPreferences("servtv_pos", MODE_PRIVATE)
                        .edit().remove("pos_$itemTitle").apply()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (isLive && reconnectAttempts < 3) {
                    reconnectAttempts++
                    Toast.makeText(
                        this@PlayerActivity,
                        "إعادة الاتصال ($reconnectAttempts/3)...",
                        Toast.LENGTH_SHORT
                    ).show()
                    mainHandler.postDelayed({
                        if (!isFinishing && !isDestroyed) {
                            val target = if (!usedAltUrl && altUrl.isNotEmpty() && reconnectAttempts == 2) {
                                usedAltUrl = true
                                altUrl
                            } else primaryUrl
                            playUrl(target)
                        }
                    }, 1500)
                } else if (!isLive && !usedAltUrl && altUrl.isNotEmpty()) {
                    usedAltUrl = true
                    playUrl(altUrl)
                } else {
                    Toast.makeText(
                        this@PlayerActivity,
                        "تعذر تشغيل الرابط، جرّب جودة بديلة",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        })

        playUrl(primaryUrl)
    }

    private fun playUrl(url: String) {
        exoPlayer.setMediaItem(MediaItem.fromUri(url))
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    private fun restoreSavedPositionIfNeeded() {
        if (isLive || hasRestoredPos) return
        val dur = exoPlayer.duration
        if (dur <= 30_000L) return
        hasRestoredPos = true
        val saved = getSharedPreferences("servtv_pos", MODE_PRIVATE)
            .getLong("pos_$itemTitle", 0L)
        if (saved in 10_000L..(dur - 15_000L)) {
            exoPlayer.seekTo(saved)
        }
    }

    private fun saveCurrentProgress() {
        if (isLive || !::exoPlayer.isInitialized) return
        val dur = exoPlayer.duration
        val cur = exoPlayer.currentPosition
        if (dur > 30_000L && cur > 0L) {
            val pct = ((cur.toDouble() / dur.toDouble()) * 100.0).toInt().coerceIn(1, 100)
            finalPercent = pct
            val editor = getSharedPreferences("servtv_pos", MODE_PRIVATE).edit()
            if (pct >= 95) editor.remove("pos_$itemTitle") else editor.putLong("pos_$itemTitle", cur)
            editor.apply()
        }
    }

    private fun finishWithProgress() {
        if (isClosing) return
        isClosing = true
        saveCurrentProgress()
        val data = Intent().apply {
            putExtra("title", itemTitle)
            putExtra("percent", finalPercent)
        }
        setResult(Activity.RESULT_OK, data)
        finish()
    }

    override fun onPause() {
        super.onPause()
        saveCurrentProgress()
        if (::exoPlayer.isInitialized) exoPlayer.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        if (::exoPlayer.isInitialized) exoPlayer.release()
    }
}
