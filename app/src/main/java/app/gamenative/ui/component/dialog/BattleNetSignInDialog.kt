package app.gamenative.ui.component.dialog

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.R
import app.gamenative.battlenet.BattleNetAccount
import app.gamenative.ui.component.RingIconButton
import app.gamenative.ui.util.SnackbarManager
import kotlinx.coroutines.launch

/** Blizzard's own sign-in page. Once it lands on the account page, the account's games are loaded and this closes. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BattleNetSignInDialog(onSignedIn: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var webView by remember { mutableStateOf<WebView?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isSyncing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Int?>(null) }

    fun loadGames() {
        if (isSyncing) return
        isSyncing = true
        CookieManager.getInstance().flush()
        scope.launch {
            when (BattleNetAccount.sync(context)) {
                BattleNetAccount.SyncResult.SYNCED -> {
                    SnackbarManager.show(
                        context.getString(R.string.battle_net_signed_in, BattleNetAccount.ownedGames(context).size),
                    )
                    onSignedIn()
                }
                BattleNetAccount.SyncResult.FAILED -> notice = R.string.battle_net_sync_failed
                BattleNetAccount.SyncResult.NOT_SIGNED_IN -> notice = R.string.battle_net_not_signed_in
            }
            isSyncing = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false),
    ) {
        BackHandler { webView?.takeIf { it.canGoBack() }?.goBack() ?: onDismiss() }
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(modifier = Modifier.systemBarsPadding().imePadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.battle_net_sign_in),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    RingIconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cancel))
                    }
                }
                if (isLoading || isSyncing) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                notice?.let { message ->
                    Text(
                        text = stringResource(message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = {
                        WebView(it).apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.userAgentString = BattleNetAccount.userAgent(it)
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                // only web pages: the sign-in has no business opening other apps
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                    request.url.scheme != "https"

                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    isLoading = true
                                    notice = null
                                }

                                override fun onPageFinished(view: WebView, url: String) {
                                    isLoading = false
                                    val page = android.net.Uri.parse(url)
                                    if (page.host == BattleNetAccount.HOST && !page.path.orEmpty().startsWith("/oauth2")) loadGames()
                                }
                            }
                            loadUrl(BattleNetAccount.SIGN_IN_URL)
                            webView = this
                        }
                    },
                    onRelease = { it.destroy() },
                )
            }
        }
    }
}
