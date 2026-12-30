package io.github.jackwener.dsh.feature.account

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.jackwener.dsh.R
import io.github.jackwener.dsh.core.account.AccountRepository
import io.github.jackwener.dsh.core.account.PlatformPage
import io.github.jackwener.dsh.core.designsystem.BtnVariant
import io.github.jackwener.dsh.core.designsystem.DButton
import io.github.jackwener.dsh.core.designsystem.DTopBar
import io.github.jackwener.dsh.core.designsystem.Dsh
import io.github.jackwener.dsh.core.designsystem.DshType
import io.github.jackwener.dsh.core.designsystem.HDivider
import io.github.jackwener.dsh.core.designsystem.IconBtn
import io.github.jackwener.dsh.core.designsystem.Radius
import io.github.jackwener.dsh.core.platform.Browser
import kotlinx.coroutines.delay

/**
 * DeepSeek Platform inside the app: the sign-in authorization page and plain Platform pages
 * (充值 / 用量 / account) in a WebView under a DSH top bar, so the flow never depends on how the
 * default browser treats Custom Tabs (some OEM browsers open them as a full browser task whose
 * Back lands on the browser's home page).
 *
 * Sign-in: Platform redirects to the engine's loopback callback (`http://127.0.0.1:<port>/oauth/callback`,
 * cleartext allowed only for loopback in network_security_config); the engine validates and
 * exchanges the code and answers with its completion page, which navigates to
 * `dsh-android://account/login?result=…` (as an `intent:` URL when the engine knows the package).
 * That navigation is intercepted here and closes the screen; the attempt settling closes it too
 * (AccountRepository.apply). Back walks the page history, then pops the screen; closing cancels the attempt.
 *
 * Every http(s) navigation, popups included (a child WebView over the page, so `window.opener`
 * works), stays in this WebView session: the OAuth steps (Platform → Google / WeChat → loopback)
 * are bound to its cookies (SignInRouting, #13 / #49). Non-web schemes, in any frame and as a
 * popup's first URL, go to the app that handles them, as a browser does: payment cashiers (Alipay's
 * 打开支付宝APP付款) launch their app from a hidden iframe or a window.open after an async step,
 * not from a main-frame link (#98). When no app takes it, a notice says so; the top bar's
 * 在浏览器中打开 is the way out on plain pages.
 *
 * Providers that refuse embedded browsers (Google's `disallowed_useragent` / "This browser or app
 * may not be secure") are detected from the URL or page text, and the screen offers 用浏览器登录:
 * the whole flow again in a Custom Tab (AccountRepository.signInWithBrowser). The link below the
 * page offers the same at any time.
 */
