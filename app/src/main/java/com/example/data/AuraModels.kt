package com.example.data

enum class AuraSpaceMode(val wireValue: String) {
    DOLBY("dolby"),
    AURA("aura"),
    STEREO("stereo");

    companion object {
        fun fromWire(value: String?): AuraSpaceMode =
            entries.firstOrNull { it.wireValue == value } ?: DOLBY
    }
}

enum class AuraSoundLook(val wireValue: String) {
    AUTO("auto"),
    NONE("none"),
    FANTASY("fantasy"),
    ACTION("action"),
    EMOTION("emotion"),
    VOICE("voice"),
    CONCERT("concert");

    companion object {
        fun fromWire(value: String?): AuraSoundLook =
            entries.firstOrNull { it.wireValue == value } ?: AUTO
    }
}

enum class HomeTab {
    PORTALS,
    FAVORITES,
    OFFLINE,
}

enum class PortalTone {
    AMBER,
    BLUE,
    EMERALD,
    ROSE,
}

data class QuickPortal(
    val name: String,
    val subtitle: String,
    val url: String,
    val tone: PortalTone,
)

data class SiteFavorite(
    val id: String,
    val title: String,
    val url: String,
    val host: String,
    val addedAt: Long,
)

data class LocalVideoItem(
    val id: String,
    val title: String,
    val uriString: String,
    val mimeType: String,
    val addedAt: Long,
    val lastPositionMs: Long = 0L,
    val durationMs: Long = 0L,
)

enum class AuraCalMode(val wireValue: String, val index: Int) {
    V66("v66", 0),
    CURRENT("current", 1),
    NEXT("next", 3),
    CUSTOM("custom", 2);

    companion object {
        fun fromWire(value: String?): AuraCalMode =
            entries.firstOrNull { it.wireValue == value } ?: NEXT
    }
}

enum class AuraDeviceProfile(val wireValue: String) {
    AUTO("auto"),
    TAB_S8_ULTRA("tab_s8_ultra"),
    GENERIC_TABLET("generic_tablet"),
    HEADPHONES("headphones");

    companion object {
        fun fromWire(value: String?): AuraDeviceProfile =
            entries.firstOrNull { it.wireValue == value } ?: AUTO
    }
}

enum class AuraSceneRespiration(val wireValue: String, val index: Int) {
    OFF("off", 0),
    NATURAL("natural", 1),
    SPECTACULAR("spectacular", 2);

    companion object {
        fun fromWire(value: String?): AuraSceneRespiration =
            entries.firstOrNull { it.wireValue == value } ?: NATURAL

        fun fromIndex(idx: Int): AuraSceneRespiration =
            entries.firstOrNull { it.index == idx } ?: NATURAL
    }
}

data class LiveHeadPose(
    val active: Boolean = false,
    val faceDetected: Boolean = false,
    val xMeters: Float = 0f,
    val distMeters: Float = 0.55f,
    val updatedAtMs: Long = 0L,
)

data class AuraSettings(
    val enabled: Boolean = true,
    val adBlockEnabled: Boolean = true,
    val voice: Float = 0.60f,
    val bass: Float = 0.55f,
    val immersion: Float = 0.50f,
    val punch: Float = 0.50f,
    val room: Float = 0.50f,
    val cinema: Boolean = false,
    val space: AuraSpaceMode = AuraSpaceMode.DOLBY,
    val look: AuraSoundLook = AuraSoundLook.AUTO,
    val dist: Float = 0.55f,
    val spkHalfMeters: Float = 0f, // 0f = auto from active DeviceProfile (0.159m S8U landscape, 0.155m generic)
    val headOffsetMeters: Float = 0f, // lateral head offset (-0.20..+0.20m) from front camera measurement
    val xtcCalOffsetUs: Float = 0f, // acoustic XTC micro-delay trim (-60..+60 us) from mic room calibration
    val hrtfProfile: Int = -1, // -1 = Auto suggestion, 0 = Proximite, 1 = Cinema, 2 = Large
    val impactAttackMs: Float = 6.0f, // 3..10 ms transient attack shaping
    val impactBodyMs: Float = 75.0f, // 40..120 ms low-end impact tail body
    val deviceProfile: AuraDeviceProfile = AuraDeviceProfile.AUTO,
    val loud: Boolean = true,
    val nightMode: Boolean = false,
    val reliefStrong: Boolean = false,
    val dolbyEnv: Boolean = true,
    val dolbyFit: Boolean = true,
    val dolbySteer: Boolean = false,
    val heightSound: Boolean = true,
    val pathOn: Boolean = true,
    val tuneGain: Float = 1.00f,
    val tuneBurst: Float = 1.00f,
    val tuneEnvDb: Float = 2.80f,
    val calMode: AuraCalMode = AuraCalMode.NEXT,
    val calVoiceBody: Float = 1.00f,
    val calSighDetail: Float = 1.00f,
    val calPlaneSep: Float = 1.00f,
    val calAmbClarity: Float = 1.00f,
    val calSubImpact: Float = 1.00f,
    val neuralBassDepth: Float = 1.00f,
    val neuralVoiceRemix: Float = 1.00f,
    val abRefMode: AuraCalMode = AuraCalMode.V66,
    val abMatchEnabled: Boolean = true,
    val abMatchLocked: Boolean = false,
    val strictAbReference: Boolean = false,
    val tabS8UltraCalEnabled: Boolean = true,
    val roomEqBandsDb: List<Float> = DEFAULT_ROOM_EQ_BANDS, // 140, 320, 750, 1800, 4200 Hz (-3.5..+3.5 dB, +1.5 dB cap >= 2.5 kHz)
    val roomEqEnabled: Boolean = false,
    val liveHeadTrackingEnabled: Boolean = false,
    val sceneRespiration: AuraSceneRespiration = AuraSceneRespiration.NATURAL,
    val enhance: Int = 0,
    val bright: Int = 0,
    val subtitleScale: Int = 1, // 0 = Petit, 1 = Normal, 2 = Grand
    val desktopMode: Boolean = false,
    val blockedHosts: Set<String> = emptySet(),
) {
    companion object {
        val ROOM_EQ_FREQS_HZ: IntArray = intArrayOf(140, 320, 750, 1800, 4200)
        val DEFAULT_ROOM_EQ_BANDS: List<Float> = listOf(0f, 0f, 0f, 0f, 0f)

        fun sanitizeRoomEqBands(raw: List<Float>?): List<Float> {
            if (raw == null || raw.size != 5) return DEFAULT_ROOM_EQ_BANDS
            return List(5) { idx ->
                val v = raw[idx].takeIf { it.isFinite() } ?: 0f
                val maxBoost = if (idx == 4) 1.5f else 3.5f
                v.coerceIn(-3.5f, maxBoost)
            }
        }
    }
}

