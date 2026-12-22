package com.example.browser

import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.webkit.JavascriptInterface
import com.example.data.AuraCalMode
import com.example.data.AuraSettings
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

data class DeviceAudioSnapshot(
    val isExternalOutput: Boolean,
    val isLandscape: Boolean,
    val volumeDb: Float,
)

class DeviceAudioProbe(private val context: Context) {

    private data class ActiveAudioRoute(
        val isExternal: Boolean,
        val deviceType: Int,
    )

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    @Volatile
    private var lastRoute: ActiveAudioRoute = detectActiveAudioRoute(audioManager)

    @Volatile
    private var cachedSnapshot: DeviceAudioSnapshot = readSnapshotForRoute(lastRoute)

    private var deviceCallback: AudioDeviceCallback? = null
    private var volumeObserver: ContentObserver? = null

    fun currentSnapshot(): DeviceAudioSnapshot = cachedSnapshot

    fun refresh(): DeviceAudioSnapshot {
        val route = detectActiveAudioRoute(audioManager)
        lastRoute = route
        val next = readSnapshotForRoute(route)
        cachedSnapshot = next
        return next
    }

    private fun refreshVolumeOnly(): DeviceAudioSnapshot {
        val next = readSnapshotForRoute(lastRoute)
        cachedSnapshot = next
        return next
    }

    fun startObserving(onChanged: (DeviceAudioSnapshot) -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        if (deviceCallback == null && audioManager != null) {
            val cb = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    val prev = cachedSnapshot
                    val next = refresh()
                    if (next != prev) onChanged(next)
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    val prev = cachedSnapshot
                    val next = refresh()
                    if (next != prev) onChanged(next)
                }
            }
            deviceCallback = cb
            audioManager.registerAudioDeviceCallback(cb, handler)
        }
        if (volumeObserver == null) {
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) {
                    onChange(selfChange, null)
                }

                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    if (uri != null && uri != Settings.System.CONTENT_URI) {
                        val key = uri.lastPathSegment?.lowercase().orEmpty()
                        if (!key.contains("volume_music")) return
                    }
                    val prev = cachedSnapshot
                    val next = refreshVolumeOnly()
                    if (next != prev) onChanged(next)
                }
            }
            volumeObserver = observer
            runCatching {
                context.contentResolver.registerContentObserver(
                    Settings.System.CONTENT_URI,
                    true,
                    observer
                )
            }
        }
        onChanged(refresh())
    }

    fun stopObserving() {
        deviceCallback?.let { cb ->
            runCatching { audioManager?.unregisterAudioDeviceCallback(cb) }
        }
        deviceCallback = null
        volumeObserver?.let { obs ->
            runCatching { context.contentResolver.unregisterContentObserver(obs) }
        }
        volumeObserver = null
    }

    private fun readSnapshotForRoute(route: ActiveAudioRoute): DeviceAudioSnapshot {
        val isLandscape =
            context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val volumeDb = estimateVolumeDb(audioManager, route.deviceType)
        return DeviceAudioSnapshot(
            isExternalOutput = route.isExternal,
            isLandscape = isLandscape,
            volumeDb = volumeDb,
        )
    }

    private fun detectActiveAudioRoute(audioManager: AudioManager?): ActiveAudioRoute {
        if (audioManager == null) {
            return ActiveAudioRoute(false, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val routed = runCatching {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
                audioManager.getAudioDevicesForAttributes(attrs)
            }.getOrNull()
            if (!routed.isNullOrEmpty()) {
                val externalDevice = routed.firstOrNull { isExternalMediaEndpoint(it.type, includeGenericUsbAndHdmi = true) }
                if (externalDevice != null) {
                    return ActiveAudioRoute(true, externalDevice.type)
                }
                val primaryBuiltIn = routed.first().type
                return ActiveAudioRoute(false, primaryBuiltIn)
            }
        }

        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val hasBuiltInSpeaker = outputs.any { isBuiltInSpeaker(it.type) }
        val activeExternal = outputs.firstOrNull { device ->
            when (device.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_HDMI_ARC,
                AudioDeviceInfo.TYPE_LINE_ANALOG -> true
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> {
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothA2dpOn || !hasBuiltInSpeaker
                }
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothScoOn
                }
                else -> (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    device.type == AudioDeviceInfo.TYPE_USB_HEADSET) ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (
                        device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                            device.type == AudioDeviceInfo.TYPE_HDMI_EARC
                        ))
            }
        }
        return if (activeExternal != null) {
            ActiveAudioRoute(true, activeExternal.type)
        } else {
            ActiveAudioRoute(false, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        }
    }

    private fun isBuiltInSpeaker(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return true
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE
    }

    private fun isExternalMediaEndpoint(type: Int, includeGenericUsbAndHdmi: Boolean): Boolean {
        if (isBuiltInSpeaker(type) || type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) return false
        return when (type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_HDMI_ARC,
            AudioDeviceInfo.TYPE_LINE_ANALOG -> true
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_HDMI,
            AudioDeviceInfo.TYPE_LINE_DIGITAL,
            AudioDeviceInfo.TYPE_AUX_LINE -> includeGenericUsbAndHdmi
            else -> (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                type == AudioDeviceInfo.TYPE_USB_HEADSET) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (
                    type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                        type == AudioDeviceInfo.TYPE_HDMI_EARC
                    ))
        }
    }

    private fun estimateVolumeDb(audioManager: AudioManager?, deviceType: Int): Float {
        if (audioManager == null) return -6f
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
        if (currentVol <= 0) return -36f

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val nativeDb = runCatching {
                audioManager.getStreamVolumeDb(AudioManager.STREAM_MUSIC, currentVol, deviceType)
            }.getOrNull() ?: runCatching {
                audioManager.getStreamVolumeDb(
                    AudioManager.STREAM_MUSIC,
                    currentVol,
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                )
            }.getOrNull()
            if (nativeDb != null && nativeDb.isFinite()) {
                return nativeDb.coerceIn(-36f, 0f)
            }
        }

        val ratio = currentVol.toFloat() / maxVol.toFloat()
        val fallbackDb = -36f * (1f - ratio).pow(1.35f)
        return fallbackDb.coerceIn(-36f, 0f)
    }
}

