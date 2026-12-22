package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.auraDataStore: DataStore<Preferences> by preferencesDataStore(name = "aura_cine_prefs")

class AuraPreferencesRepository(private val context: Context) {

    private object Keys {
        val ENABLED = booleanPreferencesKey("enabled")
        val AD_BLOCK_ENABLED = booleanPreferencesKey("ad_block_enabled")
        val VOICE = floatPreferencesKey("voice")
        val BASS = floatPreferencesKey("bass")
        val IMMERSION = floatPreferencesKey("immersion")
        val PUNCH = floatPreferencesKey("punch")
        val ROOM = floatPreferencesKey("room")
        val CINEMA = booleanPreferencesKey("cinema")
        val SPACE = stringPreferencesKey("space")
        val LOOK = stringPreferencesKey("sound_look")
        val DIST = floatPreferencesKey("dist")
        val SPK_HALF = floatPreferencesKey("spk_half_meters")
        val HEAD_OFFSET = floatPreferencesKey("head_offset_meters")
        val XTC_CAL_OFFSET_US = floatPreferencesKey("xtc_cal_offset_us")
        val HRTF_PROFILE = intPreferencesKey("hrtf_profile")
        val IMPACT_ATTACK_MS = floatPreferencesKey("impact_attack_ms")
        val IMPACT_BODY_MS = floatPreferencesKey("impact_body_ms")
        val DEVICE_PROFILE = stringPreferencesKey("device_profile")
        val LOUD = booleanPreferencesKey("loud")
        val NIGHT_MODE = booleanPreferencesKey("night_mode")
        val RELIEF_STRONG = booleanPreferencesKey("relief_strong")
        val DOLBY_ENV = booleanPreferencesKey("dolby_env")
        val DOLBY_FIT = booleanPreferencesKey("dolby_fit")
        val DOLBY_STEER = booleanPreferencesKey("dolby_steer")
        val HEIGHT_SOUND = booleanPreferencesKey("height_sound")
        val PATH_ON = booleanPreferencesKey("path_on")
        val TUNE_GAIN = floatPreferencesKey("tune_gain")
        val TUNE_BURST = floatPreferencesKey("tune_burst")
        val TUNE_ENV_DB = floatPreferencesKey("tune_env_db")
        val CAL_MODE = stringPreferencesKey("cal_mode")
        val CAL_VOICE_BODY = floatPreferencesKey("cal_voice_body")
        val CAL_SIGH_DETAIL = floatPreferencesKey("cal_sigh_detail")
        val CAL_PLANE_SEP = floatPreferencesKey("cal_plane_sep")
        val CAL_AMB_CLARITY = floatPreferencesKey("cal_amb_clarity")
        val CAL_SUB_IMPACT = floatPreferencesKey("cal_sub_impact")
        val NEURAL_BASS_DEPTH = floatPreferencesKey("neural_bass_depth")
        val NEURAL_VOICE_REMIX = floatPreferencesKey("neural_voice_remix")
        val AB_REF_MODE = stringPreferencesKey("ab_ref_mode")
        val AB_MATCH_ENABLED = booleanPreferencesKey("ab_match_enabled")
        val AB_MATCH_LOCKED = booleanPreferencesKey("ab_match_locked")
        val TAB_S8U_CAL = booleanPreferencesKey("tab_s8u_cal")
        val ROOM_EQ_BANDS_CSV = stringPreferencesKey("room_eq_bands_csv")
        val ROOM_EQ_ENABLED = booleanPreferencesKey("room_eq_enabled")
        val LIVE_HEAD_TRACKING = booleanPreferencesKey("live_head_tracking_enabled")
        val SCENE_RESPIRATION = stringPreferencesKey("scene_respiration")
        val ENHANCE = intPreferencesKey("enhance")
        val BRIGHT = intPreferencesKey("bright")
        val SUBTITLE_SCALE = intPreferencesKey("subtitle_scale")
        val DESKTOP_MODE = booleanPreferencesKey("desktop_mode")
        val BLOCKED_HOSTS = stringSetPreferencesKey("blocked_hosts")
        val FAVORITES_JSON = stringPreferencesKey("site_favorites_json")
        val LOCAL_VIDEOS_JSON = stringPreferencesKey("local_videos_json")
    }

