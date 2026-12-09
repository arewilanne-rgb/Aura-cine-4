package com.example.browser

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/**
 * Fast native ad, tracker, video-ad (VAST/IMA), and strict behavioral
 * popup/redirect shield for Android WebView.
 */
object AuraAdBlocker {

    enum class NavigationDecision {
        ALLOW,
        BLOCK_SILENT,
        BLOCK_PROMPT,
    }

    private val AD_DOMAINS: Set<String> = hashSetOf(
        // Major display, banner & programmatic ad networks
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "adservice.google.fr",
        "googletagmanager.com",
        "google-analytics.com",
        "2mdn.net",
        "amazon-adsystem.com",
        "criteo.com",
        "criteo.net",
        "outbrain.com",
        "outbrainimg.com",
        "taboola.com",
        "taboola.fr",
        "teads.tv",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "appnexus.com",
        "adnxs.com",
        "smartadserver.com",
        "casalemedia.com",
        "indexww.com",
        "adsrvr.org",
        "bidswitch.net",
        "sharethrough.com",
        "triplelift.com",
        "33across.com",
        "media.net",
        "yieldmo.com",
        "sovrn.com",
        "lijit.com",
        "mgid.com",
        "revcontent.com",
        "zemanta.com",
        "quantserve.com",
        "scorecardresearch.com",
        "moatads.com",
        "doubleverify.com",
        "adsafeprotected.com",
        "iasds01.com",
        "adform.net",
        "adcolony.com",
        "weborama.fr",
        "xiti.com",
        "atinternet.com",
        "hotjar.com",
        "clarity.ms",
        "omtrdc.net",
        "demdex.net",
        "bluekai.com",
        "krxd.net",
        "rlcdn.com",
        "pippio.com",
        "tapad.com",
        "exelator.com",
        "chartboost.com",
        "applovin.com",
        "vungle.com",
        "inmobi.com",
        "mopub.com",
        "flurry.com",
        "branch.io",
        "appsflyer.com",
        "adjust.com",
        // Video ad servers (VAST / VMAP / IMA / pre-roll / mid-roll)
        "imasdk.googleapis.com",
        "fwmrm.net",
        "innovid.com",
        "spotxchange.com",
        "spotx.tv",
        "springserve.com",
        "connatix.com",
        "vidazoo.com",
        "primis.tech",
        "aniview.com",
        "brid.tv",
        "jwpltx.com",
        "adswizz.com",
        "tritondigital.com",
        "auditude.com",
        "tremorhub.com",
        "telaria.com",
        "stickyadstv.com",
        "smartclip.net",
        "unrulymedia.com",
        "lkqd.net",
        "vidoomy.com",
        "streamrail.net",
        "cedexis.com",
        // Streaming popups, popunders, click-hijack & redirect networks
        "popads.net",
        "popcash.net",
        "popmyads.com",
        "popunder.net",
        "popunderjs.com",
        "propellerads.com",
        "propu.sh",
        "exoclick.com",
        "exosrv.com",
        "realsrv.com",
        "magsrv.com",
        "pemsrv.com",
        "tsyndicate.com",
        "tsyndicate.net",
        "adsterra.com",
        "highperformanceformat.com",
        "topcreativeformat.com",
        "profitablegatecpm.com",
        "effectivegatecpm.com",
        "clickadu.com",
        "hilltopads.net",
        "hilltopads.com",
        "adcash.com",
        "acscdn.com",
        "trafficjunky.net",
        "trafficfactory.biz",
        "juicyads.com",
        "plugrush.com",
        "adspyglass.com",
        "clickaine.com",
        "monetag.com",
        "alwingulla.com",
        "pushame.com",
        "pushub.net",
        "pushwelcome.com",
        "notifpush.com",
        "onclkds.com",
        "onclickalgo.com",
        "onclickclear.com",
        "onclickmax.com",
        "onclickperformance.com",
        "onclickrev.com",
        "onmarshtompor.com",
        "outoctillery.com",
        "deloplen.com",
        "dolohen.com",
        "betteradsystem.com",
        "bidgear.com",
        "galaksion.com",
        "evadav.com",
        "richpush.co",
        "rollerads.com",
        "zeropark.com",
        "admaven.com",
        "ad-maven.com",
        "a-ads.com",
        "bitmedia.io",
        "coinzilla.com",
        "skimresources.com",
        "viglink.com",
        "adf.ly",
        "adfoc.us",
        "ouo.io",
        "ouo.press",
        "bc.vc",
        "shorte.st",
        "shrinkme.io",
        "exe.io",
        "fc.lc",
        "linkvertise.com",
        "adskeeper.com",
        "adskeeper.co.uk",
        "adtrue.com",
        "trafficstars.com",
        "ero-advertising.com",
        "adtng.com",
        "betrad.com",
        "adroll.com",
        "bcdnx.com",
        "clksite.com",
        "directrev.com",
        "etoads.net",
        "go2cloud.org",
        "hitcpm.com",
        "mndtrk.com",
        "mybetterdl.com",
        "o333o.com",
        "retagapp.com",
        "revrtb.com",
        "rtmark.net",
        "srvtrck.com",
        "steepto.com",
        "trackwilltrk.com",
        "trckapp.com",
        "voluumtrk.com",
        "wpadmngr.com",
        "yllix.com",
        "1xbet.com",
        "bet365.com",
        "melbet.com",
        "stake.com",
        "livejasmin.com",
        "stripchat.com",
        "stripcash.com",
        "chaturbate.com",
        "bongacams.com",
        "camsoda.com",
        // In-page push, vignette & rotating streaming popup networks
        "kulroakonsu.net",
        "gloaphoo.net",
        "gizokraijaw.net",
        "choupsee.com",
        "woakoo.com",
        "upskittyan.com",
        "thubanoa.com",
        "al5sm.com",
        "fpyf8.com",
        "push-sdk.com",
        "notix.io",
        "gravitec.net",
        "pushcrew.com",
        "pushnami.com",
        "izooto.com",
        "webpushs.com",
        "sendpulse.com",
        "clickadilla.com",
        "bidvertiser.com",
        "revenuehits.com",
        "propellerclick.com",
        "inpagepush.com",
        "pushground.com",
        "richads.com",
        "mybid.io",
        "kadam.net",
        "onclickprediction.com",
        "onclckmn.com",
        "onclckinpg.com",
        "onclckbnr.com",
        "whos.amung.us",
        "histats.com",
        "mc.yandex.ru",
        "acint.net",
        "adnium.com",
        "adxpansion.com",
        "exdynsrv.com",
        "ad-score.com",
        "doublepimp.com",
        "trafficforce.com",
        "twinrdsrv.com",
        "syndication.realsrv.com",
    )

