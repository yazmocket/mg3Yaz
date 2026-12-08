package app.layby

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/** Shared WebView setup for the phone and the car, so both use the same sign-ins (cookies). */
object WebSetup {
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/%s Safari/537.36"
    /** Real Chrome on Android hides the phone model and exact version this way ("reduced" user agent). */
    private const val ANDROID_UA =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/%s %sSafari/537.36"

    /**
     * Every page load starts here. The in-app browser adds "X-Requested-With: <our app>" to requests; Chrome
     * never does, and some sites' front doors turn that away (Paramount+: "403 / Error 54113"). Android's switch
     * to stop it doesn't work on every phone, so the first load also overrides it.
     */
    fun load(web: WebView, url: String) = web.loadUrl(url, mapOf("X-Requested-With" to ""))

    /**
     * Chrome lists its brands in client hints together with a "fake" brand whose spelling, version and order
     * change with each Chrome version (Chromium's GREASE rule). Copy that rule exactly, so we look like the
     * same Chrome version a site would expect (ours used to say "Not_A Brand" in the wrong order).
     */
    private fun chromeBrands(major: Int, full: String): List<androidx.webkit.UserAgentMetadata.BrandVersion> {
        fun brand(b: String, v: String, f: String) =
            androidx.webkit.UserAgentMetadata.BrandVersion.Builder().setBrand(b).setMajorVersion(v).setFullVersion(f).build()
        val chars = listOf(" ", "(", ":", "-", ".", "/", ")", ";", "=", "?", "_")
        val versions = listOf("8", "99", "24")
        val grease = brand("Not" + chars[major % chars.size] + "A" + chars[(major + 1) % chars.size] + "Brand",
            versions[major % versions.size], versions[major % versions.size] + ".0.0.0")
        val orders = listOf(intArrayOf(0, 1, 2), intArrayOf(0, 2, 1), intArrayOf(1, 0, 2), intArrayOf(1, 2, 0), intArrayOf(2, 0, 1), intArrayOf(2, 1, 0))
        val o = orders[major % orders.size]
        val out = arrayOfNulls<androidx.webkit.UserAgentMetadata.BrandVersion>(3)
        out[o[0]] = grease
        out[o[1]] = brand("Chromium", "$major", full)
        out[o[2]] = brand("Google Chrome", "$major", full)
        return out.map { it!! }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(web: WebView, appContext: Context) {
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
        }
        // Don't announce "this is an app's built-in browser" (X-Requested-With header): some sites refuse logins then.
        try {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                androidx.webkit.WebSettingsCompat.setRequestedWithHeaderOriginAllowList(web.settings, emptySet())
        } catch (e: Throwable) {}
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.addJavascriptInterface(WatchBridge(appContext), "CarHubBridge")
        Consent.install(web)
    }

    /** YouTube TV (youtube.com/tv): look like a Samsung TV so YouTube shows its TV version. */
    fun setTv(web: WebView) {
        web.settings.userAgentString = TizenTube.TV_UA
        web.settings.loadWithOverviewMode = false
        web.settings.builtInZoomControls = false
        try {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.USER_AGENT_METADATA)) {
                val meta = androidx.webkit.UserAgentMetadata.Builder()
                    .setPlatform("Linux").setPlatformVersion("").setMobile(false).setModel("")
                    .build()
                androidx.webkit.WebSettingsCompat.setUserAgentMetadata(web.settings, meta)
            }
        } catch (e: Throwable) {}
    }

    /** Streaming sites block the in-app browser's default identity, so we look like normal Chrome. */
    fun setDesktop(web: WebView, desktop: Boolean) {
        val def = WebSettings.getDefaultUserAgent(web.context)
        val chrome = Regex("Chrome/([\\d.]+)").find(def)?.groupValues?.get(1) ?: "131.0.0.0"
        val major = chrome.substringBefore('.').toIntOrNull() ?: 131
        // Big screens (tablets, unfolded foldables) get the tablet version of sites, as in Chrome.
        val tablet = web.context.resources.configuration.smallestScreenWidthDp >= 600
        web.settings.userAgentString =
            if (desktop) DESKTOP_UA.format("$major.0.0.0")
            else ANDROID_UA.format("$major.0.0.0", if (tablet) "" else "Mobile ")
        web.settings.loadWithOverviewMode = desktop
        web.settings.builtInZoomControls = true
        // The browser also describes itself in "client hints"; make them match, or sites like DAZN see two
        // different devices at once and reject the login.
        try {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.USER_AGENT_METADATA)) {
                val meta = androidx.webkit.UserAgentMetadata.Builder()
                    .setBrandVersionList(chromeBrands(major, chrome))
                    .setFullVersion(chrome)
                    .setPlatform(if (desktop) "Windows" else "Android")
                    .setPlatformVersion(if (desktop) "15.0.0" else "15.0.0")
                    .setArchitecture(if (desktop) "x86" else "arm")
                    .setBitness(64)
                    .setMobile(!desktop && !tablet)
                    .setModel(if (desktop) "" else android.os.Build.MODEL)
                    .build()
                androidx.webkit.WebSettingsCompat.setUserAgentMetadata(web.settings, meta)
            }
        } catch (e: Throwable) {}
    }
}