@Composable
fun PlatformWebScreen(page: PlatformPage, account: AccountRepository) {
    val c = Dsh.colors
    val context = LocalContext.current
    var web by remember { mutableStateOf<WebView?>(null) }
    var popup by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var pageTitle by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    val closePopup: (WebView?) -> Unit = { target ->
        val p = popup
        if (p != null && (target == null || p === target)) {
            popup = null
            failed = false
            blocked = false
            progress = 0
            // If Compose never mounted this popup (e.g. window.open('alipays://...') dismissed before first frame),
            // AndroidView.onRelease will not run — destroy it once it is detached.
            p.post { destroyPopupOnce(p) }
        }
    }
    val openPopup: (WebView) -> Unit = { next ->
        val prev = popup
        popup = next
        failed = false
        blocked = false
        progress = 0
        if (prev != null && prev !== next) prev.post { destroyPopupOnce(prev) }
    }
    val close: () -> Unit = { if (popup != null) closePopup(null) else account.closePage() }
    // This screen is a destination (PlatformWebRoute): Back walks the popup's and then the page's
    // history here, and with none left the NavHost pops the destination (MainActivity then closes the page).
    var canGoBack by remember { mutableStateOf(false) }
    BackHandler(popup != null || (canGoBack && web != null)) {
        blocked = false
        val p = popup
        when {
            p == null -> web?.goBack()
            p.canGoBack() -> { failed = false; p.goBack() }
            else -> closePopup(p)
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, web) {
        val w = web
        val obs = LifecycleEventObserver { _, e ->
            when (e) { Lifecycle.Event.ON_RESUME -> w?.onResume(); Lifecycle.Event.ON_PAUSE -> w?.onPause(); else -> Unit }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(notice) { if (notice != null) { delay(4000); notice = null } }

    val title = if (page.signIn) stringResource(R.string.web_sign_in_title)
        else pageTitle?.takeUnless { it.isBlank() || it.startsWith("http") || it.startsWith("data:") } ?: stringResource(R.string.web_platform_title)
    Column(Modifier.fillMaxSize().background(c.bgBase).statusBarsPadding().navigationBarsPadding().imePadding()) {
        DTopBar(title, onBack = null) {
            // Sign-in has its own way out (用浏览器登录, below the page); a plain page (a payment
            // cashier, …) opens as it is in the default browser.
            if (!page.signIn) IconBtn(R.drawable.dsw_globe_outline, {
                val url = (popup ?: web)?.url
                if (url == null || !Browser.openExternal(context, url)) notice = Notice(R.string.web_browser_unavailable)
            }, contentDescription = stringResource(R.string.web_open_in_browser), iconSize = 18.dp, tint = c.labelPrimary)
            IconBtn(R.drawable.dsw_close_outline, close, contentDescription = stringResource(R.string.close), iconSize = 18.dp, tint = c.labelPrimary)
        }
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (progress in 1..99) Box(Modifier.fillMaxWidth(progress / 100f).fillMaxHeight().background(c.brandPrimary))
        }
        HDivider()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(page) {
                AndroidView(
                    factory = { ctx ->
                        val hooks = WebHooks(
                            onProgress = { v, p -> if ((popup ?: web) === v) progress = p },
                            onTitle = { pageTitle = it },
                            onFailed = { v, f -> if ((popup ?: web) === v) failed = f },
                            onHistory = { canGoBack = it },
                            onGone = { web = null; closePopup(null); account.closePage() },
                            onPopup = openPopup,
                            onClosePopup = closePopup,
                            onBlocked = { v -> if (page.signIn && (popup ?: web) === v) blocked = true },
                            // The sign-in page has no 在浏览器中打开 to point to.
                            onNotice = { notice = Notice(if (page.signIn && it == R.string.web_app_unavailable) R.string.web_app_unavailable_short else it) },
                        )
                        WebView(ctx).also { setUp(it, page, c.bgBase.toArgb(), account, hooks, main = true); web = it; it.loadUrl(page.url) }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { w ->
                        if (web === w) web = null
                        closePopup(null)
                        w.stopLoading()
                        CookieManager.getInstance().flush()
                        w.destroy()
                    },
                )
            }
            popup?.let { p ->
                key(p) {
                    AndroidView(factory = { p }, modifier = Modifier.fillMaxSize(), onRelease = { w -> destroyPopupOnce(w) })
                }
            }
            if (failed) Column(Modifier.fillMaxSize().background(c.bgBase).padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.web_load_failed), style = DshType.s14, color = c.labelSecondary, textAlign = TextAlign.Center)
                DButton(stringResource(R.string.retry), { failed = false; (popup ?: web)?.reload() }, variant = BtnVariant.Outline)
            }
            if (blocked) Column(Modifier.fillMaxSize().background(c.bgBase).padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.web_blocked_title), style = DshType.base16m, color = c.labelPrimary, textAlign = TextAlign.Center)
                Text(stringResource(R.string.web_blocked_desc), style = DshType.s14, color = c.labelSecondary, textAlign = TextAlign.Center)
                DButton(stringResource(R.string.web_use_browser), { blocked = false; account.signInWithBrowser() })
                DButton(stringResource(R.string.back), {
                    blocked = false
                    when { popup != null -> closePopup(null); web?.canGoBack() == true -> web?.goBack() }
                }, variant = BtnVariant.Outline)
            }
            // The dsh toast (as AccountToastHost), over the bottom of the page.
            Box(Modifier.fillMaxSize().padding(bottom = 24.dp), contentAlignment = Alignment.BottomCenter) {
                androidx.compose.animation.AnimatedVisibility(notice != null, enter = fadeIn(), exit = fadeOut()) {
                    var shown by remember { mutableIntStateOf(R.string.web_app_unavailable) }
                    notice?.let { shown = it.text }  // kept while fading out
                    Text(stringResource(shown),
                        Modifier.padding(horizontal = 24.dp).widthIn(max = 420.dp).clip(Radius.md).background(c.toastBg).padding(horizontal = 16.dp, vertical = 10.dp),
                        style = DshType.s14, color = Color.White)
                }
            }
        }
        if (page.signIn) {
            HDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.web_use_browser_hint), style = DshType.xs13, color = c.labelTertiary)
                Text(stringResource(R.string.web_use_browser), Modifier.clip(Radius.sm).clickable { account.signInWithBrowser() }.padding(horizontal = 4.dp, vertical = 2.dp),
                    style = DshType.xs13, color = c.link)
            }
        }
    }
}