    private val AD_HOST_PREFIXES = listOf(
        "ads.",
        "ad.",
        "adserver.",
        "adservice.",
        "adsystem.",
        "adtrack.",
        "analytics.",
        "pubads.",
        "pagead.",
        "pagead2.",
        "popunder.",
        "popups.",
        "popup.",
        "vast.",
        "banners.",
        "trk.",
        "track.",
        "click.",
        "clicks.",
        "clk.",
        "go.ad",
    )

    private val AD_PATH_TOKENS = listOf(
        "/pagead/",
        "/adsbygoogle.js",
        "/gpt.js",
        "/pubads_impl",
        "/ima3.js",
        "/ima3_debug.js",
        "/api/stats/ads",
        "/get_midroll_info",
        "/pcs/activeview",
        "/vast.xml",
        "/vmap.xml",
        "/vast-tag",
        "/prebid.js",
        "/popunder",
        "/clickunder",
        "/popads",
        "/adserver/",
        "/ad_break",
        "/afu.php",
        "/apu.php",
        "/ntfc.php",
        "/vignette.min.js",
        "/vignette.js",
        "/inpagepush",
        "/in-page-push",
        "/sw-check-permissions",
        "/pfe/current/",
        "/blockadblock",
        "/fuckadblock",
    )

    private val SUSPICIOUS_REDIRECT_PATH_TOKENS = listOf(
        "/popunder",
        "/clickunder",
        "/redirect/ad",
        "/afu.php",
        "/out.php",
        "/go.php",
        "/lander",
        "/interstitial",
        "/cpa/",
        "/offer/",
    )

    private val SUSPICIOUS_QUERY_TOKENS = listOf(
        "clickid=",
        "click_id=",
        "aff_id=",
        "affid=",
        "zoneid=",
        "zone_id=",
        "subid=",
        "sub_id=",
        "popunder",
        "clickunder",
        "ad_type=",
        "banid=",
        "campaign_id=",
        "pub_id=",
    )