    val settingsFlow: Flow<AuraSettings> = context.auraDataStore.data.map { prefs ->
        AuraSettings(
            enabled = prefs[Keys.ENABLED] ?: true,
            adBlockEnabled = prefs[Keys.AD_BLOCK_ENABLED] ?: true,
            voice = (prefs[Keys.VOICE] ?: 0.60f).coerceIn(0f, 1f),
            bass = (prefs[Keys.BASS] ?: 0.55f).coerceIn(0f, 1f),
            immersion = (prefs[Keys.IMMERSION] ?: 0.50f).coerceIn(0f, 1f),
            punch = (prefs[Keys.PUNCH] ?: 0.50f).coerceIn(0f, 1f),
            room = (prefs[Keys.ROOM] ?: 0.50f).coerceIn(0f, 1f),
            cinema = prefs[Keys.CINEMA] ?: false,
            space = AuraSpaceMode.fromWire(prefs[Keys.SPACE]),
            look = AuraSoundLook.fromWire(prefs[Keys.LOOK]),
            dist = (prefs[Keys.DIST] ?: 0.55f).coerceIn(0.30f, 1.10f),
            spkHalfMeters = (prefs[Keys.SPK_HALF] ?: 0f).let { if (it <= 0f) 0f else it.coerceIn(0.10f, 0.22f) },
            headOffsetMeters = (prefs[Keys.HEAD_OFFSET] ?: 0f).coerceIn(-0.20f, 0.20f),
            xtcCalOffsetUs = (prefs[Keys.XTC_CAL_OFFSET_US] ?: 0f).coerceIn(-60f, 60f),
            hrtfProfile = (prefs[Keys.HRTF_PROFILE] ?: -1).coerceIn(-1, 2),
            impactAttackMs = (prefs[Keys.IMPACT_ATTACK_MS] ?: 6.0f).coerceIn(3.0f, 10.0f),
            impactBodyMs = (prefs[Keys.IMPACT_BODY_MS] ?: 75.0f).coerceIn(40.0f, 120.0f),
            deviceProfile = AuraDeviceProfile.fromWire(prefs[Keys.DEVICE_PROFILE]),
            loud = prefs[Keys.LOUD] ?: true,
            nightMode = prefs[Keys.NIGHT_MODE] ?: false,
            reliefStrong = prefs[Keys.RELIEF_STRONG] ?: false,
            dolbyEnv = prefs[Keys.DOLBY_ENV] ?: true,
            dolbyFit = prefs[Keys.DOLBY_FIT] ?: true,
            dolbySteer = prefs[Keys.DOLBY_STEER] ?: false,
            heightSound = prefs[Keys.HEIGHT_SOUND] ?: true,
            pathOn = prefs[Keys.PATH_ON] ?: true,
            tuneGain = (prefs[Keys.TUNE_GAIN] ?: 1.00f).coerceIn(0.60f, 1.60f),
            tuneBurst = (prefs[Keys.TUNE_BURST] ?: 1.00f).coerceIn(0.50f, 1.90f),
            tuneEnvDb = (prefs[Keys.TUNE_ENV_DB] ?: 2.80f).coerceIn(0f, 6.0f),
            calMode = AuraCalMode.fromWire(prefs[Keys.CAL_MODE]),
            calVoiceBody = (prefs[Keys.CAL_VOICE_BODY] ?: 1.00f).coerceIn(0.50f, 1.80f),
            calSighDetail = (prefs[Keys.CAL_SIGH_DETAIL] ?: 1.00f).coerceIn(0.40f, 1.80f),
            calPlaneSep = (prefs[Keys.CAL_PLANE_SEP] ?: 1.00f).coerceIn(0.50f, 1.80f),
            calAmbClarity = (prefs[Keys.CAL_AMB_CLARITY] ?: 1.00f).coerceIn(0.50f, 1.80f),
            calSubImpact = (prefs[Keys.CAL_SUB_IMPACT] ?: 1.00f).coerceIn(0.50f, 1.80f),
            neuralBassDepth = (prefs[Keys.NEURAL_BASS_DEPTH] ?: 1.00f).coerceIn(0.0f, 1.50f),
            neuralVoiceRemix = (prefs[Keys.NEURAL_VOICE_REMIX] ?: 1.00f).coerceIn(0.0f, 1.50f),
            abRefMode = if (prefs[Keys.AB_REF_MODE] == AuraCalMode.CURRENT.wireValue) {
                AuraCalMode.CURRENT
            } else {
                AuraCalMode.V66
            },
            abMatchEnabled = prefs[Keys.AB_MATCH_ENABLED] ?: true,
            abMatchLocked = prefs[Keys.AB_MATCH_LOCKED] ?: false,
            tabS8UltraCalEnabled = prefs[Keys.TAB_S8U_CAL] ?: true,
            roomEqBandsDb = decodeRoomEqBands(prefs[Keys.ROOM_EQ_BANDS_CSV]),
            roomEqEnabled = prefs[Keys.ROOM_EQ_ENABLED] ?: false,
            liveHeadTrackingEnabled = prefs[Keys.LIVE_HEAD_TRACKING] ?: false,
            sceneRespiration = AuraSceneRespiration.fromWire(prefs[Keys.SCENE_RESPIRATION]),
            enhance = (prefs[Keys.ENHANCE] ?: 0).coerceIn(0, 2),
            bright = (prefs[Keys.BRIGHT] ?: 0).coerceIn(0, 2),
            subtitleScale = (prefs[Keys.SUBTITLE_SCALE] ?: 1).coerceIn(0, 2),
            desktopMode = prefs[Keys.DESKTOP_MODE] ?: false,
            blockedHosts = prefs[Keys.BLOCKED_HOSTS] ?: emptySet(),
        )
    }