/** A notice over the page; a new instance each time, so the same text shows (and times out) again. */
private class Notice(@StringRes val text: Int)

private const val TAG = "PlatformWeb"

/** What the WebViews (the page's and its popups') report to the screen. */
private class WebHooks(
    val onProgress: (WebView, Int) -> Unit,
    val onTitle: (String?) -> Unit,
    val onFailed: (WebView, Boolean) -> Unit,
    val onHistory: (canGoBack: Boolean) -> Unit,
    val onGone: () -> Unit,
    val onPopup: (WebView) -> Unit,
    val onClosePopup: (WebView) -> Unit,
    val onBlocked: (WebView) -> Unit,
    val onNotice: (Int) -> Unit,
)

private val POPUP_DESTROYED = Any()

private fun destroyPopupOnce(w: WebView) {
    if (w.tag === POPUP_DESTROYED || w.isAttachedToWindow) return
    w.tag = POPUP_DESTROYED
    runCatching { w.stopLoading(); w.destroy() }
}

/** Settings and clients of the page's WebView and of its popups (the same session and routing). */
@SuppressLint("SetJavaScriptEnabled")
private fun setUp(web: WebView, page: PlatformPage, background: Int, account: AccountRepository, hooks: WebHooks, main: Boolean): Unit = with(web) {
    val context = web.context
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    setBackgroundColor(background)
    with(settings) {
        // What sign-in providers' and payment cashiers' pages need in a WebView: JavaScript, DOM
        // storage, popups (multiple windows, scripted window.open too: providers and cashiers open
        // theirs after an async step, when the tap's user gesture has expired), and cookies incl.
        // third-party ones (below).
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION") run { allowFileAccessFromFileURLs = false; allowUniversalAccessFromFileURLs = false }
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        javaScriptCanOpenWindowsAutomatically = true
        setSupportMultipleWindows(true)
        setSupportZoom(false)
        // The mobile Chrome UA minus the WebView markers ("; wv", "Version/4.0"): Platform's login
        // (and the AWS WAF challenge in front of it) is meant for a regular mobile browser.
        userAgentString = userAgentString.replace("; wv", "").replace(Regex(" Version/[\\d.]+"), "")
    }
    CookieManager.getInstance().let { it.setAcceptCookie(true); it.setAcceptThirdPartyCookies(web, true) }

    // A popup that has not shown a web page yet: one opened only to launch an app closes again.
    var showedWeb = false

    /**
     * Routes [uri]; returns null when the WebView should load it normally, or whether the navigation
     * stays in this WebView (true = loading an `intent:` fallback URL; false = left/dropped).
     */
    fun route(view: WebView, uri: Uri, mainFrame: Boolean): Boolean? {
        if (page.signIn && mainFrame && SignInRouting.embeddedBlocked(uri.toString())) hooks.onBlocked(view)
        val nav = SignInRouting.route(uri)
        if (nav == WebNav.Load) return null
        Log.i(TAG, "${if (main) "page" else "popup"} ${if (mainFrame) "main frame" else "subframe"}: ${uri.scheme}: → $nav")
        var stays = false
        when (nav) {
            WebNav.Load -> Unit
            WebNav.Returned -> if (page.signIn && mainFrame) account.onSignInReturned()
            WebNav.IntentUrl -> stays = openIntentUrl(view, uri.toString(), mainFrame, hooks)
            WebNav.Outside -> if (!openOutside(context, Intent(Intent.ACTION_VIEW, uri))) hooks.onNotice(R.string.web_app_unavailable)
            WebNav.Drop -> Unit
        }
        if (!main && !showedWeb && !stays) view.post { hooks.onClosePopup(view) }
        return stays
    }

    webViewClient = object : WebViewClient() {
        // Every frame: an iframe's app link (alipays://, weixin://, intent:…) leaves like a page's;
        // its http(s) loads stay (route → Load).
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            route(view, request.url, request.isForMainFrame) != null

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            hooks.onFailed(view, false)
            if (url?.startsWith("http", ignoreCase = true) == true) showedWeb = true
            if (page.signIn && SignInRouting.embeddedBlocked(url)) hooks.onBlocked(view)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            // Google's refusal page does not always say so in its URL: read the page text.
            if (!page.signIn || !SignInRouting.isGoogleAccounts(url?.let(Uri::parse)?.host)) return
            view.evaluateJavascript(BODY_TEXT) { text -> if (SignInRouting.blockedPageText(text)) hooks.onBlocked(view) }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { if (main) hooks.onHistory(view.canGoBack()) }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            // An app link that reached the loader anyway (a navigation the WebView did not offer to
            // shouldOverrideUrlLoading, e.g. a new window's first one on some versions): route it now.
            if (error.errorCode == WebViewClient.ERROR_UNSUPPORTED_SCHEME && SignInRouting.route(request.url) != WebNav.Load) {
                val stays = route(view, request.url, request.isForMainFrame) == true
                if (!stays && request.isForMainFrame && view.canGoBack()) view.goBack()
                return
            }
            if (request.isForMainFrame) { Log.i(TAG, "load failed: ${error.errorCode} ${error.description}"); hooks.onFailed(view, true) }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            // An error page from Google Accounts itself (400 malformed, 403 disallowed_useragent):
            // the browser is the way out.
            if (page.signIn && request.isForMainFrame && response.statusCode >= 400 && SignInRouting.isGoogleAccounts(request.url.host)) {
                Log.i(TAG, "Google answered ${response.statusCode} on ${request.url.path}")
                hooks.onBlocked(view)
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.w(TAG, "renderer gone (crash=${detail.didCrash()})")
            hooks.onGone()
            return true
        }
    }
    webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) = hooks.onProgress(view, newProgress)
        override fun onReceivedTitle(view: WebView, title: String?) { if (main) hooks.onTitle(title) }

        /**
         * target=_blank / window.open, with or without a live user gesture: a child WebView over the
         * page, in the same session and with the same routing (a sign-in provider's popup reports
         * back to its opener). Its first URL is routed like any navigation; a window opened only to
         * launch an app (window.open('alipays://…')) closes again.
         */
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            val child = WebView(view.context)
            setUp(child, page, background, account, hooks, main = false)
            transport.webView = child
            resultMsg.sendToTarget()
            hooks.onPopup(child)
            return true
        }

        override fun onCloseWindow(window: WebView) { if (!main) hooks.onClosePopup(window) }
    }
}