    private val SEARCH_ENGINE_BASE_DOMAINS = hashSetOf(
        "google.com",
        "google.fr",
        "google.be",
        "google.ch",
        "google.ca",
        "duckduckgo.com",
        "bing.com",
        "qwant.com",
        "ecosia.org",
        "startpage.com",
        "yahoo.com",
        "yahoo.fr",
        "brave.com",
    )

    private val TRUSTED_AUTH_DOMAINS = hashSetOf(
        "accounts.google.com",
        "appleid.apple.com",
        "login.microsoftonline.com",
        "login.live.com",
        "auth.france.tv",
    )

    private val SAME_FAMILY_GROUPS = listOf(
        setOf("youtube.com", "youtu.be", "googlevideo.com"),
        setOf("google.fr", "google.com", "google.be", "google.ch", "google.ca"),
        setOf("dailymotion.com", "dai.ly"),
        setOf("france.tv", "francetvinfo.fr"),
        setOf("arte.tv", "arte-tv.com"),
        setOf("twitch.tv", "ttvnw.net"),
        setOf("vimeo.com", "vimeocdn.com"),
        setOf("plex.tv", "plex.direct"),
    )

    fun isAdDomain(rawHost: String?): Boolean {
        val host = rawHost?.trim()?.lowercase().orEmpty()
        if (host.isEmpty()) return false
        if (AD_DOMAINS.contains(host)) return true

        // Walk parent domains (e.g. "googleads.g.doubleclick.net" -> "doubleclick.net")
        var dotIndex = host.indexOf('.')
        while (dotIndex > 0 && dotIndex < host.length - 1) {
            val suffix = host.substring(dotIndex + 1)
            if (AD_DOMAINS.contains(suffix)) return true
            dotIndex = host.indexOf('.', dotIndex + 1)
        }

        // Known dedicated ad/tracker subdomains (never matching root video portals)
        if (AD_HOST_PREFIXES.any { host.startsWith(it) }) {
            return true
        }
        return false
    }

    fun isSuspiciousRedirectSignature(uri: Uri): Boolean {
        val path = uri.path.orEmpty().lowercase()
        val query = uri.query.orEmpty().lowercase()
        if (SUSPICIOUS_REDIRECT_PATH_TOKENS.any { path.contains(it) }) return true
        if (SUSPICIOUS_QUERY_TOKENS.any { query.contains(it) }) return true
        return false
    }

    fun shouldBlockRequest(uri: Uri, mainPageHost: String?): Boolean {
        val host = uri.host?.lowercase() ?: return false
        if (isAdDomain(host)) return true

        val path = uri.path.orEmpty().lowercase()
        val query = uri.query.orEmpty().lowercase()

        // Explicit YouTube / Google Video ad endpoints (never block normal video playback)
        if (host.endsWith("youtube.com") || host.endsWith("youtu.be")) {
            if (path.startsWith("/pagead/") ||
                path.startsWith("/api/stats/ads") ||
                path.startsWith("/ptracking") ||
                path.startsWith("/get_midroll_info") ||
                path.startsWith("/pcs/activeview") ||
                path == "/youtubei/v1/log_event"
            ) {
                return true
            }
        }
        if (host.endsWith("googlevideo.com")) {
            if (query.contains("oad=") || query.contains("adformat=")) {
                return true
            }
        }

        // Targeted ad script / VAST / VMAP paths on subresources
        if (AD_PATH_TOKENS.any { path.contains(it) }) {
            return true
        }

        // Third-party VAST/VMAP, vignette, in-page-push, or popunder script/tracker signatures
        val isThirdParty = !mainPageHost.isNullOrBlank() && !isSameSite(host, mainPageHost)
        if (isThirdParty) {
            if (query.contains("vast=") ||
                query.contains("vmap=") ||
                query.contains("ad_type=video") ||
                query.contains("zoneid=") ||
                query.contains("zone_id=") ||
                query.contains("vignette=") ||
                query.contains("ipp=")
            ) {
                return true
            }
            if (path.endsWith("/tag.min.js") ||
                path.endsWith("/400.js") ||
                path.endsWith("/401.js") ||
                path.contains("/400/") ||
                path.contains("/401/") ||
                path.contains("/inpage/") ||
                path.contains("/ipp.js") ||
                path.contains("/vignette/")
            ) {
                return true
            }
        }

        return false
    }