class CarHubWebClient : WebViewClient() {
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
        if (!request.isForMainFrame && AdBlock.blocks(request.url.host)) return AdBlock.emptyResponse()
        return null
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        // Stay inside the app: block "open in the Netflix app", intent:// and store links.
        val scheme = request.url.scheme ?: return true
        if (scheme != "http" && scheme != "https") return true
        if (!request.isForMainFrame) return false
        // "Get our app" pages (Play Store, App Store) instead of the video: stay on the service's page.
        val host = request.url.host.orEmpty()
        val path = request.url.path.orEmpty()
        if ((host == "play.google.com" && path.startsWith("/store")) || host == "apps.apple.com" || host == "itunes.apple.com") {
            android.widget.Toast.makeText(view.context, "Ce service veut ouvrir son appli. mg3Yaz reste sur le site.", android.widget.Toast.LENGTH_SHORT).show()
            return true
        }
        // Every new page, not only the first one, goes without the in-app-browser header (see WebSetup.load).
        // Redirects carry the headers of the page that started them; only plain links and GET forms are redone.
        if (!request.isRedirect && request.method.equals("GET", ignoreCase = true)) {
            val headers = HashMap<String, String>(request.requestHeaders)
            headers["X-Requested-With"] = ""
            view.url?.let { headers["Referer"] = it }
            view.loadUrl(request.url.toString(), headers)
            return true
        }
        return false
    }

    override fun onPageFinished(view: WebView, url: String?) {
        view.evaluateJavascript(Js.WATCH_TRACKER, null)
        view.evaluateJavascript(Js.KEYBOARD_HOOK, null) // does nothing outside the car screen
        TizenTube.inject(view) // only on youtube.com/tv
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) Consent.runNow(view)
        CookieManager.getInstance().flush()
    }
}

class CarHubChromeClient(
    private val onShow: ((View, WebChromeClient.CustomViewCallback) -> Unit)? = null,
    private val onHide: (() -> Unit)? = null,
) : WebChromeClient() {

    /** Allows protected (DRM) video — Netflix, Disney+, Prime, DAZN, Sky need this. */
    override fun onPermissionRequest(request: PermissionRequest) {
        val ok = request.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
        if (ok.isNotEmpty()) request.grant(ok.toTypedArray()) else request.deny()
    }

    override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        val show = onShow
        if (show != null) show(view, callback) else super.onShowCustomView(view, callback)
    }

    override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
        if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR || m.message().contains("TizenTube", true))
            DebugLog.log("console ${m.messageLevel()}: ${m.message().take(300)} (${m.sourceId().takeLast(60)}:${m.lineNumber()})")
        return super.onConsoleMessage(m)
    }

    override fun onHideCustomView() {
        val hide = onHide
        if (hide != null) hide() else super.onHideCustomView()
    }
}

/** Receives "now playing" reports from the page (see Js.WATCH_TRACKER). Runs on a background thread. */
/** Car screen only: a page's text box was tapped, so open the car's keyboard (what you type goes into that box). */
object CarKeys {
    private var last = 0L

    @JavascriptInterface
    fun focused() {
        Net.main.post {
            val now = System.currentTimeMillis()
            if (now - last < 2000) return@post
            last = now
            CarController.openKeyboard?.invoke()
        }
    }
}

class WatchBridge(private val appContext: Context) {
    @JavascriptInterface
    fun watching(url: String, title: String, subtitle: String, art: String, position: Int, duration: Int) {
        WatchStore.report(appContext, url, title, subtitle, art, position, duration)
    }
}