class AuraBridge(
    private val settingsProvider: () -> AuraSettings,
    private val pauseCounterProvider: () -> Int,
    private val deviceProbe: DeviceAudioProbe,
    private val onReportEvent: (kind: String, detail: String) -> Unit,
    private val onStreamFound: (url: String, pageUrl: String) -> Unit,
    private val livePoseProvider: () -> com.example.data.LiveHeadPose = { com.example.data.LiveHeadPose() },
) {
    private val unlockedMediaHosts = ConcurrentHashMap.newKeySet<String>()
    private val lockedMediaHosts = ConcurrentHashMap.newKeySet<String>()

    private data class CachedPayload(
        val settings: AuraSettings,
        val device: DeviceAudioSnapshot,
        val livePose: com.example.data.LiveHeadPose,
        val pause: Int,
        val blocked: Boolean,
        val json: String,
    )

    @Volatile
    private var cachedPayload: CachedPayload? = null

    fun isAdBlockEnabled(): Boolean = settingsProvider().adBlockEnabled

    fun isMediaHostUnlocked(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val normalized = host.trim().lowercase()
        return isPublicHostName(normalized) &&
            unlockedMediaHosts.contains(normalized) &&
            !lockedMediaHosts.contains(normalized)
    }

    /**
     * Lock-free, zero-Binder-IPC read for the WebView main thread.
     * Reuses the pre-serialized JSON string unless settings, device audio state,
     * pause counter, or site bypass state changed.
     */
    @JavascriptInterface
    fun settings(host: String?): String {
        val normalizedHost = host?.trim()?.lowercase().orEmpty()
        val s = settingsProvider()
        val device = deviceProbe.currentSnapshot()
        val livePose = livePoseProvider()
        val pause = pauseCounterProvider()
        val blocked = normalizedHost.isNotEmpty() && s.blockedHosts.contains(normalizedHost)

        val prev = cachedPayload
        if (prev != null &&
            prev.settings === s &&
            prev.device == device &&
            prev.livePose == livePose &&
            prev.pause == pause &&
            prev.blocked == blocked
        ) {
            return prev.json
        }

        val tuneJson = JSONObject().apply {
            put("gain", s.tuneGain.toDouble())
            put("burst", s.tuneBurst.toDouble())
            put("env", s.tuneEnvDb.toDouble())
        }
        val calJson = JSONObject().apply {
            put("mode", s.calMode.wireValue)
            put("voiceBody", s.calVoiceBody.toDouble())
            put("sighDetail", s.calSighDetail.toDouble())
            put("planeSep", s.calPlaneSep.toDouble())
            put("ambClarity", s.calAmbClarity.toDouble())
            put("subImpact", s.calSubImpact.toDouble())
        }
        val abJson = JSONObject().apply {
            put("ref", if (s.abRefMode == AuraCalMode.CURRENT) "current" else "v66")
            put("match", s.abMatchEnabled)
            put("lock", s.abMatchLocked)
            put("strictRef", s.strictAbReference)
        }
        val json = JSONObject().apply {
            put("on", s.enabled)
            put("adBlock", s.adBlockEnabled)
            put("voice", s.voice.toDouble())
            put("bass", s.bass.toDouble())
            put("immersion", s.immersion.toDouble())
            put("punch", s.punch.toDouble())
            put("room", s.room.toDouble())
            put("cinema", s.cinema)
            put("space", s.space.wireValue)
            put("look", s.look.wireValue)
            put("dist", s.dist.toDouble())
            put("spkHalf", s.spkHalfMeters.toDouble())
            put("headOffset", s.headOffsetMeters.toDouble())
            put("xtcCalUs", s.xtcCalOffsetUs.toDouble())
            put("hrtfProfile", s.hrtfProfile)
            put("impactAttackMs", s.impactAttackMs.toDouble())
            put("impactBodyMs", s.impactBodyMs.toDouble())
            put("deviceProfile", s.deviceProfile.wireValue)
            put("loud", s.loud)
            put("nightMode", s.nightMode)
            put("reliefStrong", s.reliefStrong)
            put("dolbyEnv", s.dolbyEnv)
            put("dolbyFit", s.dolbyFit)
            put("dolbySteer", s.dolbySteer)
            put("heightSound", s.heightSound)
            put("pathOn", s.pathOn)
            put("tune", tuneJson)
            put("cal", calJson)
            put("ab", abJson)
            put("s8uCal", s.tabS8UltraCalEnabled)
            put("roomEqOn", s.roomEqEnabled)
            put("roomEq", org.json.JSONArray().apply {
                com.example.data.AuraSettings.sanitizeRoomEqBands(s.roomEqBandsDb).forEach { put(it.toDouble()) }
            })
            put("liveHeadTrack", s.liveHeadTrackingEnabled)
            put("respiration", s.sceneRespiration.index)
            put("neuralBassDepth", s.neuralBassDepth.toDouble())
            put("neuralVoiceRemix", s.neuralVoiceRemix.toDouble())
            if (s.liveHeadTrackingEnabled && livePose.active && !device.isExternalOutput) {
                put("pose", JSONObject().apply {
                    put("x", livePose.xMeters.toDouble())
                    put("d", livePose.distMeters.toDouble())
                    put("live", livePose.faceDetected)
                })
            }
            put("vol", device.volumeDb.toDouble())
            put("enhance", s.enhance)
            put("bright", s.bright)
            put("test", 0)
            put("testMode", "")
            put("rearCue", -1)
            put("upCue", -1)
            put("landscape", device.isLandscape)
            put("external", device.isExternalOutput)
            put("blocked", blocked)
            put("pause", pause)
        }.toString()

        cachedPayload = CachedPayload(s, device, livePose, pause, blocked, json)
        return json
    }

    @JavascriptInterface
    fun report(kind: String?, detail: String?) {
        val safeKind = kind?.trim().orEmpty()
        if (safeKind.isEmpty()) return
        onReportEvent(safeKind, detail?.trim().orEmpty())
    }

    @JavascriptInterface
    fun unlockMedia(mediaHost: String?): Boolean {
        val normalized = mediaHost?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty() ||
            !isPublicHostName(normalized) ||
            lockedMediaHosts.contains(normalized)
        ) {
            return false
        }
        unlockedMediaHosts.add(normalized)
        return true
    }

    @JavascriptInterface
    fun lockMedia(mediaHost: String?) {
        val normalized = mediaHost?.trim()?.lowercase().orEmpty()
        if (normalized.isEmpty()) return
        unlockedMediaHosts.remove(normalized)
        lockedMediaHosts.add(normalized)
    }

    @JavascriptInterface
    fun found(url: String?, pageUrl: String?) {
        val safeUrl = url?.trim().orEmpty()
        if (safeUrl.startsWith("http://", ignoreCase = true) ||
            safeUrl.startsWith("https://", ignoreCase = true)
        ) {
            onStreamFound(safeUrl, pageUrl?.trim().orEmpty())
        }
    }

    companion object {
        private val HOST_REGEX = Regex("^[a-z0-9.-]{1,253}$")

        internal fun isPublicHostName(host: String): Boolean {
            if (host.isEmpty() || !HOST_REGEX.matches(host)) return false
            if (host == "localhost" ||
                host.endsWith(".localhost") ||
                host.endsWith(".local") ||
                host.endsWith(".internal") ||
                host == "0.0.0.0" ||
                host == "::1" ||
                host.startsWith("127.") ||
                host.startsWith("10.") ||
                host.startsWith("192.168.") ||
                host.startsWith("169.254.")
            ) {
                return false
            }
            if (host.startsWith("172.")) {
                val secondOctet = host.split('.').getOrNull(1)?.toIntOrNull()
                if (secondOctet != null && secondOctet in 16..31) return false
            }
            return host.contains('.')
        }
    }
}