data class DetectedStream(
    val url: String,
    val pageUrl: String,
    val kind: String,
    val host: String,
)

data class AuraTelemetry(
    val isPlaying: Boolean = false,
    val latencyMs: Int? = null,
    val blockedAdsCount: Int = 0,
    val eqSummary: String = "",
    val sourceSummary: String = "",
    val corsHost: String? = null,
    val drmDetected: Boolean = false,
    val lastFault: String? = null,
    val isExternalOutput: Boolean = false,
    val isLandscape: Boolean = false,
    val volumeDb: Float = -6f,
    val abGainDb: Float = 0f,
    val abScene: String = "",
    val cpuLoadPct: Float = 0f,
    val qualityTier: Int = 0,
    val crestInDb: Float = 0f,
    val crestOutDb: Float = 0f,
    val crestDropDb: Float = 0f,
    val harmonicity: Float = 0f,
    val speakerChangeScore: Float = 0f,
    val truePeakDb: Float = -96f,
    val xtcUs: Float = 137f,
    val stemVoice: Float = 0f,
    val stemSfx: Float = 0f,
    val stemMusic: Float = 0f,
    val stemAmb: Float = 0f,
    val neuralBackend: String = "",
    val neuralInferenceUs: Long = 0L,
    val csvSampleCount: Int = 0,
    val events: List<String> = emptyList(),
)

data class BlockedRedirect(
    val url: String,
    val host: String,
    val id: Long = System.currentTimeMillis(),
)

data class AuraUiState(
    val settings: AuraSettings = AuraSettings(),
    val telemetry: AuraTelemetry = AuraTelemetry(),
    val favorites: List<SiteFavorite> = emptyList(),
    val localVideos: List<LocalVideoItem> = emptyList(),
    val activeLocalVideo: LocalVideoItem? = null,
    val activeHomeTab: HomeTab = HomeTab.PORTALS,
    val currentUrl: String = "",
    val currentTitle: String = "",
    val currentHost: String = "",
    val isHomeVisible: Boolean = true,
    val isLoading: Boolean = false,
    val loadProgress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val detectedStreams: List<DetectedStream> = emptyList(),
    val blockedRedirect: BlockedRedirect? = null,
    val pauseCounter: Int = 0,
    val liveHeadPose: LiveHeadPose = LiveHeadPose(),
    val isCalibrationRunning: Boolean = false,
) {
    val isOfflineLocalPlayer: Boolean
        get() = activeLocalVideo != null || currentHost.equals("aura.local", ignoreCase = true)

    val isCurrentHostBlocked: Boolean
        get() = currentHost.isNotBlank() && settings.blockedHosts.contains(currentHost)

    val isCurrentPageBookmarked: Boolean
        get() {
            if (isOfflineLocalPlayer) return false
            val normalizedCurrent = currentUrl.trimEnd('/')
            if (normalizedCurrent.isBlank()) return false
            return favorites.any { it.url.trimEnd('/').equals(normalizedCurrent, ignoreCase = true) }
        }
}

object DefaultPortals {
    val items: List<QuickPortal> = listOf(
        QuickPortal("YouTube", "Vidéos 4K & 60 ips", "https://m.youtube.com", PortalTone.ROSE),
        QuickPortal("ARTE.tv", "Cinéma & documentaires", "https://www.arte.tv/fr/", PortalTone.AMBER),
        QuickPortal("France.tv", "Films, séries & direct", "https://www.france.tv", PortalTone.BLUE),
        QuickPortal("Dailymotion", "Vidéos & replays", "https://www.dailymotion.com/fr", PortalTone.EMERALD),
        QuickPortal("Vimeo", "Courts-métrages HD", "https://vimeo.com", PortalTone.BLUE),
        QuickPortal("Twitch", "Streams en direct", "https://m.twitch.tv", PortalTone.AMBER),
        QuickPortal("Plex TV", "Films gratuits", "https://watch.plex.tv", PortalTone.AMBER),
        QuickPortal("Google", "Recherche web", "https://www.google.fr", PortalTone.EMERALD),
    )
}
