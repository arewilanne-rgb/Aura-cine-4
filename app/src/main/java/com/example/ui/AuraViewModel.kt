package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.browser.AuraAdBlocker
import com.example.browser.AuraLocalMediaServer
import com.example.browser.DeviceAudioProbe
import com.example.browser.DeviceAudioSnapshot
import com.example.browser.LocalMediaEntry
import com.example.data.AuraCalMode
import com.example.data.AuraDeviceProfile
import com.example.data.AuraPreferencesRepository
import com.example.data.AuraSceneRespiration
import com.example.data.AuraSettings
import com.example.data.AuraSoundLook
import com.example.data.AuraSpaceMode
import com.example.data.AuraUiState
import com.example.data.BlockedRedirect
import com.example.data.DetectedStream
import com.example.data.HomeTab
import com.example.data.LiveHeadPose
import com.example.data.LocalVideoItem
import com.example.data.SiteFavorite
import com.example.player.dsp.TelemetryCsvLogger
import com.example.player.dsp.TelemetrySnapshot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class AuraViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = AuraPreferencesRepository(application)
    val deviceProbe = DeviceAudioProbe(application)
    val localMediaServer = AuraLocalMediaServer(application)
    val telemetryCsvLogger = TelemetryCsvLogger()

    private val _uiState = MutableStateFlow(AuraUiState())
    val uiState: StateFlow<AuraUiState> = _uiState.asStateFlow()

    private val allowedSessionBaseDomains = ConcurrentHashMap.newKeySet<String>()

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.FRANCE)
    @Volatile
    private var lastActiveCalMode: AuraCalMode = AuraCalMode.NEXT

    private fun formatTimestamp(): String = synchronized(timeFormat) {
        timeFormat.format(Date())
    }

    init {
        deviceProbe.startObserving(::onDeviceSnapshot)
        viewModelScope.launch {
            repository.settingsFlow.collect { saved ->
                if (saved.calMode == AuraCalMode.NEXT || saved.calMode == AuraCalMode.CUSTOM) {
                    lastActiveCalMode = saved.calMode
                }
                _uiState.update { it.copy(settings = saved) }
            }
        }
        viewModelScope.launch {
            repository.favoritesFlow.collect { savedFavorites ->
                _uiState.update { it.copy(favorites = savedFavorites) }
            }
        }
        viewModelScope.launch {
            repository.localVideosFlow.collect { savedLocalVideos ->
                val validIds = HashSet<String>(savedLocalVideos.size)
                savedLocalVideos.forEach { item ->
                    validIds.add(item.id)
                    runCatching { Uri.parse(item.uriString) }.getOrNull()?.let { parsedUri ->
                        localMediaServer.register(
                            LocalMediaEntry(
                                id = item.id,
                                uri = parsedUri,
                                title = item.title,
                                mimeType = item.mimeType,
                            )
                        )
                    }
                }
                localMediaServer.retainOnly(validIds)
                _uiState.update { it.copy(localVideos = savedLocalVideos) }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        deviceProbe.stopObserving()
    }

    fun currentSettings(): AuraSettings = _uiState.value.settings
    fun currentPauseCounter(): Int = _uiState.value.pauseCounter
    fun currentLiveHeadPose(): LiveHeadPose = _uiState.value.liveHeadPose
    fun allowedSessionBaseDomains(): Set<String> = allowedSessionBaseDomains.toSet()

    fun updateLiveHeadPose(pose: LiveHeadPose) {
        _uiState.update { state ->
            val prev = state.liveHeadPose
            if (prev.active == pose.active &&
                prev.faceDetected == pose.faceDetected &&
                kotlin.math.abs(prev.xMeters - pose.xMeters) < 0.004f &&
                kotlin.math.abs(prev.distMeters - pose.distMeters) < 0.008f
            ) {
                state
            } else {
                state.copy(liveHeadPose = pose)
            }
        }
    }

    fun setCalibrationRunning(running: Boolean) {
        _uiState.update { state ->
            if (state.isCalibrationRunning == running) state else state.copy(isCalibrationRunning = running)
        }
    }

    fun refreshDeviceSnapshot() {
        onDeviceSnapshot(deviceProbe.refresh())
    }

    fun onDeviceSnapshot(snapshot: DeviceAudioSnapshot) {
        _uiState.update { state ->
            val t = state.telemetry
            if (t.isExternalOutput == snapshot.isExternalOutput &&
                t.isLandscape == snapshot.isLandscape &&
                kotlin.math.abs(t.volumeDb - snapshot.volumeDb) < 0.25f
            ) {
                state
            } else {
                state.copy(
                    telemetry = t.copy(
                        isExternalOutput = snapshot.isExternalOutput,
                        isLandscape = snapshot.isLandscape,
                        volumeDb = snapshot.volumeDb,
                    )
                )
            }
        }
    }

    fun normalizeUserInputToUrl(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        val looksLikeDomain = !trimmed.contains(" ") && trimmed.contains(".")
        return if (looksLikeDomain) {
            "https://$trimmed"
        } else {
            val query = URLEncoder.encode(trimmed, "UTF-8")
            "https://www.google.fr/search?q=$query"
        }
    }

    fun normalizeFavoriteUrl(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val candidate = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val uri = runCatching { Uri.parse(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if ((scheme != "http" && scheme != "https") || host.isNullOrBlank() || !host.contains('.')) {
            return null
        }
        return candidate
    }

    fun openUrl(rawInput: String): String? {
        val target = normalizeUserInputToUrl(rawInput)
        if (target.isBlank()) return null
        val host = extractHost(target)
        val base = AuraAdBlocker.baseDomain(host)
        if (base.isNotEmpty()) {
            allowedSessionBaseDomains.add(base)
        }
        _uiState.update { state ->
            state.copy(
                activeLocalVideo = null,
                currentUrl = target,
                currentHost = host,
                isHomeVisible = false,
                isLoading = true,
                loadProgress = 12,
                detectedStreams = emptyList(),
                blockedRedirect = null,
                telemetry = state.telemetry.copy(
                    isPlaying = false,
                    blockedAdsCount = 0,
                    corsHost = null,
                    drmDetected = false,
                    lastFault = null,
                )
            )
        }
        return target
    }

    fun showHome(tab: HomeTab? = null) {
        _uiState.update { state ->
            val wasPlaying = state.telemetry.isPlaying
            state.copy(
                activeLocalVideo = null,
                isHomeVisible = true,
                activeHomeTab = tab ?: state.activeHomeTab,
                blockedRedirect = null,
                pauseCounter = if (wasPlaying) state.pauseCounter + 1 else state.pauseCounter,
                telemetry = if (wasPlaying) state.telemetry.copy(isPlaying = false) else state.telemetry,
            )
        }
    }

    // --- Offline Local Video Player (Zero Storage Permissions via SAF) ---

    fun openLocalVideoUri(uri: Uri): LocalVideoItem {
        val resolver = getApplication<Application>().contentResolver
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val displayName = resolveDisplayName(uri)
        val mimeType = runCatching { resolver.getType(uri) }
            .getOrNull()
            ?.takeIf { it.startsWith("video/", ignoreCase = true) }
            ?: AuraLocalMediaServer.guessMimeType(displayName)

        val uriStr = uri.toString()
        val existing = _uiState.value.localVideos.firstOrNull { it.uriString == uriStr }
        val id = existing?.id ?: UUID.randomUUID().toString().replace("-", "").take(12)
        val item = LocalVideoItem(
            id = id,
            title = displayName,
            uriString = uriStr,
            mimeType = mimeType,
            addedAt = System.currentTimeMillis(),
            lastPositionMs = existing?.lastPositionMs ?: 0L,
            durationMs = existing?.durationMs ?: 0L,
        )
        return launchLocalVideoNative(item, uri)
    }

    fun openRecentLocalVideo(item: LocalVideoItem): LocalVideoItem? {
        val uri = runCatching { Uri.parse(item.uriString) }.getOrNull() ?: return null
        val refreshed = item.copy(addedAt = System.currentTimeMillis())
        return launchLocalVideoNative(refreshed, uri)
    }

    fun closeLocalVideo() {
        showHome(HomeTab.OFFLINE)
    }

    fun updateLocalVideoProgress(id: String, positionMs: Long, durationMs: Long) {
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        var changed = false
        val updatedList = _uiState.value.localVideos.map { item ->
            if (item.id == id) {
                changed = true
                item.copy(lastPositionMs = safePos, durationMs = safeDur)
            } else {
                item
            }
        }
        if (!changed) return
        _uiState.update { state ->
            state.copy(
                localVideos = updatedList,
                activeLocalVideo = state.activeLocalVideo?.let { active ->
                    if (active.id == id) active.copy(lastPositionMs = safePos, durationMs = safeDur) else active
                },
            )
        }
        viewModelScope.launch { repository.saveLocalVideos(updatedList) }
    }

    fun onNativePlayerTelemetry(isPlaying: Boolean, abGainDb: Float, abScene: String) {
        _uiState.update { state ->
            val t = state.telemetry
            if (t.isPlaying == isPlaying &&
                kotlin.math.abs(t.abGainDb - abGainDb) < 0.05f &&
                t.abScene == abScene
            ) {
                state
            } else {
                state.copy(
                    telemetry = t.copy(
                        isPlaying = isPlaying,
                        abGainDb = abGainDb.coerceIn(-6f, 6f),
                        abScene = abScene,
                    )
                )
            }
        }
    }

    fun onNativeTelemetrySnapshot(isPlaying: Boolean, snapshot: TelemetrySnapshot) {
        val sampleCount = telemetryCsvLogger.size()
        _uiState.update { state ->
            state.copy(
                telemetry = state.telemetry.copy(
                    isPlaying = isPlaying,
                    abGainDb = snapshot.abGainDb.coerceIn(-6f, 6f),
                    abScene = snapshot.scene,
                    cpuLoadPct = snapshot.cpuLoadPct,
                    qualityTier = snapshot.qualityTier,
                    crestInDb = snapshot.crestInDb,
                    crestOutDb = snapshot.crestOutDb,
                    crestDropDb = snapshot.crestDropDb,
                    harmonicity = snapshot.harmonicity,
                    speakerChangeScore = snapshot.speakerChange,
                    truePeakDb = snapshot.truePeakDb,
                    xtcUs = snapshot.xtcUs,
                    stemVoice = snapshot.stemVoice,
                    stemSfx = snapshot.stemSfx,
                    stemMusic = snapshot.stemMusic,
                    stemAmb = snapshot.stemAmb,
                    neuralBackend = snapshot.neuralBackend,
                    neuralInferenceUs = snapshot.neuralInferenceUs,
                    csvSampleCount = sampleCount,
                )
            )
        }
    }

    fun exportTelemetryCsv(): String = telemetryCsvLogger.toCsv()

    fun removeLocalVideo(id: String) {
        localMediaServer.remove(id)
        val next = _uiState.value.localVideos.filterNot { it.id == id }
        _uiState.update { state ->
            state.copy(
                localVideos = next,
                activeLocalVideo = if (state.activeLocalVideo?.id == id) null else state.activeLocalVideo,
            )
        }
        viewModelScope.launch { repository.saveLocalVideos(next) }
    }

    private fun launchLocalVideoNative(item: LocalVideoItem, uri: Uri): LocalVideoItem {
        localMediaServer.register(
            LocalMediaEntry(
                id = item.id,
                uri = uri,
                title = item.title,
                mimeType = item.mimeType,
            )
        )
        val nextList = (listOf(item) + _uiState.value.localVideos.filterNot { it.id == item.id }).take(10)
        viewModelScope.launch { repository.saveLocalVideos(nextList) }

        val timestamp = formatTimestamp()
        val logLine = "$timestamp · Lecteur Media3 natif : ${item.title}"
        _uiState.update { state ->
            state.copy(
                localVideos = nextList,
                activeLocalVideo = item,
                currentTitle = item.title,
                currentHost = AuraLocalMediaServer.LOCAL_HOST,
                isHomeVisible = false,
                isLoading = false,
                loadProgress = 100,
                detectedStreams = emptyList(),
                blockedRedirect = null,
                pauseCounter = state.pauseCounter + 1,
                telemetry = state.telemetry.copy(
                    isPlaying = true,
                    blockedAdsCount = 0,
                    corsHost = null,
                    drmDetected = false,
                    lastFault = null,
                    sourceSummary = "Media3 Natif (${item.mimeType.substringAfter('/', "vidéo").uppercase()})",
                    events = (listOf(logLine) + state.telemetry.events).take(14),
                )
            )
        }
        return item
    }

    private fun resolveDisplayName(uri: Uri): String {
        val resolver = getApplication<Application>().contentResolver
        val queried = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
        val raw = queried?.trim()?.takeIf { it.isNotEmpty() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Vidéo locale"
        return raw.replace(Regex("\\.[a-zA-Z0-9]{2,4}$"), "").ifBlank { raw }
    }

    fun selectHomeTab(tab: HomeTab) {
        _uiState.update { it.copy(activeHomeTab = tab) }
    }

    fun onPageStateChanged(
        url: String,
        title: String?,
        loading: Boolean,
        canGoBack: Boolean,
        canGoForward: Boolean,
    ) {
        val host = extractHost(url)
        _uiState.update { state ->
            val hostChanged = host.isNotBlank() && host != state.currentHost
            state.copy(
                currentUrl = url,
                currentHost = host,
                currentTitle = title?.takeIf { it.isNotBlank() } ?: state.currentTitle,
                isLoading = loading,
                loadProgress = if (!loading) 100 else state.loadProgress,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
                blockedRedirect = if (hostChanged) null else state.blockedRedirect,
                telemetry = if (hostChanged) state.telemetry.copy(blockedAdsCount = 0) else state.telemetry,
            )
        }
    }

    fun onLoadProgress(progress: Int) {
        _uiState.update { it.copy(loadProgress = progress, isLoading = progress < 100) }
    }

    fun onPageTitle(title: String) {
        _uiState.update { it.copy(currentTitle = title) }
    }

    fun onBridgeReport(kind: String, detail: String) {
        val timestamp = formatTimestamp()
        var settingsToSave: AuraSettings? = null
        _uiState.update { state ->
            val current = state.telemetry
            var next = current
            var nextSettings = state.settings
            var logLine: String? = null

            when (kind) {
                "playing" -> {
                    next = next.copy(isPlaying = true)
                    logLine = "$timestamp · Lecture vidéo détectée"
                }
                "paused" -> {
                    next = next.copy(isPlaying = false)
                }
                "lat" -> {
                    val ms = detail.toIntOrNull()
                    if (ms != null) next = next.copy(latencyMs = ms)
                }
                "eq" -> {
                    next = next.copy(eqSummary = detail)
                }
                "src" -> {
                    next = next.copy(sourceSummary = detail)
                    logLine = "$timestamp · Source : $detail"
                }
                "cors" -> {
                    next = next.copy(corsHost = detail)
                    logLine = "$timestamp · CORS bloqué ($detail)"
                }
                "drm" -> {
                    next = next.copy(drmDetected = true)
                    logLine = "$timestamp · Flux protégé DRM (audio natif conservé)"
                }
                "fault" -> {
                    next = next.copy(lastFault = detail)
                    logLine = "$timestamp · Alerte : $detail"
                }
                "blocked" -> {
                    logLine = "$timestamp · Moteur contourné sur $detail"
                }
                "relayfail" -> {
                    logLine = "$timestamp · Relais CORS désactivé (retour flux direct)"
                }
                "asking" -> {
                    logLine = "$timestamp · Vérification du partage audio CORS…"
                }
                "adskip" -> {
                    next = next.copy(blockedAdsCount = next.blockedAdsCount + 1)
                    logLine = "$timestamp · Pub vidéo passée automatiquement"
                }
                "headtrack" -> {
                    val want = detail == "1" || detail.equals("true", ignoreCase = true)
                    nextSettings = state.settings.copy(liveHeadTrackingEnabled = want)
                    settingsToSave = nextSettings
                }
                "respiration" -> {
                    val mode = AuraSceneRespiration.fromWire(detail)
                    nextSettings = state.settings.copy(sceneRespiration = mode)
                    settingsToSave = nextSettings
                }
                "nightMode" -> {
                    val want = detail == "1" || detail.equals("true", ignoreCase = true)
                    nextSettings = state.settings.copy(nightMode = want)
                    settingsToSave = nextSettings
                }
                "cal" -> {
                    runCatching {
                        val obj = org.json.JSONObject(detail)
                        val mode = AuraCalMode.fromWire(obj.optString("mode", state.settings.calMode.wireValue))
                        val vBody = obj.optDouble("voiceBody", state.settings.calVoiceBody.toDouble()).toFloat().coerceIn(0.50f, 1.80f)
                        val sDet = obj.optDouble("sighDetail", state.settings.calSighDetail.toDouble()).toFloat().coerceIn(0.40f, 1.80f)
                        val pSep = obj.optDouble("planeSep", state.settings.calPlaneSep.toDouble()).toFloat().coerceIn(0.50f, 1.80f)
                        val aClr = obj.optDouble("ambClarity", state.settings.calAmbClarity.toDouble()).toFloat().coerceIn(0.50f, 1.80f)
                        val sImp = obj.optDouble("subImpact", state.settings.calSubImpact.toDouble()).toFloat().coerceIn(0.50f, 1.80f)
                        if (mode == AuraCalMode.NEXT || mode == AuraCalMode.CUSTOM) {
                            lastActiveCalMode = mode
                        }
                        val updatedSettings = state.settings.copy(
                            calMode = mode,
                            calVoiceBody = vBody,
                            calSighDetail = sDet,
                            calPlaneSep = pSep,
                            calAmbClarity = aClr,
                            calSubImpact = sImp,
                        )
                        nextSettings = updatedSettings
                        settingsToSave = updatedSettings
                    }
                }
                "ab" -> {
                    runCatching {
                        val obj = org.json.JSONObject(detail)
                        val gainDb = if (obj.has("gainDb")) {
                            obj.optDouble("gainDb", current.abGainDb.toDouble()).toFloat().coerceIn(-6f, 6f)
                        } else {
                            current.abGainDb
                        }
                        val scene = if (obj.has("scene")) {
                            obj.optString("scene", current.abScene)
                        } else {
                            current.abScene
                        }
                        val stemVoice = if (obj.has("stemVoice")) {
                            (obj.optDouble("stemVoice", 0.0).toFloat() / 100f).coerceIn(0f, 1f)
                        } else {
                            current.stemVoice
                        }
                        val stemSfx = if (obj.has("stemSfx")) {
                            (obj.optDouble("stemSfx", 0.0).toFloat() / 100f).coerceIn(0f, 1f)
                        } else {
                            current.stemSfx
                        }
                        val stemMusic = if (obj.has("stemMusic")) {
                            (obj.optDouble("stemMusic", 0.0).toFloat() / 100f).coerceIn(0f, 1f)
                        } else {
                            current.stemMusic
                        }
                        val stemAmb = if (obj.has("stemAmb")) {
                            (obj.optDouble("stemAmb", 0.0).toFloat() / 100f).coerceIn(0f, 1f)
                        } else {
                            current.stemAmb
                        }
                        val neuralBackend = if (obj.has("neuralBackend")) {
                            obj.optString("neuralBackend", current.neuralBackend)
                        } else {
                            current.neuralBackend
                        }
                        next = next.copy(
                            abGainDb = gainDb,
                            abScene = scene,
                            stemVoice = stemVoice,
                            stemSfx = stemSfx,
                            stemMusic = stemMusic,
                            stemAmb = stemAmb,
                            neuralBackend = neuralBackend,
                        )
                        if (obj.optBoolean("user", false)) {
                            val refMode = if (obj.optString("ref", state.settings.abRefMode.wireValue) == AuraCalMode.CURRENT.wireValue) {
                                AuraCalMode.CURRENT
                            } else {
                                AuraCalMode.V66
                            }
                            val matchEnabled = obj.optBoolean("match", state.settings.abMatchEnabled)
                            val matchLocked = obj.optBoolean("lock", state.settings.abMatchLocked)
                            val updatedSettings = state.settings.copy(
                                abRefMode = refMode,
                                abMatchEnabled = matchEnabled,
                                abMatchLocked = matchLocked,
                            )
                            nextSettings = updatedSettings
                            settingsToSave = updatedSettings
                        }
                    }
                }
                "pose" -> {
                    runCatching {
                        val obj = org.json.JSONObject(detail)
                        val poseX = obj.optDouble("x", 0.0).toFloat().coerceIn(-0.20f, 0.20f)
                        if (kotlin.math.abs(state.settings.headOffsetMeters - poseX) >= 0.005f) {
                            nextSettings = state.settings.copy(headOffsetMeters = poseX)
                        }
                    }
                }
                else -> {
                    if (detail.isNotBlank()) {
                        logLine = "$timestamp · $kind : $detail"
                    }
                }
            }

            val updatedEvents = if (logLine != null) {
                (listOf(logLine) + current.events).take(14)
            } else {
                current.events
            }
            state.copy(
                settings = nextSettings,
                telemetry = next.copy(events = updatedEvents)
            )
        }
        settingsToSave?.let { toSave ->
            viewModelScope.launch { repository.save(toSave) }
        }
    }

    fun onStreamFound(url: String, pageUrl: String) {
        val kind = when {
            url.contains(".m3u8", ignoreCase = true) -> "HLS"
            url.contains(".mp4", ignoreCase = true) -> "MP4"
            url.contains(".webm", ignoreCase = true) -> "WebM"
            else -> "Flux"
        }
        val host = extractHost(url)
        _uiState.update { state ->
            if (state.detectedStreams.any { it.url == url }) return@update state
            val stream = DetectedStream(url = url, pageUrl = pageUrl, kind = kind, host = host)
            state.copy(detectedStreams = (listOf(stream) + state.detectedStreams).take(10))
        }
    }

    private val pendingAdsBlocked = java.util.concurrent.atomic.AtomicInteger(0)
    private val lastAdUiFlushMs = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile
    private var adFlushJob: Job? = null

    private fun flushPendingAds() {
        val delta = pendingAdsBlocked.getAndSet(0)
        if (delta > 0) {
            _uiState.update { state ->
                state.copy(
                    telemetry = state.telemetry.copy(
                        blockedAdsCount = state.telemetry.blockedAdsCount + delta
                    )
                )
            }
        }
    }

    fun onAdBlocked() {
        pendingAdsBlocked.incrementAndGet()
        val now = android.os.SystemClock.elapsedRealtime()
        val prev = lastAdUiFlushMs.get()
        if (now - prev >= 400L && lastAdUiFlushMs.compareAndSet(prev, now)) {
            adFlushJob?.cancel()
            flushPendingAds()
        } else if (adFlushJob?.isActive != true) {
            adFlushJob = viewModelScope.launch {
                delay(420L)
                lastAdUiFlushMs.set(android.os.SystemClock.elapsedRealtime())
                flushPendingAds()
            }
        }
    }

    fun onRedirectBlocked(url: String, host: String) {
        val displayHost = host.trim().lowercase().removePrefix("www.").ifBlank {
            extractHost(url).removePrefix("www.")
        }
        val timestamp = formatTimestamp()
        val logLine = "$timestamp · Redirection bloquée ($displayHost)"
        _uiState.update { state ->
            state.copy(
                blockedRedirect = BlockedRedirect(
                    url = url,
                    host = displayHost,
                    id = System.currentTimeMillis(),
                ),
                telemetry = state.telemetry.copy(
                    events = (listOf(logLine) + state.telemetry.events).take(14)
                )
            )
        }
    }

    fun dismissBlockedRedirect() {
        _uiState.update { it.copy(blockedRedirect = null) }
    }

    fun allowBlockedRedirect(): String? {
        val pending = _uiState.value.blockedRedirect ?: return null
        val base = AuraAdBlocker.baseDomain(pending.host)
        if (base.isNotEmpty()) {
            allowedSessionBaseDomains.add(base)
        }
        _uiState.update { it.copy(blockedRedirect = null) }
        return pending.url
    }

    fun pausePageVideos() {
        _uiState.update { it.copy(pauseCounter = it.pauseCounter + 1) }
    }

    // --- Favorites ---

    fun toggleCurrentPageBookmark() {
        val state = _uiState.value
        val url = normalizeFavoriteUrl(state.currentUrl) ?: return
        val normalizedKey = url.trimEnd('/')
        val existing = state.favorites.firstOrNull {
            it.url.trimEnd('/').equals(normalizedKey, ignoreCase = true)
        }
        if (existing != null) {
            removeFavorite(existing.id)
        } else {
            val host = extractHost(url)
            val title = state.currentTitle.trim().ifBlank { host.removePrefix("www.") }
            addFavorite(title = title, rawUrl = url)
        }
    }

    fun addFavorite(title: String, rawUrl: String): Boolean {
        val normalizedUrl = normalizeFavoriteUrl(rawUrl) ?: return false
        val host = extractHost(normalizedUrl)
        val cleanTitle = title.trim().ifBlank { host.removePrefix("www.") }
        val normalizedKey = normalizedUrl.trimEnd('/')
        val current = _uiState.value.favorites
        val deduplicated = current.filterNot {
            it.url.trimEnd('/').equals(normalizedKey, ignoreCase = true)
        }
        val item = SiteFavorite(
            id = UUID.randomUUID().toString(),
            title = cleanTitle,
            url = normalizedUrl,
            host = host,
            addedAt = System.currentTimeMillis(),
        )
        val next = listOf(item) + deduplicated
        _uiState.update { it.copy(favorites = next) }
        viewModelScope.launch { repository.saveFavorites(next) }
        return true
    }

    fun updateFavorite(id: String, title: String, rawUrl: String): Boolean {
        val normalizedUrl = normalizeFavoriteUrl(rawUrl) ?: return false
        val host = extractHost(normalizedUrl)
        val cleanTitle = title.trim().ifBlank { host.removePrefix("www.") }
        val next = _uiState.value.favorites.map { fav ->
            if (fav.id == id) {
                fav.copy(title = cleanTitle, url = normalizedUrl, host = host)
            } else {
                fav
            }
        }
        _uiState.update { it.copy(favorites = next) }
        viewModelScope.launch { repository.saveFavorites(next) }
        return true
    }

    fun removeFavorite(id: String) {
        val next = _uiState.value.favorites.filterNot { it.id == id }
        _uiState.update { it.copy(favorites = next) }
        viewModelScope.launch { repository.saveFavorites(next) }
    }

    // --- Settings & Pro DSP ---

    private var settingsSaveJob: Job? = null

    private fun persistSettingsDebounced(updated: AuraSettings) {
        settingsSaveJob?.cancel()
        settingsSaveJob = viewModelScope.launch {
            delay(250L)
            repository.save(updated)
        }
    }

    fun updateSettings(transform: (AuraSettings) -> AuraSettings) {
        val updated = transform(_uiState.value.settings)
        _uiState.update { it.copy(settings = updated) }
        persistSettingsDebounced(updated)
    }

    fun toggleMaster(enabled: Boolean) = updateSettings { it.copy(enabled = enabled) }
    fun toggleAdBlock(enabled: Boolean) = updateSettings { it.copy(adBlockEnabled = enabled) }
    fun setSpaceMode(mode: AuraSpaceMode) = updateSettings { it.copy(space = mode) }
    fun setSoundLook(look: AuraSoundLook) = updateSettings { it.copy(look = look) }
    fun setVoice(value: Float) = updateSettings { it.copy(voice = value.coerceIn(0f, 1f)) }
    fun setImmersion(value: Float) = updateSettings { it.copy(immersion = value.coerceIn(0f, 1f)) }
    fun setBass(value: Float) = updateSettings { it.copy(bass = value.coerceIn(0f, 1f)) }
    fun setPunch(value: Float) = updateSettings { it.copy(punch = value.coerceIn(0f, 1f)) }
    fun setRoom(value: Float) = updateSettings { it.copy(room = value.coerceIn(0f, 1f)) }
    fun setDist(value: Float) = updateSettings { it.copy(dist = value.coerceIn(0.30f, 1.10f)) }
    fun setSpkHalfMeters(value: Float) = updateSettings {
        it.copy(spkHalfMeters = if (value <= 0f) 0f else value.coerceIn(0.10f, 0.22f))
    }
    fun setHrtfProfile(profile: Int) = updateSettings { it.copy(hrtfProfile = profile.coerceIn(-1, 2)) }
    fun saveCalibration(
        dist: Float,
        spkHalfMeters: Float,
        hrtfProfile: Int,
        room: Float? = null,
        headOffsetMeters: Float? = null,
        xtcCalOffsetUs: Float? = null,
        roomEqBandsDb: List<Float>? = null,
        roomEqEnabled: Boolean? = null,
    ) {
        val current = _uiState.value.settings
        val updated = current.copy(
            dist = dist.coerceIn(0.30f, 1.10f),
            spkHalfMeters = if (spkHalfMeters <= 0f) 0f else spkHalfMeters.coerceIn(0.10f, 0.22f),
            hrtfProfile = hrtfProfile.coerceIn(-1, 2),
            room = room?.coerceIn(0f, 1f) ?: current.room,
            headOffsetMeters = headOffsetMeters?.coerceIn(-0.20f, 0.20f) ?: current.headOffsetMeters,
            xtcCalOffsetUs = xtcCalOffsetUs?.coerceIn(-60f, 60f) ?: current.xtcCalOffsetUs,
            roomEqBandsDb = roomEqBandsDb?.let { AuraSettings.sanitizeRoomEqBands(it) } ?: current.roomEqBandsDb,
            roomEqEnabled = roomEqEnabled ?: current.roomEqEnabled,
        )
        _uiState.update { it.copy(settings = updated) }
        settingsSaveJob?.cancel()
        viewModelScope.launch { repository.save(updated) }
    }
    fun toggleRoomEq(enabled: Boolean) = updateSettings { it.copy(roomEqEnabled = enabled) }
    fun toggleLiveHeadTracking(enabled: Boolean) {
        updateSettings { it.copy(liveHeadTrackingEnabled = enabled) }
        if (!enabled) {
            _uiState.update { it.copy(liveHeadPose = LiveHeadPose()) }
        }
    }
    fun setSceneRespiration(mode: AuraSceneRespiration) = updateSettings { it.copy(sceneRespiration = mode) }
    fun setImpactAttackMs(ms: Float) = updateSettings { it.copy(impactAttackMs = ms.coerceIn(3.0f, 10.0f)) }
    fun setImpactBodyMs(ms: Float) = updateSettings { it.copy(impactBodyMs = ms.coerceIn(40.0f, 120.0f)) }
    fun setDeviceProfile(profile: AuraDeviceProfile) = updateSettings { it.copy(deviceProfile = profile) }
    fun toggleCinema(cinema: Boolean) = updateSettings { it.copy(cinema = cinema) }
    fun toggleLoudness(loud: Boolean) = updateSettings { it.copy(loud = loud) }
    fun toggleNightMode(nightMode: Boolean) = updateSettings { it.copy(nightMode = nightMode) }
    fun toggleReliefStrong(enabled: Boolean) = updateSettings { it.copy(reliefStrong = enabled) }
    fun toggleDolbyEnv(enabled: Boolean) = updateSettings { it.copy(dolbyEnv = enabled) }
    fun toggleDolbyFit(enabled: Boolean) = updateSettings { it.copy(dolbyFit = enabled) }
    fun toggleDolbySteer(enabled: Boolean) = updateSettings { it.copy(dolbySteer = enabled) }
    fun toggleHeightSound(enabled: Boolean) = updateSettings { it.copy(heightSound = enabled) }
    fun togglePathOn(enabled: Boolean) = updateSettings { it.copy(pathOn = enabled) }
    fun setTuneGain(value: Float) = updateSettings { it.copy(tuneGain = value.coerceIn(0.60f, 1.60f)) }
    fun setTuneBurst(value: Float) = updateSettings { it.copy(tuneBurst = value.coerceIn(0.50f, 1.90f)) }
    fun setTuneEnvDb(value: Float) = updateSettings { it.copy(tuneEnvDb = value.coerceIn(0f, 6.0f)) }
    fun setCalMode(mode: AuraCalMode) {
        if (mode == AuraCalMode.NEXT || mode == AuraCalMode.CUSTOM) {
            lastActiveCalMode = mode
        }
        updateSettings { it.copy(calMode = mode) }
    }
    fun quickToggleAB() {
        updateSettings { current ->
            val targetMode = if (current.calMode == AuraCalMode.NEXT || current.calMode == AuraCalMode.CUSTOM) {
                lastActiveCalMode = current.calMode
                if (current.abRefMode == AuraCalMode.CURRENT) AuraCalMode.CURRENT else AuraCalMode.V66
            } else {
                if (lastActiveCalMode == AuraCalMode.CUSTOM) AuraCalMode.CUSTOM else AuraCalMode.NEXT
            }
            current.copy(calMode = targetMode)
        }
    }
    fun setAbRefMode(refMode: AuraCalMode) {
        val safeRef = if (refMode == AuraCalMode.CURRENT) AuraCalMode.CURRENT else AuraCalMode.V66
        updateSettings { current ->
            val listeningRef = current.calMode == AuraCalMode.V66 || current.calMode == AuraCalMode.CURRENT
            current.copy(
                abRefMode = safeRef,
                calMode = if (listeningRef) safeRef else current.calMode,
            )
        }
    }
    fun toggleAbMatch(enabled: Boolean) = updateSettings {
        it.copy(abMatchEnabled = enabled, abMatchLocked = if (!enabled) false else it.abMatchLocked)
    }
    fun toggleAbLock(locked: Boolean) = updateSettings {
        it.copy(abMatchEnabled = true, abMatchLocked = locked)
    }
    fun toggleStrictAbReference(enabled: Boolean) = updateSettings {
        it.copy(strictAbReference = enabled)
    }
    fun toggleTabS8UltraCal(enabled: Boolean) = updateSettings {
        it.copy(tabS8UltraCalEnabled = enabled)
    }
    fun setCalVoiceBody(value: Float) {
        updateSettings { current ->
            current.copy(calVoiceBody = value.coerceIn(0.50f, 1.80f))
        }
    }
    fun setCalSighDetail(value: Float) {
        lastActiveCalMode = AuraCalMode.CUSTOM
        updateSettings {
            it.copy(calMode = AuraCalMode.CUSTOM, calSighDetail = value.coerceIn(0.40f, 1.80f))
        }
    }
    fun setCalPlaneSep(value: Float) {
        lastActiveCalMode = AuraCalMode.CUSTOM
        updateSettings {
            it.copy(calMode = AuraCalMode.CUSTOM, calPlaneSep = value.coerceIn(0.50f, 1.80f))
        }
    }
    fun setCalAmbClarity(value: Float) {
        lastActiveCalMode = AuraCalMode.CUSTOM
        updateSettings {
            it.copy(calMode = AuraCalMode.CUSTOM, calAmbClarity = value.coerceIn(0.50f, 1.80f))
        }
    }
    fun setCalSubImpact(value: Float) {
        lastActiveCalMode = AuraCalMode.CUSTOM
        updateSettings {
            it.copy(calMode = AuraCalMode.CUSTOM, calSubImpact = value.coerceIn(0.50f, 1.80f))
        }
    }
    fun resetCalCustom() = updateSettings {
        it.copy(
            calVoiceBody = 1.00f,
            calSighDetail = 1.00f,
            calPlaneSep = 1.00f,
            calAmbClarity = 1.00f,
            calSubImpact = 1.00f,
        )
    }
    fun setNeuralBassDepth(value: Float) = updateSettings {
        it.copy(neuralBassDepth = value.coerceIn(0.0f, 1.50f))
    }
    fun setNeuralVoiceRemix(value: Float) = updateSettings {
        it.copy(neuralVoiceRemix = value.coerceIn(0.0f, 1.50f))
    }
    fun resetNeuralRemix() = updateSettings {
        it.copy(neuralBassDepth = 1.00f, neuralVoiceRemix = 1.00f)
    }
    fun setEnhance(level: Int) = updateSettings { it.copy(enhance = level.coerceIn(0, 2)) }
    fun setBright(level: Int) = updateSettings { it.copy(bright = level.coerceIn(0, 2)) }
    fun setSubtitleScale(scale: Int) = updateSettings { it.copy(subtitleScale = scale.coerceIn(0, 2)) }
    fun toggleDesktopMode(desktop: Boolean) = updateSettings { it.copy(desktopMode = desktop) }

    fun toggleCurrentHostBypass() {
        val host = _uiState.value.currentHost
        if (host.isBlank()) return
        updateSettings { current ->
            val nextBlocked = if (current.blockedHosts.contains(host)) {
                current.blockedHosts - host
            } else {
                current.blockedHosts + host
            }
            current.copy(blockedHosts = nextBlocked)
        }
    }

    fun resetDefaults() {
        settingsSaveJob?.cancel()
        val defaults = AuraSettings()
        _uiState.update { it.copy(settings = defaults) }
        viewModelScope.launch {
            repository.resetDefaults()
        }
    }

    private fun extractHost(url: String): String {
        return runCatching { Uri.parse(url).host?.lowercase().orEmpty() }.getOrDefault("")
    }
}
