package com.flexingg.wearosgarmin.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.flexingg.wearosgarmin.garmin.GarminAuthClient
import java.util.concurrent.atomic.AtomicBoolean

private val TICKET_HOOK_JS = """
(function() {
  if (window.__wgHooked) return;
  window.__wgHooked = true;
  function checkText(txt) {
    if (!txt || typeof txt !== 'string') return;
    if (txt.indexOf('serviceTicketId') === -1 && txt.indexOf('ST-') === -1) return;
    try {
      var obj = JSON.parse(txt);
      var st = obj.serviceTicketId || (obj.response && obj.response.serviceTicketId);
      if (st && typeof st === 'string' && st.indexOf('ST-') === 0) {
        window.GarminBridge.onServiceTicket(st);
        return;
      }
    } catch (e) {}
    var m = txt.match(/ST-[A-Za-z0-9\-]+/);
    if (m && m[0]) {
      window.GarminBridge.onServiceTicket(m[0]);
    }
  }
  var origFetch = window.fetch;
  if (origFetch) {
    window.fetch = function() {
      return origFetch.apply(this, arguments).then(function(resp) {
        try {
          resp.clone().text().then(checkText).catch(function(){});
        } catch (e) {}
        return resp;
      });
    };
  }
  var origOpen = XMLHttpRequest.prototype.open;
  var origSend = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function() {
    this.__wgUrl = arguments[1];
    return origOpen.apply(this, arguments);
  };
  XMLHttpRequest.prototype.send = function() {
    this.addEventListener('load', function() {
      try { checkText(this.responseText); } catch (e) {}
    });
    return origSend.apply(this, arguments);
  };
})();
""".trimIndent()

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GarminLoginScreen(
    onTicketCaptured: (String) -> Unit,
    onClose: () -> Unit,
) {
    var progress by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("Sign in to Garmin Connect once — tokens auto-refresh for ~30 days") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val delivered = remember { AtomicBoolean(false) }

    fun deliverTicket(ticket: String) {
        val clean = ticket.trim()
        if (clean.startsWith("ST-") && delivered.compareAndSet(false, true)) {
            statusText = "Signed in! Exchanging token..."
            onTicketCaptured(clean)
        }
    }

    fun inspectUrlForTicket(url: String?): Boolean {
        if (url == null) return false
        val uri = try {
            Uri.parse(url)
        } catch (_: Exception) {
            return false
        }
        val ticket = uri.getQueryParameter("ticket")
        if (!ticket.isNullOrBlank() && ticket.startsWith("ST-")) {
            deliverTicket(ticket)
            return true
        }
        return false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sign in to Garmin") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        delivered.set(false)
                        webViewRef?.loadUrl(GarminAuthClient.MOBILE_SSO_URL)
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reload")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)
                            // Clear stale SSO cookies so Garmin always issues a fresh serviceTicketId
                            cm.removeAllCookies(null)
                            cm.flush()

                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.userAgentString = settings.userAgentString.replace("; wv", "")

                            addJavascriptInterface(
                                object {
                                    @JavascriptInterface
                                    fun onServiceTicket(ticket: String) {
                                        post { deliverTicket(ticket) }
                                    }
                                },
                                "GarminBridge"
                            )

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val url = request?.url?.toString()
                                    if (inspectUrlForTicket(url)) return true
                                    return false
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    if (inspectUrlForTicket(url)) return
                                    view?.evaluateJavascript(TICKET_HOOK_JS, null)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    if (inspectUrlForTicket(url)) return
                                    view?.evaluateJavascript(TICKET_HOOK_JS, null)
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }
                            }

                            webViewRef = this
                            loadUrl(GarminAuthClient.MOBILE_SSO_URL)
                        }
                    },
                    onRelease = { view ->
                        view.destroy()
                    }
                )
            }
        }
    }
}
