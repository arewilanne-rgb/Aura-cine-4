package com.example.browser

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.os.SystemClock
import android.view.View
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.FilterInputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object AuraScriptLoader {
    @Volatile
    private var cachedScript: String? = null

    suspend fun preloadAsync(context: Context) {
        if (cachedScript != null) return
        withContext(Dispatchers.IO) {
            load(context.applicationContext)
        }
    }

    private val scriptModules = listOf(
        "aura/01-bridge-core.js",
        "aura/02-worklets-motion.js",
        "aura/03-worklet-immersion.js",
        "aura/04-audio-graph.js",
        "aura/05-hud-and-shield.js",
    )

    fun load(context: Context): String {
        cachedScript?.let { return it }
        synchronized(this) {
            cachedScript?.let { return it }
            val script = scriptModules.joinToString("\n") { assetPath ->
                context.assets.open(assetPath).use { stream ->
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
                }
            }
            cachedScript = script
            return script
        }
    }
}

class AuraWebViewClient(
    private val context: Context,
    private val bridge: AuraBridge,
    private val onPageStateChanged: (url: String, title: String?, loading: Boolean, canGoBack: Boolean, canGoForward: Boolean) -> Unit,
    private val onAdBlocked: () -> Unit = {},
    private val allowedSessionBaseDomainsProvider: () -> Set<String> = { emptySet() },
    private val onRedirectBlocked: (url: String, host: String) -> Unit = { _, _ -> },
    private val localMediaServer: AuraLocalMediaServer? = null,
    private val onRendererCrashed: (WebView?) -> Unit = {},
) : WebViewClient() {

    private data class DnsCacheEntry(
        val isPublicOnly: Boolean,
        val expiresAtMs: Long,
    )

    @Volatile
    private var currentMainHost: String = ""

    @Volatile
    private var currentMainUrl: String = ""

    private val announcedSubframeStreams = ConcurrentHashMap.newKeySet<String>()

    private val dnsCache = ConcurrentHashMap<String, DnsCacheEntry>()

    @Volatile
    private var relayClientInitialized = false

    private val relayClient: OkHttpClient by lazy {
        relayClientInitialized = true
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(okhttp3.ConnectionPool(16, 5, TimeUnit.MINUTES))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun shutdown() {
        if (!relayClientInitialized) return
        runCatching {
            relayClient.dispatcher.cancelAll()
            relayClient.connectionPool.evictAll()
        }
    }

    private fun injectAuraScript(view: WebView?) {
        val webView = view ?: return
        val url = webView.url ?: return
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val script = runCatching { AuraScriptLoader.load(context) }.getOrNull() ?: return
        webView.evaluateJavascript(script, null)
    }

    private fun injectAuraScriptIfMissing(view: WebView?) {
        val webView = view ?: return
        val url = webView.url ?: return
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        webView.evaluateJavascript("(function(){return window.__auraCine?'1':'0';})()") { result ->
            if (result != "\"1\"") {
                injectAuraScript(webView)
            }
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val req = request ?: return false
        val uri = req.url ?: return false
        val scheme = uri.scheme?.lowercase() ?: return true
        if (scheme != "http" && scheme != "https") {
            if (bridge.isAdBlockEnabled()) onAdBlocked()
            return true
        }
        if (uri.host.equals(AuraLocalMediaServer.LOCAL_HOST, ignoreCase = true)) {
            return false
        }
        if (!bridge.isAdBlockEnabled()) return false

        // Embedded player iframes: only block known ad/tracker URLs, never break video embeds
        if (!req.isForMainFrame) {
            if (AuraAdBlocker.isAdDomain(uri.host) || AuraAdBlocker.isSuspiciousRedirectSignature(uri)) {
                onAdBlocked()
                return true
            }
            return false
        }

        val effectiveHost = currentMainHost.ifBlank {
            runCatching { Uri.parse(view?.url.orEmpty()).host?.lowercase().orEmpty() }.getOrDefault("")
        }
        return when (
            AuraAdBlocker.evaluateNavigation(
                targetUri = uri,
                currentPageHost = effectiveHost,
                hasUserGesture = req.hasGesture(),
                isRedirect = req.isRedirect,
                isNewWindow = false,
                allowedSessionBaseDomains = allowedSessionBaseDomainsProvider(),
            )
        ) {
            AuraAdBlocker.NavigationDecision.ALLOW -> false
            AuraAdBlocker.NavigationDecision.BLOCK_SILENT -> {
                onAdBlocked()
                true
            }
            AuraAdBlocker.NavigationDecision.BLOCK_PROMPT -> {
                onAdBlocked()
                onRedirectBlocked(uri.toString(), uri.host.orEmpty())
                true
            }
        }
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        if (!url.isNullOrBlank()) {
            currentMainUrl = url
            currentMainHost = runCatching { Uri.parse(url).host?.lowercase().orEmpty() }.getOrDefault("")
            announcedSubframeStreams.clear()
            if (bridge.isAdBlockEnabled() &&
                currentMainHost != AuraLocalMediaServer.LOCAL_HOST &&
                (url.startsWith("http://") || url.startsWith("https://"))
            ) {
                view?.evaluateJavascript(EARLY_POPUP_SHIELD_JS, null)
            }
        }
        if (view != null && !url.isNullOrBlank()) {
            onPageStateChanged(url, view.title, true, view.canGoBack(), view.canGoForward())
        }
    }

    override fun onPageCommitVisible(view: WebView?, url: String?) {
        super.onPageCommitVisible(view, url)
        if (!url.isNullOrBlank()) {
            currentMainUrl = url
            currentMainHost = runCatching { Uri.parse(url).host?.lowercase().orEmpty() }.getOrDefault("")
        }
        injectAuraScript(view)
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        injectAuraScriptIfMissing(view)
        if (view != null && !url.isNullOrBlank()) {
            onPageStateChanged(url, view.title, false, view.canGoBack(), view.canGoForward())
        }
    }

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        runCatching {
            (view?.parent as? android.view.ViewGroup)?.removeView(view)
            view?.destroy()
        }
        onRendererCrashed(view)
        return true
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?
    ): WebResourceResponse? {
        val req = request ?: return null
        val uri: Uri = req.url ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return null
        }
        if (uri.host.equals(AuraLocalMediaServer.LOCAL_HOST, ignoreCase = true)) {
            return localMediaServer?.handleRequest(req)
        }
        if (bridge.isAdBlockEnabled() && !req.isForMainFrame &&
            AuraAdBlocker.shouldBlockRequest(uri, currentMainHost)
        ) {
            onAdBlocked()
            return AuraAdBlocker.emptyResponseFor(uri)
        }
        if (!req.method.equals("GET", ignoreCase = true)) {
            return null
        }
        val host = uri.host?.lowercase() ?: return null

        // Detect playable direct streams (.m3u8, .mp4, .webm, .mpd) loaded inside cross-origin player iframes
        if (!req.isForMainFrame && host != AuraLocalMediaServer.LOCAL_HOST && isAnnounceableStreamUri(uri)) {
            val streamUrl = uri.toString()
            if (announcedSubframeStreams.size < 32 && announcedSubframeStreams.add(streamUrl)) {
                runCatching { bridge.found(streamUrl, currentMainUrl.ifBlank { streamUrl }) }
            }
        }

        if (!bridge.isMediaHostUnlocked(host)) {
            return null
        }
        // Skip non-media assets (images, scripts, CSS, JSON, fonts) before DNS or OkHttp
        if (!isLikelyMediaRequest(req, uri)) {
            return null
        }
        // Verify DNS resolves exclusively to public routable addresses (60s TTL cache)
        if (!resolvesToPublicAddressesOnly(host)) {
            return null
        }

        // Anonymous media-only CORS relay with SSRF-checked CDN redirect following (up to 5 hops)
        return runCatching {
            val response = executeRelayWithSafeRedirects(req, uri) ?: return@runCatching null
            val body = response.body
            if (!response.isSuccessful || body == null) {
                response.close()
                return@runCatching null
            }
            val finalPath = response.request.url.encodedPath
            val contentType = response.header("Content-Type") ?: "application/octet-stream"
            val mimeType = contentType.substringBefore(';').trim().lowercase()
            if (!isAllowedMediaResponse(mimeType, finalPath)) {
                response.close()
                return@runCatching null
            }

            val encoding = contentType.substringAfter("charset=", "").substringBefore(';').trim().ifBlank { null }
            val headers = LinkedHashMap<String, String>()
            for (i in 0 until response.headers.size) {
                val name = response.headers.name(i)
                if (!name.equals("Set-Cookie", ignoreCase = true)) {
                    headers[name] = response.headers.value(i)
                }
            }
            headers["Access-Control-Allow-Origin"] = "*"
            headers["Access-Control-Expose-Headers"] = "Content-Length, Content-Range, Accept-Ranges"

            val reason = response.message.ifBlank {
                if (response.code == 206) "Partial Content" else "OK"
            }
            val closed = AtomicBoolean(false)
            val managedStream = object : FilterInputStream(body.byteStream()) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        if (closed.compareAndSet(false, true)) {
                            runCatching { response.close() }
                        }
                    }
                }
            }
            try {
                WebResourceResponse(
                    mimeType,
                    encoding,
                    response.code,
                    reason,
                    headers,
                    managedStream
                )
            } catch (e: Throwable) {
                runCatching { managedStream.close() }
                throw e
            }
        }.getOrNull()
    }

    private fun executeRelayWithSafeRedirects(
        req: WebResourceRequest,
        initialUri: Uri,
    ): okhttp3.Response? {
        var currentUrl = initialUri.toString()
        for (hop in 0..MAX_RELAY_REDIRECTS) {
            val builder = Request.Builder().url(currentUrl)
            req.requestHeaders.forEach { (key, value) ->
                if (ALLOWED_RELAY_REQUEST_HEADERS.contains(key.lowercase())) {
                    builder.header(key, value)
                }
            }
            val response = relayClient.newCall(builder.build()).execute()
            val code = response.code
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val location = response.header("Location")?.trim()
                response.close()
                if (location.isNullOrEmpty() || hop >= MAX_RELAY_REDIRECTS) {
                    return null
                }
                val resolvedHttpUrl = response.request.url.resolve(location) ?: return null
                val scheme = resolvedHttpUrl.scheme.lowercase()
                if (scheme != "http" && scheme != "https") return null
                val targetHost = resolvedHttpUrl.host.lowercase()
                if (!AuraBridge.isPublicHostName(targetHost) || !resolvesToPublicAddressesOnly(targetHost)) {
                    return null
                }
                currentUrl = resolvedHttpUrl.toString()
                continue
            }
            return response
        }
        return null
    }

    private fun isAnnounceableStreamUri(uri: Uri): Boolean {
        val lowerPath = uri.path.orEmpty().lowercase()
        if (NON_MEDIA_EXTENSIONS.any { lowerPath.endsWith(it) }) return false
        if (lowerPath.endsWith(".m3u8") ||
            lowerPath.endsWith(".mp4") ||
            lowerPath.endsWith(".webm") ||
            lowerPath.endsWith(".m4v") ||
            lowerPath.endsWith(".mpd")
        ) {
            return true
        }
        val lowerQuery = uri.query.orEmpty().lowercase()
        return lowerQuery.contains(".m3u8") || lowerQuery.contains("mime=video/mp4")
    }

    private fun isLikelyMediaRequest(req: WebResourceRequest, uri: Uri): Boolean {
        val lowerPath = uri.path.orEmpty().lowercase()
        if (NON_MEDIA_EXTENSIONS.any { lowerPath.endsWith(it) }) {
            return false
        }
        if (MEDIA_EXTENSIONS.any { lowerPath.endsWith(it) }) {
            return true
        }
        var hasRange = false
        var hasMediaAccept = false
        req.requestHeaders?.forEach { (key, value) ->
            when (key.lowercase()) {
                "range" -> if (value.isNotBlank()) hasRange = true
                "accept" -> {
                    val lowerAccept = value.lowercase()
                    if (lowerAccept.contains("video/") ||
                        lowerAccept.contains("audio/") ||
                        lowerAccept.contains("mpegurl") ||
                        lowerAccept.contains("dash+xml")
                    ) {
                        hasMediaAccept = true
                    }
                }
            }
        }
        if (hasRange || hasMediaAccept) return true

        val lowerQuery = uri.query.orEmpty().lowercase()
        return lowerPath.contains(".m3u8") ||
            lowerPath.contains(".mpd") ||
            lowerPath.contains(".m4s") ||
            lowerPath.contains(".mp4") ||
            lowerQuery.contains("mime=video") ||
            lowerQuery.contains("mime=audio") ||
            lowerQuery.contains(".m3u8") ||
            lowerQuery.contains(".mpd")
    }

    private fun resolvesToPublicAddressesOnly(host: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        dnsCache[host]?.let { cached ->
            if (now < cached.expiresAtMs) {
                return cached.isPublicOnly
            }
        }
        val result = runCatching {
            val addresses = InetAddress.getAllByName(host)
            addresses.isNotEmpty() && addresses.all { addr ->
                !addr.isAnyLocalAddress &&
                    !addr.isLoopbackAddress &&
                    !addr.isLinkLocalAddress &&
                    !addr.isSiteLocalAddress &&
                    !addr.isMulticastAddress
            }
        }.getOrDefault(false)
        if (dnsCache.size >= 256) {
            dnsCache.clear()
        }
        dnsCache[host] = DnsCacheEntry(result, now + DNS_CACHE_TTL_MS)
        return result
    }

    private fun isAllowedMediaResponse(mimeType: String, path: String): Boolean {
        if (mimeType.startsWith("video/") ||
            mimeType.startsWith("audio/") ||
            mimeType == "application/vnd.apple.mpegurl" ||
            mimeType == "application/x-mpegurl" ||
            mimeType == "application/dash+xml" ||
            mimeType == "application/mp4"
        ) {
            return true
        }
        if (mimeType == "application/octet-stream") {
            val lowerPath = path.lowercase()
            return MEDIA_EXTENSIONS.any { lowerPath.endsWith(it) }
        }
        return false
    }

    companion object {
        private const val DNS_CACHE_TTL_MS = 60_000L
        private const val MAX_RELAY_REDIRECTS = 5
        private val ALLOWED_RELAY_REQUEST_HEADERS = setOf(
            "range",
            "if-range",
            "accept",
            "accept-encoding",
            "user-agent",
            "referer",
            "origin",
        )
        private val MEDIA_EXTENSIONS = listOf(
            ".mp4", ".m4s", ".m4v", ".m4a", ".webm", ".ts", ".aac", ".mp3", ".ogg",
            ".m3u8", ".mpd", ".cmfv", ".cmfa"
        )
        private val NON_MEDIA_EXTENSIONS = listOf(
            ".html", ".htm", ".css", ".js", ".mjs", ".json", ".jpg", ".jpeg", ".png",
            ".webp", ".gif", ".svg", ".ico", ".woff", ".woff2", ".ttf", ".otf", ".vtt", ".srt"
        )
        private const val EARLY_POPUP_SHIELD_JS =
            "(function(){if(window.__auraEarlyShield)return;window.__auraEarlyShield=1;" +
                "try{var srList=window.__auraShadowList||(window.__auraShadowList=[]);" +
                "var origAS=Element.prototype.attachShadow;" +
                "if(typeof origAS==='function'){Element.prototype.attachShadow=function(init){" +
                "var root=origAS.call(this,init);" +
                "try{if(!(this.hasAttribute&&this.hasAttribute('data-aura'))){srList.push({host:this,root:root});if(srList.length>160)srList.shift();if(typeof window.__auraHookMediaRoot==='function')window.__auraHookMediaRoot(root);}}catch(e){}" +
                "return root;};}}catch(e){}" +
                "try{var o=window.open;if(typeof o==='function'){window.open=function(u){" +
                "try{if(!u||u==='about:blank')return null;" +
                "var parsed=new URL(String(u),location.href);" +
                "if(parsed.origin!==location.origin)return null;}catch(e){return null;}" +
                "return o.apply(this,arguments);};}}catch(e){}" +
                "try{var origAC=HTMLAnchorElement.prototype.click;" +
                "if(typeof origAC==='function'){HTMLAnchorElement.prototype.click=function(){" +
                "try{var h=this.getAttribute&&this.getAttribute('href')||'';" +
                "var t=(this.getAttribute&&this.getAttribute('target')||'').toLowerCase();" +
                "if(h&&(t==='_blank'||!this.isConnected)){" +
                "var pu=new URL(h,location.href);" +
                "if(pu.origin!==location.origin)return;}}catch(e){}" +
                "return origAC.apply(this,arguments);};}}catch(e){}" +
                "try{if(window.Notification&&typeof Notification.requestPermission==='function'){" +
                "Notification.requestPermission=function(){return Promise.resolve('denied');};}}catch(e){}" +
                "})();"
    }
}

