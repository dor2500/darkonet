package com.dorp.darkonet

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.dorp.darkonet.check.Level
import com.dorp.darkonet.check.OnlineChecks
import com.dorp.darkonet.gate.GateService
import com.dorp.darkonet.gate.Guard
import com.dorp.darkonet.ui.ActionButton
import com.dorp.darkonet.ui.DarkonetTheme
import com.dorp.darkonet.ui.LocalInks
import com.dorp.darkonet.ui.LocalLtr
import com.dorp.darkonet.ui.Mono
import com.dorp.darkonet.ui.Serif
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Shows the hotspot's own login page while the gate stays shut for every other app.
 * Nothing is kept: cookies and storage are wiped on the way out.
 */
class PortalActivity : ComponentActivity() {
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var host by mutableStateOf("")
    private var probe: Job? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val network = Guard.state.value.network ?: return finish()
        connectivity.bindProcessToNetwork(network)
        val checks = OnlineChecks(network)

        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setGeolocationEnabled(false)
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    host = url
                }

                override fun onPageFinished(view: WebView, url: String) {
                    probe?.cancel()
                    probe = lifecycleScope.launch { if (checks.portal().level == Level.PASS) done() }
                }
            }
            loadUrl("http://connectivitycheck.gstatic.com/generate_204")
        }

        setContent {
            DarkonetTheme {
                val inks = LocalInks.current
                BackHandler { if (web.canGoBack()) web.goBack() else finish() }
                Column(Modifier.fillMaxSize().background(inks.paper).systemBarsPadding().imePadding()) {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                        Text("עמוד הכניסה של הרשת", fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                        Text(host, color = inks.soft, fontFamily = Mono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, style = LocalLtr)
                        Text(
                            "לא להקליד כאן סיסמה שמשמשת במקום אחר, ולא פרטי אשראי.",
                            Modifier.padding(top = 6.dp), color = inks.amber, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        )
                    }
                    AndroidView({ web }, Modifier.fillMaxWidth().weight(1f))
                    ActionButton("סיימתי, לבדוק את הרשת", Modifier.padding(horizontal = 20.dp, vertical = 12.dp), onClick = ::done)
                }
            }
        }
    }

    private fun done() {
        if (isFinishing) return
        GateService.recheck(this)
        finish()
    }

    override fun onDestroy() {
        connectivity.bindProcessToNetwork(null)
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        super.onDestroy()
    }
}