    /**
     * Evaluates a top-level navigation or popup attempt under the strict external shield.
     * - Known ad domains, non-HTTP(S) schemes, script-driven cross-site redirects (no gesture),
     *   and click-tracker URLs are silently blocked.
     * - Other cross-site redirects or new-window popups are blocked with an "Autoriser" prompt
     *   unless the target base domain was explicitly allowed for this session or navigated from
     *   a search engine result.
     */
    fun evaluateNavigation(
        targetUri: Uri,
        currentPageHost: String?,
        hasUserGesture: Boolean,
        isRedirect: Boolean,
        isNewWindow: Boolean,
        allowedSessionBaseDomains: Set<String> = emptySet(),
    ): NavigationDecision {
        val scheme = targetUri.scheme?.lowercase() ?: return NavigationDecision.BLOCK_SILENT
        if (scheme != "http" && scheme != "https") return NavigationDecision.BLOCK_SILENT

        val host = targetUri.host?.lowercase() ?: return NavigationDecision.BLOCK_SILENT
        if (isAdDomain(host)) return NavigationDecision.BLOCK_SILENT

        // Same site or same trusted brand family (e.g. youtu.be -> youtube.com)
        if (currentPageHost.isNullOrBlank() || isSameFamily(host, currentPageHost)) {
            if (isNewWindow && isSuspiciousRedirectSignature(targetUri)) {
                return NavigationDecision.BLOCK_SILENT
            }
            return NavigationDecision.ALLOW
        }

        // Target explicitly allowed by user during this session (URL bar, Home Hub, Favorites, or "Autoriser")
        val targetBase = baseDomain(host)
        if (targetBase.isNotEmpty() && allowedSessionBaseDomains.contains(targetBase)) {
            return NavigationDecision.ALLOW
        }

        // Known ad/click-tracker signature on cross-site navigation -> silent block
        if (isSuspiciousRedirectSignature(targetUri)) {
            return NavigationDecision.BLOCK_SILENT
        }

        // Automatic script / meta / timer cross-site redirect without user gesture -> silent block
        if (!hasUserGesture) {
            return NavigationDecision.BLOCK_SILENT
        }

        // Trusted SSO login popups initiated by user click
        if (TRUSTED_AUTH_DOMAINS.contains(host)) {
            return NavigationDecision.ALLOW
        }

        // Clicking an organic result on a search engine stays seamless
        if (isSearchEngine(currentPageHost) && !isRedirect) {
            return NavigationDecision.ALLOW
        }

        // Strict mode: any other cross-site popup, HTTP redirect, or external link jump
        // is intercepted so the user stays on the video and can tap "Autoriser" if desired.
        return NavigationDecision.BLOCK_PROMPT
    }

    fun isSearchEngine(rawHost: String?): Boolean {
        val base = baseDomain(rawHost)
        return base.isNotEmpty() && SEARCH_ENGINE_BASE_DOMAINS.contains(base)
    }

    fun isSameFamily(hostA: String?, hostB: String?): Boolean {
        val a = baseDomain(hostA)
        val b = baseDomain(hostB)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        return SAME_FAMILY_GROUPS.any { group -> group.contains(a) && group.contains(b) }
    }

    fun isSameSite(hostA: String?, hostB: String?): Boolean {
        val a = baseDomain(hostA)
        val b = baseDomain(hostB)
        return a.isNotEmpty() && a == b
    }

    fun baseDomain(rawHost: String?): String {
        val host = rawHost?.trim()?.lowercase().orEmpty()
            .removePrefix("www.")
            .removePrefix("m.")
        if (host.isEmpty()) return ""
        val parts = host.split('.')
        return if (parts.size >= 2) "${parts[parts.size - 2]}.${parts[parts.size - 1]}" else host
    }

    fun emptyResponseFor(uri: Uri): WebResourceResponse {
        val path = uri.path.orEmpty().lowercase()
        val mime = when {
            path.endsWith(".js") || path.endsWith(".mjs") -> "application/javascript"
            path.endsWith(".css") -> "text/css"
            path.endsWith(".json") -> "application/json"
            path.endsWith(".xml") -> "application/xml"
            else -> "text/plain"
        }
        val body = when (mime) {
            "application/json" -> "{}"
            "application/xml" -> "<VAST version=\"3.0\"/>"
            else -> ""
        }
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cache-Control" to "no-store",
        )
        return WebResourceResponse(
            mime,
            "utf-8",
            200,
            "OK",
            headers,
            ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
        )
    }
}