private const val BODY_TEXT = "(function(){return document.body?document.body.innerText.slice(0,4000):''})()"

/**
 * `intent:` URLs for other apps (the completion page's app link is [WebNav.Returned]): started as a
 * browsable intent with no explicit component. With no app for it, as in Chrome: a main frame loads
 * its `S.browser_fallback_url` here, in the same session, or opens the store page of its package;
 * else a notice. True = the fallback loads in [view].
 */
private fun openIntentUrl(view: WebView, url: String, mainFrame: Boolean, hooks: WebHooks): Boolean {
    val intent = runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull()
    val scheme = intent?.data?.scheme?.lowercase() ?: intent?.scheme?.lowercase()
    if (intent != null && scheme !in setOf("file", "content", "android-app")) {
        intent.component = null
        intent.selector = null
        if (openOutside(view.context, intent)) return false
    }
    val fallback = if (mainFrame) SignInRouting.intentFallback(url) else null
    return when {
        fallback == null -> { hooks.onNotice(R.string.web_app_unavailable); false }
        fallback.startsWith("http", ignoreCase = true) -> { view.post { runCatching { view.loadUrl(fallback) } }; true }
        openOutside(view.context, Intent(Intent.ACTION_VIEW, Uri.parse(fallback))) -> false
        else -> { hooks.onNotice(R.string.web_app_unavailable); false }
    }
}

private fun openOutside(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent.addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    Log.i(TAG, "no handler for ${intent.data?.scheme}: ${e.message}"); false
} catch (e: SecurityException) {
    Log.i(TAG, "not allowed: ${e.message}"); false
} catch (e: RuntimeException) {
    Log.i(TAG, "cannot launch ${intent.data?.scheme}: ${e.message}"); false
}
