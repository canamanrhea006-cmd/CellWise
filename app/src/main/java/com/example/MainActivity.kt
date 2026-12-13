package com.example

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.example.ui.theme.CellWiseTheme
import java.util.Locale
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      CellWiseTheme {
        CellWiseScreen(onExitApp = { finish() })
      }
    }
  }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CellWiseScreen(onExitApp: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val snackbarHostState = remember { SnackbarHostState() }

  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var ttsReady by remember { mutableStateOf(false) }
  val ttsRef = remember { mutableStateOf<TextToSpeech?>(null) }

  DisposableEffect(Unit) {
    var instance: TextToSpeech? = null
    instance = TextToSpeech(context) { status ->
      if (status == TextToSpeech.SUCCESS) {
        val tts = instance
        if (tts != null) {
          val res = tts.setLanguage(Locale.US)
          val ok = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
          if (!ok) {
            val enRes = tts.setLanguage(Locale.ENGLISH)
            ttsReady = enRes != TextToSpeech.LANG_MISSING_DATA && enRes != TextToSpeech.LANG_NOT_SUPPORTED
          } else {
            ttsReady = true
          }
          webViewRef?.post {
            webViewRef?.evaluateJavascript(
              "window.__onAndroidTtsReady && window.__onAndroidTtsReady();",
              null,
            )
          }
          tts.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
              override fun onStart(utteranceId: String?) {}

              override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                val id = utteranceId ?: return
                webViewRef?.post {
                  webViewRef?.evaluateJavascript(
                    "window.__onAndroidTtsWord && window.__onAndroidTtsWord('$id', $start);",
                    null,
                  )
                }
              }

              override fun onDone(utteranceId: String?) {
                val id = utteranceId ?: return
                webViewRef?.post {
                  webViewRef?.evaluateJavascript(
                    "window.__onAndroidTtsDone && window.__onAndroidTtsDone('$id');",
                    null,
                  )
                }
              }

              @Deprecated("Deprecated in Java")
              override fun onError(utteranceId: String?) {
                val id = utteranceId ?: return
                webViewRef?.post {
                  webViewRef?.evaluateJavascript(
                    "window.__onAndroidTtsDone && window.__onAndroidTtsDone('$id');",
                    null,
                  )
                }
              }
            }
          )
        }
      } else {
        ttsReady = false
      }
    }
    ttsRef.value = instance
    onDispose {
      instance.stop()
      instance.shutdown()
    }
  }

  val exportHtmlLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
      if (uri != null) {
        try {
          context.assets.open("cellwise.html").use { input ->
            context.contentResolver.openOutputStream(uri)?.use { output ->
              input.copyTo(output)
            }
          }
          scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.export_success))
          }
        } catch (_: Exception) {
          scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.export_failed))
          }
        }
      }
    }

  BackHandler {
    val wv = webViewRef
    if (wv != null) {
      wv.evaluateJavascript("window.handleAndroidBack ? window.handleAndroidBack() : 'exit';") { res ->
        if (res?.contains("exit") == true) {
          onExitApp()
        }
      }
    } else {
      onExitApp()
    }
  }

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    contentWindowInsets = WindowInsets.safeDrawing,
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
  ) { innerPadding ->
    Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
      AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
          WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            settings.mediaPlaybackRequiresUserGesture = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT

            webViewClient =
              object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                  view: WebView?,
                  request: WebResourceRequest?,
                ): Boolean {
                  val url = request?.url?.toString().orEmpty()
                  return !url.startsWith("file:///android_asset/")
                }

                override fun onRenderProcessGone(
                  view: WebView?,
                  detail: RenderProcessGoneDetail?,
                ): Boolean {
                  view?.let { wv ->
                    wv.loadUrl("file:///android_asset/cellwise.html")
                  }
                  return true
                }
              }

            addJavascriptInterface(
              object {
                @JavascriptInterface
                fun hasTts(): Boolean = ttsReady && ttsRef.value != null

                @JavascriptInterface
                fun speak(text: String, rate: Float, utteranceId: String) {
                  val tts = ttsRef.value ?: return
                  if (!ttsReady) return
                  post {
                    tts.setSpeechRate(rate.coerceIn(0.5f, 1.5f))
                    tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                  }
                }

                @JavascriptInterface
                fun stopTts() {
                  post { ttsRef.value?.stop() }
                }

                @JavascriptInterface
                fun exportHtml() {
                  post { exportHtmlLauncher.launch("CellWise.html") }
                }

                @JavascriptInterface
                fun isOnline(): Boolean {
                  val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
                  val network = cm.activeNetwork ?: return false
                  val caps = cm.getNetworkCapabilities(network) ?: return false
                  return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    (
                      caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    )
                }

                @JavascriptInterface
                fun openExternalUrl(url: String): Boolean {
                  val allowed = url.startsWith("https://www.britannica.com/search?query=") ||
                    url.startsWith("https://www.genome.gov/genetics-glossary/")
                  if (!allowed) return false
                  return try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    ctx.startActivity(intent)
                    true
                  } catch (_: Exception) {
                    false
                  }
                }
              },
              "AndroidBridge",
            )

            loadUrl("file:///android_asset/cellwise.html")
            webViewRef = this
          }
        },
        update = { wv -> webViewRef = wv },
        onRelease = { wv ->
          wv.stopLoading()
          wv.removeJavascriptInterface("AndroidBridge")
          wv.destroy()
          if (webViewRef === wv) {
            webViewRef = null
          }
        },
      )
    }
  }
}