class AuraWebChromeClient(
    private val onProgressChangedCallback: (Int) -> Unit,
    private val onTitleChangedCallback: (String) -> Unit,
    private val onEnterFullscreen: (View, CustomViewCallback) -> Unit,
    private val onExitFullscreen: () -> Unit,
    private val adBlockEnabledProvider: () -> Boolean = { true },
    private val onAdBlocked: () -> Unit = {},
    private val allowedSessionBaseDomainsProvider: () -> Set<String> = { emptySet() },
    private val onRedirectBlocked: (url: String, host: String) -> Unit = { _, _ -> },
) : WebChromeClient() {

    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?
    ): Boolean {
        val webView = view ?: return false
        val adBlock = adBlockEnabledProvider()
        if (!isUserGesture) {
            if (adBlock) onAdBlocked()
            return false
        }
        val hit = runCatching { webView.hitTestResult }.getOrNull()
        val extraUrl = hit?.extra?.trim()
        val isAnchorHit = hit?.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
            hit?.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        if (isAnchorHit && !extraUrl.isNullOrBlank()) {
            val targetUri = runCatching { Uri.parse(extraUrl) }.getOrNull()
            val currentHost = runCatching { Uri.parse(webView.url.orEmpty()).host?.lowercase() }.getOrNull()
            if (targetUri != null &&
                (targetUri.scheme.equals("http", ignoreCase = true) ||
                    targetUri.scheme.equals("https", ignoreCase = true))
            ) {
                if (!adBlock) {
                    webView.loadUrl(extraUrl)
                    return false
                }
                when (
                    AuraAdBlocker.evaluateNavigation(
                        targetUri = targetUri,
                        currentPageHost = currentHost,
                        hasUserGesture = true,
                        isRedirect = false,
                        isNewWindow = true,
                        allowedSessionBaseDomains = allowedSessionBaseDomainsProvider(),
                    )
                ) {
                    AuraAdBlocker.NavigationDecision.ALLOW -> webView.loadUrl(extraUrl)
                    AuraAdBlocker.NavigationDecision.BLOCK_SILENT -> onAdBlocked()
                    AuraAdBlocker.NavigationDecision.BLOCK_PROMPT -> {
                        onAdBlocked()
                        onRedirectBlocked(extraUrl, targetUri.host.orEmpty())
                    }
                }
                return false
            }
        }
        // Block invisible play-button click-hijacks, JS window.open popups, and popunders
        if (adBlock) {
            onAdBlocked()
        }
        return false
    }

    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        onProgressChangedCallback(newProgress.coerceIn(0, 100))
    }

    override fun onReceivedTitle(view: WebView?, title: String?) {
        if (!title.isNullOrBlank()) {
            onTitleChangedCallback(title)
        }
    }

    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
        if (view != null && callback != null) {
            onEnterFullscreen(view, callback)
        }
    }

    override fun onHideCustomView() {
        onExitFullscreen()
    }

    override fun onJsAlert(
        view: WebView?,
        url: String?,
        message: String?,
        result: JsResult?
    ): Boolean {
        if (adBlockEnabledProvider() && isSpamDialogMessage(message)) {
            onAdBlocked()
            result?.cancel()
            return true
        }
        return super.onJsAlert(view, url, message, result)
    }

    override fun onJsConfirm(
        view: WebView?,
        url: String?,
        message: String?,
        result: JsResult?
    ): Boolean {
        if (adBlockEnabledProvider() && isSpamDialogMessage(message)) {
            onAdBlocked()
            result?.cancel()
            return true
        }
        return super.onJsConfirm(view, url, message, result)
    }

    private fun isSpamDialogMessage(message: String?): Boolean {
        val m = message?.lowercase().orEmpty()
        if (m.isBlank()) return false
        return m.contains("http://") ||
            m.contains("https://") ||
            m.contains("en savoir plus") ||
            m.contains("learn more") ||
            m.contains("télécharger") ||
            m.contains("download") ||
            m.contains("virus") ||
            m.contains("antivirus") ||
            m.contains("vpn") ||
            m.contains("casino") ||
            m.contains("bonus") ||
            m.contains("notification") ||
            m.contains("adblock")
    }

    override fun onPermissionRequest(request: PermissionRequest?) {
        if (request == null) return
        val allowed = request.resources.filter { resource ->
            resource == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
        }.toTypedArray()
        if (allowed.isNotEmpty()) {
            request.grant(allowed)
        } else {
            request.deny()
        }
    }
}
