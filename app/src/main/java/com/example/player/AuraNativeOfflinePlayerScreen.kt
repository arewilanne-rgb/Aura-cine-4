package com.example.player

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.data.AuraCalMode
import com.example.data.AuraUiState
import com.example.data.LocalVideoItem
import com.example.player.dsp.TelemetryCsvLogger
import com.example.player.dsp.TelemetrySnapshot
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

private val PLAYBACK_SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

@OptIn(UnstableApi::class)
@Composable
fun AuraNativeOfflinePlayerScreen(
    video: LocalVideoItem,
    uiState: AuraUiState,
    onQuickToggleAB: () -> Unit,
    onToggleLiveHeadTracking: (Boolean) -> Unit,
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
    var showTracksSheet by remember { mutableStateOf(false) }
    var currentTracks by remember(video.id) { mutableStateOf(Tracks.EMPTY) }
    var subtitlesDisabled by remember(video.id) { mutableStateOf(false) }
    var speedIndex by remember(video.id) { mutableIntStateOf(1) } // 1.0x
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }

    // Cinema gesture overlay states
    var seekFeedbackText by remember { mutableStateOf<String?>(null) }
    var seekFeedbackTick by remember { mutableIntStateOf(0) }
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

    val dspProcessor = remember(telemetryCsvLogger) {
        AuraNativeDspProcessor(
            onTelemetry = { abGainDb, abScene ->
                onTelemetryUpdate(isPlayingAtomic.get(), abGainDb, abScene)
            },
            onTelemetrySnapshot = { snapshot ->
                onTelemetrySnapshot(isPlayingAtomic.get(), snapshot)
            },
            telemetryCsvLogger = telemetryCsvLogger,
        )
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
                val baseSink = DefaultAudioSink.Builder(ctx)
                    .setEnableFloatOutput(true)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(dspProcessor))
                    .build()
                return object : ForwardingAudioSink(baseSink) {
                    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                        val rawPosUs = super.getCurrentPositionUs(sourceEnded)
                        if (rawPosUs == AudioSink.CURRENT_POSITION_NOT_SET || rawPosUs <= 0L) {
                            return rawPosUs
                        }
                        return (rawPosUs - dspProcessor.activeLatencyUs).coerceAtLeast(0L)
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

        ExoPlayer.Builder(context, renderersFactory)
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

    // Auto-hide HUD 4 seconds after last interaction while playing
    LaunchedEffect(hudVisible, isPlaying, hudInteractionTick, showTracksSheet) {
        if (hudVisible && isPlaying && !showTracksSheet) {
            delay(4000L)
            hudVisible = false
        }
    }

    // Auto-dismiss double-tap seek indicator
    LaunchedEffect(seekFeedbackTick) {
        if (seekFeedbackText != null) {
            delay(750L)
            seekFeedbackText = null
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
        seekFeedbackText = if (deltaMs > 0L) "+10 s" else "−10 s"
        seekFeedbackTick++
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("native_offline_player_root"),
    ) {
        // Hardware-accelerated Media3 Video Surface + Embedded Subtitles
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
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) view.player = exoPlayer
                if (view.resizeMode != resizeMode) view.resizeMode = resizeMode
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Cinema Gesture Layer (single tap HUD, double tap ±10s, vertical drag left=brightness / right=volume)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            hudVisible = !hudVisible
                            if (hudVisible) bumpHud()
                        },
                        onDoubleTap = { offset ->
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
                .pointerInput(audioManager) {
                    var dragIsRightSide = true
                    var dragAccumulatedVol = 0f
                    var lastAppliedVolStep = -1
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            dragIsRightSide = offset.x >= size.width * 0.5f
                            if (dragIsRightSide && audioManager != null) {
                                val maxV = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                val curV = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                dragAccumulatedVol = curV.toFloat() / maxV.toFloat()
                                lastAppliedVolStep = curV
                            }
                        },
                        onVerticalDrag = { _, dragAmount ->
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
                },
        )

        // Double-tap seek feedback badge
        AnimatedVisibility(
            visible = seekFeedbackText != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Black.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.55f)),
            ) {
                Text(
                    text = seekFeedbackText.orEmpty(),
                    style = typography.titleLarge,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
                )
            }
        }

        // Brightness / Volume gesture indicator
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
                color = Color.Black.copy(alpha = 0.76f),
                border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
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
            }
        }

        // Full Cinema HUD Overlay (Top Bar, Center Transport, Bottom Timeline)
        AnimatedVisibility(
            visible = hudVisible,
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

                        // Audio / Subtitles Track Picker button
                        IconButton(
                            onClick = {
                                showTracksSheet = true
                                bumpHud()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("native_player_tracks"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Subtitles,
                                contentDescription = stringResource(R.string.cd_native_tracks),
                                tint = Color.White,
                            )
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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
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

                        PlayerControlPill(
                            icon = Icons.Filled.Subtitles,
                            label = stringResource(R.string.native_tracks_short),
                            onClick = {
                                showTracksSheet = true
                                bumpHud()
                            },
                            testTag = "native_player_tracks_bottom",
                        )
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
            modifier = Modifier.padding(horizontal = 14.dp),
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
            )
        }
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