    val favoritesFlow: Flow<List<SiteFavorite>> = context.auraDataStore.data.map { prefs ->
        decodeFavorites(prefs[Keys.FAVORITES_JSON])
    }

    val localVideosFlow: Flow<List<LocalVideoItem>> = context.auraDataStore.data.map { prefs ->
        decodeLocalVideos(prefs[Keys.LOCAL_VIDEOS_JSON])
    }

    suspend fun save(settings: AuraSettings) {
        context.auraDataStore.edit { prefs ->
            prefs[Keys.ENABLED] = settings.enabled
            prefs[Keys.AD_BLOCK_ENABLED] = settings.adBlockEnabled
            prefs[Keys.VOICE] = settings.voice
            prefs[Keys.BASS] = settings.bass
            prefs[Keys.IMMERSION] = settings.immersion
            prefs[Keys.PUNCH] = settings.punch
            prefs[Keys.ROOM] = settings.room
            prefs[Keys.CINEMA] = settings.cinema
            prefs[Keys.SPACE] = settings.space.wireValue
            prefs[Keys.LOOK] = settings.look.wireValue
            prefs[Keys.DIST] = settings.dist
            prefs[Keys.SPK_HALF] = settings.spkHalfMeters
            prefs[Keys.HEAD_OFFSET] = settings.headOffsetMeters
            prefs[Keys.XTC_CAL_OFFSET_US] = settings.xtcCalOffsetUs
            prefs[Keys.HRTF_PROFILE] = settings.hrtfProfile
            prefs[Keys.IMPACT_ATTACK_MS] = settings.impactAttackMs
            prefs[Keys.IMPACT_BODY_MS] = settings.impactBodyMs
            prefs[Keys.DEVICE_PROFILE] = settings.deviceProfile.wireValue
            prefs[Keys.LOUD] = settings.loud
            prefs[Keys.NIGHT_MODE] = settings.nightMode
            prefs[Keys.RELIEF_STRONG] = settings.reliefStrong
            prefs[Keys.DOLBY_ENV] = settings.dolbyEnv
            prefs[Keys.DOLBY_FIT] = settings.dolbyFit
            prefs[Keys.DOLBY_STEER] = settings.dolbySteer
            prefs[Keys.HEIGHT_SOUND] = settings.heightSound
            prefs[Keys.PATH_ON] = settings.pathOn
            prefs[Keys.TUNE_GAIN] = settings.tuneGain
            prefs[Keys.TUNE_BURST] = settings.tuneBurst
            prefs[Keys.TUNE_ENV_DB] = settings.tuneEnvDb
            prefs[Keys.CAL_MODE] = settings.calMode.wireValue
            prefs[Keys.CAL_VOICE_BODY] = settings.calVoiceBody
            prefs[Keys.CAL_SIGH_DETAIL] = settings.calSighDetail
            prefs[Keys.CAL_PLANE_SEP] = settings.calPlaneSep
            prefs[Keys.CAL_AMB_CLARITY] = settings.calAmbClarity
            prefs[Keys.CAL_SUB_IMPACT] = settings.calSubImpact
            prefs[Keys.NEURAL_BASS_DEPTH] = settings.neuralBassDepth.coerceIn(0.0f, 1.50f)
            prefs[Keys.NEURAL_VOICE_REMIX] = settings.neuralVoiceRemix.coerceIn(0.0f, 1.50f)
            prefs[Keys.AB_REF_MODE] = if (settings.abRefMode == AuraCalMode.CURRENT) {
                AuraCalMode.CURRENT.wireValue
            } else {
                AuraCalMode.V66.wireValue
            }
            prefs[Keys.AB_MATCH_ENABLED] = settings.abMatchEnabled
            prefs[Keys.AB_MATCH_LOCKED] = settings.abMatchLocked
            prefs[Keys.TAB_S8U_CAL] = settings.tabS8UltraCalEnabled
            prefs[Keys.ROOM_EQ_BANDS_CSV] = encodeRoomEqBands(settings.roomEqBandsDb)
            prefs[Keys.ROOM_EQ_ENABLED] = settings.roomEqEnabled
            prefs[Keys.LIVE_HEAD_TRACKING] = settings.liveHeadTrackingEnabled
            prefs[Keys.SCENE_RESPIRATION] = settings.sceneRespiration.wireValue
            prefs[Keys.ENHANCE] = settings.enhance
            prefs[Keys.BRIGHT] = settings.bright
            prefs[Keys.SUBTITLE_SCALE] = settings.subtitleScale.coerceIn(0, 2)
            prefs[Keys.DESKTOP_MODE] = settings.desktopMode
            prefs[Keys.BLOCKED_HOSTS] = settings.blockedHosts
        }
    }

