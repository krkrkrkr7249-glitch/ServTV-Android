package com.servtv.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private val appUrl = "https://krkrkrkr7249-glitch.github.io/My-movies-api/"

    private val playerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            val title = data.getStringExtra("title") ?: return@registerForActivityResult
            val percent = data.getIntExtra("percent", 0)
            if (percent > 0) {
                val safeTitle = title.replace("\\", "\\\\").replace("'", "\\'")
                val js = "if (typeof setServEpisodeProgress === 'function') { setServEpisodeProgress('$safeTitle', $percent); } if (typeof renderHome === 'function') { renderHome(); }"
                webView.evaluateJavascript(js, null)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.parseColor("#030605")
        window.navigationBarColor = Color.parseColor("#030605")
        WindowCompat.setDecorFitsSystemWindows(window, true)
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = false

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#030605"))
            overScrollMode = WebView.OVER_SCROLL_NEVER
        }
        setContentView(webView)

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true

        webView.addJavascriptInterface(NativeBridge(), "AndroidBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return handleExternalUrl(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                injectNativePlayerBridge()
            }
        }

        // دعم أزرار الواتساب والتليجرام التي تفتح بنافذة جديدة (window.open)
        webView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val tempWebView = WebView(this@MainActivity)
                tempWebView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                        val target = req?.url?.toString()
                        if (!target.isNullOrEmpty()) openInExternalApp(target)
                        return true
                    }
                }
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                transport.webView = tempWebView
                resultMsg.sendToTarget()
                return true
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finish()
                }
            }
        })

        webView.loadUrl(appUrl)
    }

    private fun handleExternalUrl(url: String): Boolean {
        val isExternal = url.startsWith("whatsapp:") ||
            url.startsWith("tg:") ||
            url.contains("wa.me/") ||
            url.contains("api.whatsapp.com") ||
            url.contains("t.me/")
        if (isExternal) {
            openInExternalApp(url)
            return true
        }
        return false
    }

    private fun openInExternalApp(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
        }
    }

    private fun injectNativePlayerBridge() {
        val bridgeJs = """
        (function() {
          function attachAndroidBridge() {
            if (window._androidBridgeAttached) return;
            window._androidBridgeAttached = true;
            const origStart = window.startFullscreenPlayer;
            window.startFullscreenPlayer = function(rawItem) {
              try {
                const item = (typeof hydrateItem === 'function') ? hydrateItem(rawItem) : rawItem;
                if (typeof addToHistory === 'function') addToHistory(item);
                const url = item?.raw_url || item?.stream_url || item?.alt_url || '';
                if (!url) {
                  if (typeof showToast === 'function') showToast('رابط البث غير متوفر');
                  return;
                }
                AndroidBridge.playVideo(
                  item?.title || 'ServTV',
                  url,
                  item?.alt_url || item?.hls_url || '',
                  item?.type === 'بث مباشر'
                );
              } catch (e) {
                if (typeof origStart === 'function') origStart(rawItem);
              }
            };
          }
          attachAndroidBridge();
          setTimeout(attachAndroidBridge, 1200);
        })();
        """.trimIndent()
        webView.evaluateJavascript(bridgeJs, null)
    }

    inner class NativeBridge {
        @JavascriptInterface
        fun playVideo(title: String, url: String, altUrl: String, isLive: Boolean) {
            runOnUiThread {
                val intent = Intent(this@MainActivity, PlayerActivity::class.java).apply {
                    putExtra("title", title)
                    putExtra("url", url)
                    putExtra("altUrl", altUrl)
                    putExtra("isLive", isLive)
                }
                playerLauncher.launch(intent)
            }
        }
    }
}
