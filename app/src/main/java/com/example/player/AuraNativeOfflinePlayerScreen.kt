package com.example.player

import android.app.Activity
import android.content.Context
import android.graphics.Color as AndroidColor
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.data.AuraCalMode
import com.example.data.AuraUiState
import com.example.data.LocalVideoItem
import com.example.player.dsp.TelemetryCsvLogger
import com.example.player.dsp.TelemetrySnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

private val PLAYBACK_SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

@OptIn(UnstableApi::class)
@Composable
fun AuraNativeOfflinePlayerScreen(
    video: LocalVideoItem,
    uiState: AuraUiState,
    onQuickToggleAB: () -> Unit,
    onToggleLiveHeadTracking: (Boolean) -> Unit,
    onSetSubtitleScale: (Int) -> Unit,
    onOpenStudio: () -> Unit,
    onSaveProgress: (videoId: String, positionMs: Long, durationMs: Long) -> Unit,
    onTelemetryUpdate: (isPlaying: Boolean, abGainDb: Float, abScene: String) -> Unit,
    telemetryCsvLogger: TelemetryCsvLogger,
    onTelemetrySnapshot: (isPlaying: Boolean, snapshot: TelemetrySnapshot) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    var isPlaying by remember { mutableStateOf(false) }
    val isPlayingAtomic = remember { AtomicBoolean(false) }
    var isBuffering by remember(video.id) { mutableStateOf(true) }
    var playbackError by remember(video.id) { mutableStateOf<String?>(null) }
    var positionMs by remember(video.id) { mutableLongStateOf(video.lastPositionMs) }
    var durationMs by remember(video.id) { mutableLongStateOf(video.durationMs) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }

    var hudVisible by remember { mutableStateOf(true) }
    var hudInteractionTick by remember { mutableIntStateOf(0) }
    var isLocked by remember { mutableStateOf(false) }
    var showUnlockChip by remember { mutableStateOf(false) }
    var unlockChipTick by remember { mutableIntStateOf(0) }
    var showTracksSheet by remember { mutableStateOf(false) }
    var currentTracks by remember(video.id) { mutableStateOf(Tracks.EMPTY) }
    var subtitlesDisabled by remember(video.id) { mutableStateOf(false) }
    var speedIndex by remember(video.id) { mutableIntStateOf(1) } // 1.0x
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var showObjects4dHud by rememberSaveable { mutableStateOf(false) }
    val isNeuralActiveMode = uiState.settings.calMode == AuraCalMode.NEXT ||
        uiState.settings.calMode == AuraCalMode.CUSTOM
    var hudStemVoice by remember { mutableFloatStateOf(0f) }
    var hudStemSfx by remember { mutableFloatStateOf(0f) }
    var hudStemMusic by remember { mutableFloatStateOf(0f) }
    var hudStemAmb by remember { mutableFloatStateOf(0f) }

    // Cinema gesture overlay states
    var seekFeedbackText by remember { mutableStateOf<String?>(null) }
    var seekFeedbackTick by remember { mutableIntStateOf(0) }
    var seekAccumSec by remember { mutableIntStateOf(0) }
    var lastSeekTapMs by remember { mutableLongStateOf(0L) }
    var isHorizontalScrubbing by remember { mutableStateOf(false) }
    var horizontalScrubTargetMs by remember { mutableLongStateOf(0L) }
    var horizontalScrubDeltaSec by remember { mutableLongStateOf(0L) }
    var gestureHudLabel by remember { mutableStateOf<String?>(null) }
    var gestureHudIsVolume by remember { mutableStateOf(true) }
    var gestureHudFraction by remember { mutableFloatStateOf(0.5f) }
    var gestureHudTick by remember { mutableIntStateOf(0) }
    var activeBrightness by remember {
        mutableFloatStateOf(
            (context as? Activity)?.window?.attributes?.screenBrightness
                ?.takeIf { it > 0f } ?: 0.55f
        )
    }

    // Intercept system back press while screen is locked
    BackHandler(enabled = isLocked) {
        showUnlockChip = true
        unlockChipTick++
    }

    val dspProcessor = remember(telemetryCsvLogger) {
        AuraNativeDspProcessor(
            onTelemetry = { abGainDb, abScene ->
                onTelemetryUpdate(isPlayingAtomic.get(), abGainDb, abScene)
            },
            onTelemetrySnapshot = { snapshot ->
                onTelemetrySnapshot(isPlayingAtomic.get(), snapshot)
            },
            telemetryCsvLogger = telemetryCsvLogger,
        ).also { proc ->
            // Seed current settings immediately before ExoPlayer prepares so first audio frames never jump config
            proc.updateConfig(
                AuraNativeDspProcessor.DspConfig.from(
                    settings = uiState.settings,
                    isExternalOutput = uiState.telemetry.isExternalOutput,
                    isLandscape = uiState.telemetry.isLandscape,
                    volumeDb = uiState.telemetry.volumeDb,
                    liveHeadPose = uiState.liveHeadPose,
                )
            )
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            AuraNativeDspProcessor.warmUpJitOnce()
        }
    }

    DisposableEffect(dspProcessor, context) {
        dspProcessor.attachAndroidContext(context.applicationContext)
        onDispose {
            dspProcessor.releaseNeuralBackend()
        }
    }

    // Push live settings, head pose & audio device state to native DSP processor
    LaunchedEffect(
        uiState.settings,
        uiState.liveHeadPose,
        uiState.telemetry.isExternalOutput,
        uiState.telemetry.isLandscape,
        uiState.telemetry.volumeDb,
    ) {
        dspProcessor.updateConfig(
            AuraNativeDspProcessor.DspConfig.from(
                settings = uiState.settings,
                isExternalOutput = uiState.telemetry.isExternalOutput,
                isLandscape = uiState.telemetry.isLandscape,
                volumeDb = uiState.telemetry.volumeDb,
                liveHeadPose = uiState.liveHeadPose,
            )
        )
    }

    val exoPlayer = remember(context) {
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                ctx: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                val bufferSizeProvider = DefaultAudioTrackBufferSizeProvider.Builder()
                    .setMinPcmBufferDurationUs(100_000)
                    .setMaxPcmBufferDurationUs(200_000)
                    .setPcmBufferMultiplicationFactor(2)
                    .build()
                val baseSink = DefaultAudioSink.Builder(ctx)
                    .setEnableFloatOutput(true)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioTrackBufferSizeProvider(bufferSizeProvider)
                    .setAudioProcessors(arrayOf(dspProcessor))
                    .build()
                return object : ForwardingAudioSink(baseSink) {
                    private var maxReportedPosUs: Long = 0L
                    private var lastRawPosUs: Long = -1L
                    private var appliedLatUs: Long = 0L

                    override fun flush() {
                        maxReportedPosUs = 0L
                        lastRawPosUs = -1L
                        appliedLatUs = 0L
                        super.flush()
                    }

                    override fun reset() {
                        maxReportedPosUs = 0L
                        lastRawPosUs = -1L
                        appliedLatUs = 0L
                        super.reset()
                    }

                    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                        val rawPosUs = super.getCurrentPositionUs(sourceEnded)
                        if (rawPosUs == AudioSink.CURRENT_POSITION_NOT_SET || rawPosUs <= 0L) {
                            return rawPosUs
                        }
                        val targetLatUs = dspProcessor.activeLatencyUs.coerceAtLeast(0L)
                        if (lastRawPosUs < 0L || rawPosUs < lastRawPosUs) {
                            appliedLatUs = targetLatUs.coerceAtMost(rawPosUs)
                        } else {
                            val deltaRawUs = rawPosUs - lastRawPosUs
                            // Slew reported latency smoothly (<= 5% clock adjustment) so A/V never stalls or jumps
                            val maxStep = (deltaRawUs / 20L).coerceAtLeast(1L)
                            val diff = targetLatUs - appliedLatUs
                            appliedLatUs += diff.coerceIn(-maxStep, maxStep)
                        }
                        lastRawPosUs = rawPosUs
                        val compUs = (rawPosUs - appliedLatUs).coerceAtLeast(0L)
                        if (compUs > maxReportedPosUs) {
                            maxReportedPosUs = compUs
                        }
                        return maxReportedPosUs
                    }
                }
            }
        }
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        // Local offline media: keep deep 15s-50s read-ahead while starting playback & seek almost immediately
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 250, 500)
            .build()

        ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    // Load video item, reset per-video playback parameters, and restore resume position cleanly
    LaunchedEffect(video.id, video.uriString) {
        playbackError = null
        isBuffering = true
        exoPlayer.playbackParameters = PlaybackParameters(1.0f)
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
        val uri = runCatching { Uri.parse(video.uriString) }.getOrNull()
        if (uri == null) {
            isBuffering = false
            playbackError = context.getString(R.string.native_error_file_access)
            return@LaunchedEffect
        }
        val mediaItem = MediaItem.fromUri(uri)
        val shouldResume = video.lastPositionMs > 3_000L &&
            (video.durationMs <= 0L || video.lastPositionMs < video.durationMs - 15_000L)
        exoPlayer.setMediaItem(mediaItem, if (shouldResume) video.lastPositionMs else 0L)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    // Dedicated ExoPlayer release & window brightness cleanup ONLY when leaving the player screen
    DisposableEffect(exoPlayer) {
        onDispose {
            isPlayingAtomic.set(false)
            exoPlayer.release()
            onTelemetryUpdate(false, 0f, "")
            // Restore system auto brightness when leaving cinema player
            (context as? Activity)?.window?.let { win ->
                val lp = win.attributes
                if (lp.screenBrightness >= 0f) {
                    lp.screenBrightness = -1f
                    win.attributes = lp
                }
            }
        }
    }

    // Per-video listener, lifecycle pause, and progress saving (never releases exoPlayer on video switch)
    DisposableEffect(exoPlayer, lifecycleOwner, video.id) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                isPlayingAtomic.set(playing)
                onTelemetryUpdate(playing, dspProcessor.lastAbGainDb, dspProcessor.lastAbScene)
                if (!playing) {
                    val dur = exoPlayer.duration.coerceAtLeast(0L)
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    if (dur > 0L) {
                        onSaveProgress(video.id, pos, dur)
                    }
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                currentTracks = tracks
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playbackError = null
                }
                val dur = exoPlayer.duration.coerceAtLeast(0L)
                if (dur > 0L) durationMs = dur
                if (playbackState == Player.STATE_ENDED) {
                    hudVisible = true
                    onSaveProgress(video.id, 0L, dur)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                isPlaying = false
                isPlayingAtomic.set(false)
                hudVisible = true
                playbackError = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                    PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                    PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> {
                        context.getString(R.string.native_error_file_access)
                    }
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED -> {
                        context.getString(R.string.native_error_codec)
                    }
                    else -> context.getString(R.string.native_error_generic, error.errorCodeName)
                }
            }
        }
        exoPlayer.addListener(listener)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                val dur = exoPlayer.duration.coerceAtLeast(0L)
                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                if (dur > 0L) onSaveProgress(video.id, pos, dur)
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            if (dur > 0L) {
                val finished = pos >= (dur * 0.95).toLong()
                onSaveProgress(video.id, if (finished) 0L else pos, dur)
            }
            exoPlayer.removeListener(listener)
        }
    }

    // Immediate sync when HUD becomes visible
    LaunchedEffect(hudVisible, exoPlayer) {
        if (hudVisible) {
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            if (dur > 0L) durationMs = dur
            if (!isScrubbing) positionMs = pos
        }
    }

    // Periodic progress polling (HUD visible only) & checkpoint saving (every 15s)
    LaunchedEffect(exoPlayer, video.id) {
        var tick = 0
        while (true) {
            val dur = exoPlayer.duration.coerceAtLeast(0L)
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            if (hudVisible) {
                if (dur > 0L) durationMs = dur
                if (!isScrubbing) positionMs = pos
            }
            tick++
            if (tick % 30 == 0 && dur > 0L && exoPlayer.isPlaying) {
                val finished = pos >= (dur * 0.95).toLong()
                onSaveProgress(video.id, if (finished) 0L else pos, dur)
            }
            delay(500L)
        }
    }

    // Live 4-object HUD polling ONLY when user enables the discreet Objets 4D indicator in Next / Sur-Mesure
    LaunchedEffect(showObjects4dHud, isNeuralActiveMode, dspProcessor) {
        if (!showObjects4dHud || !isNeuralActiveMode) {
            hudStemVoice = 0f
            hudStemSfx = 0f
            hudStemMusic = 0f
            hudStemAmb = 0f
            return@LaunchedEffect
        }
        while (true) {
            hudStemVoice = dspProcessor.lastStemVoice.coerceIn(0f, 1f)
            hudStemSfx = dspProcessor.lastStemSfx.coerceIn(0f, 1f)
            hudStemMusic = dspProcessor.lastStemMusic.coerceIn(0f, 1f)
            hudStemAmb = dspProcessor.lastStemAmb.coerceIn(0f, 1f)
            delay(120L)
        }
    }

    // Auto-hide HUD 2.0 seconds after last interaction while playing
    LaunchedEffect(hudVisible, isPlaying, hudInteractionTick, showTracksSheet) {
        if (hudVisible && isPlaying && !showTracksSheet) {
            delay(2000L)
            hudVisible = false
        }
    }

    // Auto-hide floating unlock chip after 2.5 seconds
    LaunchedEffect(showUnlockChip, unlockChipTick) {
        if (showUnlockChip) {
            delay(2500L)
            showUnlockChip = false
        }
    }

    // Auto-dismiss cumulative multi-tap seek indicator
    LaunchedEffect(seekFeedbackTick) {
        if (seekFeedbackText != null) {
            delay(900L)
            seekFeedbackText = null
            seekAccumSec = 0
        }
    }

    // Auto-dismiss vertical brightness/volume pill
    LaunchedEffect(gestureHudTick) {
        if (gestureHudLabel != null) {
            delay(900L)
            gestureHudLabel = null
        }
    }

    fun bumpHud() {
        hudInteractionTick++
    }

    fun seekBy(deltaMs: Long) {
        val dur = exoPlayer.duration.coerceAtLeast(0L)
        val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
        exoPlayer.seekTo(target)
        positionMs = target
        val stepSec = (deltaMs / 1000L).toInt()
        val now = SystemClock.elapsedRealtime()
        val sameDir = (seekAccumSec > 0 && stepSec > 0) || (seekAccumSec < 0 && stepSec < 0)
        seekAccumSec = if (sameDir && (now - lastSeekTapMs) <= 850L) {
            seekAccumSec + stepSec
        } else {
            stepSec
        }
        lastSeekTapMs = now
        seekFeedbackText = if (seekAccumSec > 0) "+${seekAccumSec} s" else "−${abs(seekAccumSec)} s"
        seekFeedbackTick++
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("native_offline_player_root"),
    ) {
        // Hardware-accelerated Media3 Video Surface + Cinema-Styled Embedded Subtitles
        val subtitleScale = uiState.settings.subtitleScale
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    player = exoPlayer
                    this.resizeMode = resizeMode
                    setKeepContentOnPlayerReset(true)
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    applyCinemaSubtitles(this, subtitleScale)
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) view.player = exoPlayer
                if (view.resizeMode != resizeMode) view.resizeMode = resizeMode
                applyCinemaSubtitles(view, subtitleScale)
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Cinema Gesture Layer (single tap HUD/unlock, cumulative double tap ±10s, vertical drag, horizontal scrub)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(isLocked) {
                    detectTapGestures(
                        onTap = {
                            if (isLocked) {
                                showUnlockChip = !showUnlockChip
                                if (showUnlockChip) unlockChipTick++
                            } else {
                                hudVisible = !hudVisible
                                if (hudVisible) bumpHud()
                            }
                        },
                        onDoubleTap = { offset ->
                            if (isLocked) {
                                showUnlockChip = true
                                unlockChipTick++
                                return@detectTapGestures
                            }
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            when {
                                offset.x < w * 0.38f -> seekBy(-10_000L)
                                offset.x > w * 0.62f -> seekBy(10_000L)
                                else -> {
                                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                    hudVisible = true
                                    bumpHud()
                                }
                            }
                        },
                    )
                }
                .pointerInput(isLocked, audioManager) {
                    var dragIsRightSide = true
                    var dragAccumulatedVol = 0f
                    var lastAppliedVolStep = -1
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            if (isLocked) return@detectVerticalDragGestures
                            dragIsRightSide = offset.x >= size.width * 0.5f
                            if (dragIsRightSide && audioManager != null) {
                                val maxV = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                val curV = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                dragAccumulatedVol = curV.toFloat() / maxV.toFloat()
                                lastAppliedVolStep = curV
                            }
                        },
                        onVerticalDrag = { _, dragAmount ->
                            if (isLocked) return@detectVerticalDragGestures
                            val h = size.height.toFloat().coerceAtLeast(300f)
                            val delta = -dragAmount / (h * 0.65f)
                            if (dragIsRightSide) {
                                val am = audioManager ?: return@detectVerticalDragGestures
                                val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                dragAccumulatedVol = (dragAccumulatedVol + delta).coerceIn(0f, 1f)
                                val targetStep = (dragAccumulatedVol * maxV).roundToInt().coerceIn(0, maxV)
                                if (targetStep != lastAppliedVolStep) {
                                    am.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                                    lastAppliedVolStep = targetStep
                                }
                                gestureHudIsVolume = true
                                gestureHudFraction = dragAccumulatedVol
                                gestureHudLabel = "${(dragAccumulatedVol * 100f).roundToInt()} %"
                                gestureHudTick++
                            } else {
                                activeBrightness = (activeBrightness + delta).coerceIn(0.05f, 1f)
                                (context as? Activity)?.window?.let { win ->
                                    val lp = win.attributes
                                    lp.screenBrightness = activeBrightness
                                    win.attributes = lp
                                }
                                gestureHudIsVolume = false
                                gestureHudFraction = activeBrightness
                                gestureHudLabel = "${(activeBrightness * 100f).roundToInt()} %"
                                gestureHudTick++
                            }
                        },
                    )
                }
                .pointerInput(isLocked, exoPlayer) {
                    var scrubActive = false
                    var scrubStartPosMs = 0L
                    var scrubDurMs = 0L
                    var scrubAccumPx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = {
                            if (isLocked) {
                                scrubActive = false
                                return@detectHorizontalDragGestures
                            }
                            val dur = exoPlayer.duration.coerceAtLeast(0L)
                            if (dur <= 0L) {
                                scrubActive = false
                                return@detectHorizontalDragGestures
                            }
                            scrubActive = true
                            scrubDurMs = dur
                            scrubStartPosMs = exoPlayer.currentPosition.coerceIn(0L, dur)
                            scrubAccumPx = 0f
                            horizontalScrubTargetMs = scrubStartPosMs
                            horizontalScrubDeltaSec = 0L
                            isHorizontalScrubbing = true
                        },
                        onHorizontalDrag = { _, dragAmount ->
                            if (!scrubActive || isLocked) return@detectHorizontalDragGestures
                            scrubAccumPx += dragAmount
                            val wPx = size.width.toFloat().coerceAtLeast(300f)
                            val spanMs = minOf(scrubDurMs, 180_000L).coerceAtLeast(30_000L)
                            val deltaMs = ((scrubAccumPx / wPx) * spanMs).toLong()
                            val target = (scrubStartPosMs + deltaMs).coerceIn(0L, scrubDurMs)
                            horizontalScrubTargetMs = target
                            horizontalScrubDeltaSec = (target - scrubStartPosMs) / 1000L
                            positionMs = target
                        },
                        onDragEnd = {
                            if (scrubActive) {
                                exoPlayer.seekTo(horizontalScrubTargetMs)
                                positionMs = horizontalScrubTargetMs
                            }
                            scrubActive = false
                            isHorizontalScrubbing = false
                        },
                        onDragCancel = {
                            scrubActive = false
                            isHorizontalScrubbing = false
                        },
                    )
                },
        )

        // Cumulative double-tap seek feedback badge
        AnimatedVisibility(
            visible = seekFeedbackText != null && !isHorizontalScrubbing,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Black.copy(alpha = 0.76f),
                border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.55f)),
            ) {
                Text(
                    text = seekFeedbackText.orEmpty(),
                    style = typography.titleLarge.copy(fontFamily = FontFamily.Monospace),
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
                )
            }
        }

        // Horizontal drag-to-scrub preview badge
        AnimatedVisibility(
            visible = isHorizontalScrubbing,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            val deltaSign = if (horizontalScrubDeltaSec >= 0L) "+" else "−"
            val deltaFormatted = formatDurationMs(abs(horizontalScrubDeltaSec) * 1000L)
            val scrubFrac = if (durationMs > 0L) {
                (horizontalScrubTargetMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color.Black.copy(alpha = 0.80f),
                border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.55f)),
                modifier = Modifier.testTag("native_player_scrub_preview"),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = formatDurationMs(horizontalScrubTargetMs),
                            style = typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                            color = Color.White,
                        )
                        Text(
                            text = "$deltaSign$deltaFormatted",
                            style = typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                            color = colorScheme.primary,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(172.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.24f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(scrubFrac)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(colorScheme.primary),
                        )
                    }
                }
            }
        }

        // Brightness / Volume gesture indicator with inline progress bar
        AnimatedVisibility(
            visible = gestureHudLabel != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 74.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.Black.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = if (gestureHudIsVolume) {
                                Icons.AutoMirrored.Filled.VolumeUp
                            } else {
                                Icons.Filled.Brightness6
                            },
                            contentDescription = null,
                            tint = colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = (if (gestureHudIsVolume) {
                                stringResource(R.string.native_gesture_volume)
                            } else {
                                stringResource(R.string.native_gesture_brightness)
                            }) + " · " + gestureHudLabel.orEmpty(),
                            style = typography.labelLarge,
                            color = Color.White,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(156.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.24f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(gestureHudFraction.coerceIn(0f, 1f))
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(colorScheme.primary),
                        )
                    }
                }
            }
        }

        // Floating unlock pill when screen lock is active
        AnimatedVisibility(
            visible = isLocked && showUnlockChip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 26.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Black.copy(alpha = 0.80f),
                border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.72f)),
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable {
                        isLocked = false
                        showUnlockChip = false
                        hudVisible = true
                        bumpHud()
                    }
                    .testTag("native_player_unlock"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.LockOpen,
                        contentDescription = stringResource(R.string.cd_native_unlock),
                        tint = colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.native_unlock),
                        style = typography.labelLarge,
                        color = Color.White,
                    )
                }
            }
        }

        // Optional discreet 4-Object Neural Indicator (OFF by default, auto-hidden in v66 Pur / Actuel)
        AnimatedVisibility(
            visible = showObjects4dHud && isNeuralActiveMode && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(top = 66.dp, end = 12.dp),
        ) {
            NeuralObjects4dHudCapsule(
                stemVoice = hudStemVoice,
                stemSfx = hudStemSfx,
                stemMusic = hudStemMusic,
                stemAmb = hudStemAmb,
            )
        }

        // Full Cinema HUD Overlay (Top Bar, Center Transport, Bottom Timeline)
        AnimatedVisibility(
            visible = hudVisible && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top Scrim + Bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.82f), Color.Transparent)
                            )
                        )
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("native_player_back"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_native_back),
                                tint = Color.White,
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = video.title,
                                style = typography.titleMedium,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sceneSubtitle = buildString {
                                append("Media3 · ")
                                append(
                                    when (uiState.settings.calMode) {
                                        AuraCalMode.V66 -> "v66 Pur"
                                        AuraCalMode.CURRENT -> "Actuel"
                                        AuraCalMode.NEXT -> "Aura Next"
                                        AuraCalMode.CUSTOM -> "Sur-Mesure"
                                    }
                                )
                                if (uiState.telemetry.abScene.isNotBlank()) {
                                    append(" · ")
                                    append(uiState.telemetry.abScene)
                                }
                            }
                            Text(
                                text = sceneSubtitle,
                                style = typography.labelSmall,
                                color = Color.White.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // Quick A↔B equal-loudness flip pill
                        val isSideA = uiState.settings.calMode == AuraCalMode.NEXT ||
                            uiState.settings.calMode == AuraCalMode.CUSTOM
                        val modeShort = when (uiState.settings.calMode) {
                            AuraCalMode.V66 -> "B·v66"
                            AuraCalMode.CURRENT -> "B·Actu"
                            AuraCalMode.NEXT -> "A·Next"
                            AuraCalMode.CUSTOM -> "A·Perso"
                        }
                        val dbLabel = if (uiState.settings.abMatchEnabled) {
                            val sign = if (uiState.telemetry.abGainDb >= 0f) "+" else ""
                            String.format(Locale.FRANCE, "%s%.1f", sign, uiState.telemetry.abGainDb)
                        } else {
                            stringResource(R.string.ab_status_raw)
                        }
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = if (isSideA) colorScheme.secondaryContainer.copy(alpha = 0.88f)
                            else colorScheme.surfaceVariant.copy(alpha = 0.86f),
                            border = BorderStroke(
                                1.dp,
                                if (isSideA) colorScheme.secondary else colorScheme.primary,
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .clickable {
                                    onQuickToggleAB()
                                    bumpHud()
                                }
                                .testTag("native_player_ab_flip"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.CompareArrows,
                                    contentDescription = stringResource(R.string.cd_ab_quick_toggle),
                                    tint = if (isSideA) colorScheme.secondary else colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "$modeShort · $dbLabel",
                                    style = typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                    color = if (isSideA) colorScheme.onSecondaryContainer else colorScheme.onSurface,
                                    maxLines = 1,
                                )
                            }
                        }

                        // Discrete Live Camera Head Tracking Toggle (speakers only)
                        if (!uiState.telemetry.isExternalOutput) {
                            val trackOn = uiState.settings.liveHeadTrackingEnabled
                            val trackLocked = trackOn && uiState.liveHeadPose.active && uiState.liveHeadPose.faceDetected
                            Surface(
                                shape = CircleShape,
                                color = if (trackOn) {
                                    colorScheme.secondaryContainer.copy(alpha = 0.88f)
                                } else {
                                    Color.Black.copy(alpha = 0.45f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    when {
                                        trackLocked -> colorScheme.secondary
                                        trackOn -> colorScheme.primary.copy(alpha = 0.7f)
                                        else -> Color.White.copy(alpha = 0.30f)
                                    }
                                ),
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        onToggleLiveHeadTracking(!trackOn)
                                        bumpHud()
                                    }
                                    .testTag("native_player_head_track"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.Face,
                                        contentDescription = stringResource(R.string.cd_native_head_track),
                                        tint = if (trackOn) colorScheme.secondary else Color.White.copy(alpha = 0.82f),
                                        modifier = Modifier.size(21.dp),
                                    )
                                }
                            }
                        }

                        // Studio DSP button
                        Surface(
                            shape = CircleShape,
                            color = colorScheme.primaryContainer.copy(alpha = 0.90f),
                            border = BorderStroke(1.dp, colorScheme.primary),
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable {
                                    onOpenStudio()
                                    bumpHud()
                                }
                                .testTag("native_player_studio"),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.GraphicEq,
                                    contentDescription = stringResource(R.string.cd_aura_controls),
                                    tint = colorScheme.primary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }

                // Center Play / Pause / ±10s Transport Cluster
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.52f),
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .clickable {
                                seekBy(-10_000L)
                                bumpHud()
                            }
                            .testTag("native_player_rew10"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Replay10,
                                contentDescription = stringResource(R.string.cd_native_rew10),
                                tint = Color.White,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = colorScheme.primary.copy(alpha = 0.92f),
                        modifier = Modifier
                            .size(68.dp)
                            .clip(CircleShape)
                            .clickable {
                                if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                bumpHud()
                            }
                            .testTag("native_player_play_pause"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = stringResource(
                                    if (isPlaying) R.string.cd_native_pause else R.string.cd_native_play
                                ),
                                tint = colorScheme.onPrimary,
                                modifier = Modifier.size(38.dp),
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.52f),
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .clickable {
                                seekBy(10_000L)
                                bumpHud()
                            }
                            .testTag("native_player_fwd10"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Forward10,
                                contentDescription = stringResource(R.string.cd_native_fwd10),
                                tint = Color.White,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                }

                // Bottom Scrim + Seek Bar + Speed / Aspect Controls
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f))
                            )
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val displayedPos = if (isScrubbing) scrubPositionMs else positionMs
                    val safeDuration = durationMs.coerceAtLeast(1L)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = formatDurationMs(displayedPos),
                            style = typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = Color.White,
                        )
                        Slider(
                            value = (displayedPos.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f),
                            onValueChange = { frac ->
                                isScrubbing = true
                                scrubPositionMs = (frac * safeDuration).toLong()
                                bumpHud()
                            },
                            onValueChangeFinished = {
                                exoPlayer.seekTo(scrubPositionMs)
                                positionMs = scrubPositionMs
                                isScrubbing = false
                                bumpHud()
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = colorScheme.primary,
                                activeTrackColor = colorScheme.primary,
                                inactiveTrackColor = Color.White.copy(alpha = 0.30f),
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("native_player_seekbar"),
                        )
                        Text(
                            text = formatDurationMs(durationMs),
                            style = typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = Color.White.copy(alpha = 0.82f),
                        )
                    }

                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .widthIn(min = maxWidth),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // Playback speed cycle pill
                                val currentSpeed = PLAYBACK_SPEEDS[speedIndex]
                                PlayerControlPill(
                                    icon = Icons.Filled.Speed,
                                    label = String.format(Locale.FRANCE, "%.2g×", currentSpeed),
                                    onClick = {
                                        speedIndex = (speedIndex + 1) % PLAYBACK_SPEEDS.size
                                        exoPlayer.playbackParameters = PlaybackParameters(PLAYBACK_SPEEDS[speedIndex])
                                        bumpHud()
                                    },
                                    testTag = "native_player_speed",
                                )

                                // Aspect ratio cycle pill
                                val resizeLabel = when (resizeMode) {
                                    AspectRatioFrameLayout.RESIZE_MODE_FILL -> stringResource(R.string.native_resize_fill)
                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> stringResource(R.string.native_resize_zoom)
                                    else -> stringResource(R.string.native_resize_fit)
                                }
                                PlayerControlPill(
                                    icon = Icons.Filled.AspectRatio,
                                    label = resizeLabel,
                                    onClick = {
                                        resizeMode = when (resizeMode) {
                                            AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                        }
                                        bumpHud()
                                    },
                                    testTag = "native_player_resize",
                                )
                            }

                            Spacer(Modifier.width(12.dp))

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (isNeuralActiveMode) {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = if (showObjects4dHud) {
                                            colorScheme.primaryContainer.copy(alpha = 0.88f)
                                        } else {
                                            colorScheme.surfaceContainer.copy(alpha = 0.52f)
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (showObjects4dHud) colorScheme.primary else colorScheme.outlineVariant,
                                        ),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .clip(RoundedCornerShape(18.dp))
                                            .clickable {
                                                showObjects4dHud = !showObjects4dHud
                                                bumpHud()
                                            }
                                            .testTag("toggle_neural_objects_4d"),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Memory,
                                                contentDescription = stringResource(R.string.cd_hud_objects_4d),
                                                tint = if (showObjects4dHud) colorScheme.primary else colorScheme.onSurface,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                text = stringResource(R.string.hud_objects_4d_label),
                                                style = typography.labelMedium,
                                                color = if (showObjects4dHud) colorScheme.onPrimaryContainer else colorScheme.onSurface,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }

                                PlayerControlPill(
                                    icon = Icons.Filled.Lock,
                                    label = stringResource(R.string.native_lock),
                                    onClick = {
                                        isLocked = true
                                        hudVisible = false
                                        showUnlockChip = true
                                        unlockChipTick++
                                    },
                                    testTag = "native_player_lock",
                                )
                                PlayerControlPill(
                                    icon = Icons.Filled.Subtitles,
                                    label = stringResource(R.string.native_tracks_short),
                                    onClick = {
                                        showTracksSheet = true
                                        bumpHud()
                                    },
                                    testTag = "native_player_tracks",
                                )
                            }
                        }
                    }
                }
            }
        }

        // Buffering spinner when Media3 is decoding/seeking
        if (isBuffering && playbackError == null) {
            CircularProgressIndicator(
                color = colorScheme.primary,
                strokeWidth = 3.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(44.dp)
                    .testTag("native_player_buffering"),
            )
        }

        // Playback error recovery overlay
        playbackError?.let { errorMessage ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.80f))
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, colorScheme.error.copy(alpha = 0.55f)),
                    modifier = Modifier.testTag("native_player_error_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = colorScheme.error,
                            modifier = Modifier.size(36.dp),
                        )
                        Text(
                            text = stringResource(R.string.native_error_title),
                            style = typography.titleMedium,
                            color = colorScheme.onSurface,
                        )
                        Text(
                            text = errorMessage,
                            style = typography.bodyMedium,
                            color = colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(
                                onClick = onBack,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("native_player_error_exit"),
                            ) {
                                Text(stringResource(R.string.native_error_exit))
                            }
                            Button(
                                onClick = {
                                    playbackError = null
                                    isBuffering = true
                                    exoPlayer.prepare()
                                    exoPlayer.play()
                                },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("native_player_error_retry"),
                            ) {
                                Text(stringResource(R.string.native_error_retry))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showTracksSheet) {
        AuraTrackPickerSheet(
            tracks = currentTracks,
            subtitlesDisabled = subtitlesDisabled,
            subtitleScale = uiState.settings.subtitleScale,
            onSelectSubtitleScale = { scale ->
                onSetSubtitleScale(scale)
                bumpHud()
            },
            onSelectAudio = { group, trackIdx ->
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIdx))
                    .build()
                bumpHud()
            },
            onSelectSubtitle = { group, trackIdx ->
                subtitlesDisabled = false
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIdx))
                    .build()
                bumpHud()
            },
            onDisableSubtitles = {
                subtitlesDisabled = true
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                bumpHud()
            },
            onDismiss = { showTracksSheet = false },
        )
    }
}