    suspend fun saveFavorites(favorites: List<SiteFavorite>) {
        context.auraDataStore.edit { prefs ->
            prefs[Keys.FAVORITES_JSON] = encodeFavorites(favorites)
        }
    }

    suspend fun saveLocalVideos(items: List<LocalVideoItem>) {
        context.auraDataStore.edit { prefs ->
            prefs[Keys.LOCAL_VIDEOS_JSON] = encodeLocalVideos(items)
        }
    }

    suspend fun resetDefaults() {
        save(AuraSettings())
    }

    private fun encodeFavorites(items: List<SiteFavorite>): String {
        val array = JSONArray()
        items.forEach { fav ->
            val obj = JSONObject().apply {
                put("id", fav.id)
                put("title", fav.title)
                put("url", fav.url)
                put("host", fav.host)
                put("addedAt", fav.addedAt)
            }
            array.put(obj)
        }
        return array.toString()
    }

    private fun decodeFavorites(raw: String?): List<SiteFavorite> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val url = obj.optString("url").trim()
                    if (!url.startsWith("http://", ignoreCase = true) &&
                        !url.startsWith("https://", ignoreCase = true)
                    ) {
                        continue
                    }
                    val host = obj.optString("host").trim()
                    val title = obj.optString("title").trim().ifBlank { host.ifBlank { url } }
                    val id = obj.optString("id").trim().ifBlank { url }
                    val addedAt = obj.optLong("addedAt", 0L)
                    add(SiteFavorite(id = id, title = title, url = url, host = host, addedAt = addedAt))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeLocalVideos(items: List<LocalVideoItem>): String {
        val array = JSONArray()
        items.take(10).forEach { item ->
            val obj = JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("uriString", item.uriString)
                put("mimeType", item.mimeType)
                put("addedAt", item.addedAt)
                put("lastPositionMs", item.lastPositionMs)
                put("durationMs", item.durationMs)
            }
            array.put(obj)
        }
        return array.toString()
    }

    private fun decodeLocalVideos(raw: String?): List<LocalVideoItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val uriString = obj.optString("uriString").trim()
                    if (uriString.isBlank()) continue
                    val id = obj.optString("id").trim().ifBlank { continue }
                    val title = obj.optString("title").trim().ifBlank { "Vidéo locale" }
                    val mimeType = obj.optString("mimeType").trim().ifBlank { "video/mp4" }
                    val addedAt = obj.optLong("addedAt", 0L)
                    val lastPositionMs = obj.optLong("lastPositionMs", 0L).coerceAtLeast(0L)
                    val durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L)
                    add(
                        LocalVideoItem(
                            id = id,
                            title = title,
                            uriString = uriString,
                            mimeType = mimeType,
                            addedAt = addedAt,
                            lastPositionMs = lastPositionMs,
                            durationMs = durationMs,
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeRoomEqBands(bands: List<Float>): String {
        val safe = AuraSettings.sanitizeRoomEqBands(bands)
        return safe.joinToString(",") { String.format(java.util.Locale.US, "%.2f", it) }
    }

    private fun decodeRoomEqBands(raw: String?): List<Float> {
        if (raw.isNullOrBlank()) return AuraSettings.DEFAULT_ROOM_EQ_BANDS
        val parsed = raw.split(",").mapNotNull { it.trim().toFloatOrNull() }
        return AuraSettings.sanitizeRoomEqBands(parsed)
    }
}