@OptIn(UnstableApi::class)
private fun applyCinemaSubtitles(playerView: PlayerView, subtitleScale: Int) {
    val subView = playerView.subtitleView ?: return
    val appliedTag = subView.tag as? Int
    if (appliedTag == subtitleScale) return
    subView.tag = subtitleScale
    subView.setApplyEmbeddedStyles(false)
    subView.setApplyEmbeddedFontSizes(false)
    subView.setStyle(
        CaptionStyleCompat(
            0xFFF2F0EB.toInt(),
            0x40000000,
            AndroidColor.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
            AndroidColor.BLACK,
            null,
        )
    )
    val fraction = when (subtitleScale) {
        0 -> 0.044f
        2 -> 0.072f
        else -> 0.056f
    }
    subView.setFractionalTextSize(fraction)
    subView.setBottomPaddingFraction(0.06f)
}

@Composable
private fun PlayerControlPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.White.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
        modifier = Modifier
            .height(48.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun NeuralObjects4dHudCapsule(
    stemVoice: Float,
    stemSfx: Float,
    stemMusic: Float,
    stemAmb: Float,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.surfaceContainer.copy(alpha = 0.78f),
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = modifier.testTag("neural_objects_4d_indicator"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NeuralObjects4dMiniBar(
                label = stringResource(R.string.stem_voice_short),
                value = stemVoice,
                barColor = colorScheme.primary,
            )
            NeuralObjects4dMiniBar(
                label = stringResource(R.string.stem_sfx_short),
                value = stemSfx,
                barColor = colorScheme.error,
            )
            NeuralObjects4dMiniBar(
                label = stringResource(R.string.stem_music_short),
                value = stemMusic,
                barColor = colorScheme.secondary,
            )
            NeuralObjects4dMiniBar(
                label = stringResource(R.string.stem_amb_short),
                value = stemAmb,
                barColor = colorScheme.tertiary,
            )
        }
    }
}

@Composable
private fun NeuralObjects4dMiniBar(
    label: String,
    value: Float,
    barColor: Color,
) {
    val animated by animateFloatAsState(
        targetValue = value.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = 280f, dampingRatio = 0.85f),
        label = "hud_stem_bar_$label",
    )
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(
            modifier = Modifier
                .width(5.dp)
                .height(18.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(trackColor),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((18f * animated.coerceAtLeast(0.14f)).dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(barColor),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = barColor,
            maxLines = 1,
        )
    }
}

fun formatDurationMs(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSec = ms / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}
