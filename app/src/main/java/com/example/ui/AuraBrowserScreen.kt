package com.example.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.browser.AuraBridge
import com.example.browser.AuraScriptLoader
import com.example.browser.AuraWebChromeClient
import com.example.browser.AuraWebViewClient
import com.example.data.AuraCalMode
import com.example.data.BlockedRedirect
import com.example.data.HomeTab
import com.example.data.LiveHeadPose
import com.example.player.AuraNativeOfflinePlayerScreen
import com.example.player.LiveHeadTracker
import com.example.ui.components.AuraControlSheet
import com.example.ui.components.AuraStartHub
import kotlinx.coroutines.delay
import java.util.Locale

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AuraBrowserScreen(
    viewModel: AuraViewModel,
    onFullscreenChanged: (Boolean) -> Unit,
    onKeepScreenOnChanged: (Boolean) -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val colorScheme = MaterialTheme.colorScheme

    var showStudioSheet by remember { mutableStateOf(false) }
    var csvExportStatus by remember { mutableStateOf<String?>(null) }
    var urlInput by remember { mutableStateOf("") }
    var isUrlFocused by remember { mutableStateOf(false) }

    LaunchedEffect(csvExportStatus) {
        if (csvExportStatus != null) {
            delay(3500)
            csvExportStatus = null
        }
    }

    // Fullscreen HTML5 video or native offline cinema player state
    var fullscreenView by remember { mutableStateOf<View?>(null) }
    var fullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    val isNativeOfflineActive = uiState.activeLocalVideo != null
    val isFullscreen = fullscreenView != null || isNativeOfflineActive
    val keepScreenOn = isFullscreen || uiState.telemetry.isPlaying

    LaunchedEffect(context) {
        AuraScriptLoader.preloadAsync(context)
    }

    LaunchedEffect(isFullscreen) {
        onFullscreenChanged(isFullscreen)
    }

    LaunchedEffect(keepScreenOn) {
        onKeepScreenOnChanged(keepScreenOn)
    }

    LaunchedEffect(uiState.currentUrl, uiState.currentTitle, uiState.isOfflineLocalPlayer, uiState.isHomeVisible, isUrlFocused) {
        if (!isUrlFocused) {
            urlInput = when {
                uiState.isHomeVisible -> ""
                uiState.isOfflineLocalPlayer -> uiState.currentTitle.ifBlank { "Hors ligne" }
                else -> uiState.currentUrl
            }
        }
    }

    LaunchedEffect(uiState.blockedRedirect?.id) {
        if (uiState.blockedRedirect != null) {
            delay(5500)
            viewModel.dismissBlockedRedirect()
        }
    }

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val bridge = remember(viewModel) {
        AuraBridge(
            settingsProvider = { viewModel.currentSettings() },
            pauseCounterProvider = { viewModel.currentPauseCounter() },
            deviceProbe = viewModel.deviceProbe,
            onReportEvent = { kind, detail ->
                if (kind == "openStudio") {
                    mainHandler.post { showStudioSheet = true }
                } else {
                    viewModel.onBridgeReport(kind, detail)
                }
            },
            onStreamFound = { url, pageUrl -> viewModel.onStreamFound(url, pageUrl) },
            livePoseProvider = { viewModel.currentLiveHeadPose() },
        )
    }

    val liveHeadTracker = remember { LiveHeadTracker() }
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var cameraPermAskedForHeadTrack by remember { mutableStateOf(false) }
    val headTrackCameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) {
            viewModel.toggleLiveHeadTracking(false)
        } else {
            viewModel.toggleLiveHeadTracking(true)
        }
    }

    fun requestToggleLiveHeadTracking(enabled: Boolean) {
        if (!enabled) {
            cameraPermAskedForHeadTrack = false
            viewModel.toggleLiveHeadTracking(false)
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        hasCameraPermission = granted
        if (granted) {
            viewModel.toggleLiveHeadTracking(true)
        } else {
            cameraPermAskedForHeadTrack = true
            headTrackCameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var defaultUserAgent by remember { mutableStateOf("") }

    var webViewInstance by remember(context, bridge) {
        mutableStateOf<WebView?>(null)
    }

    val auraWebViewClient = remember(context, bridge) {
        AuraWebViewClient(
            context = context,
            bridge = bridge,
            onPageStateChanged = { url, title, loading, canBack, canForward ->
                viewModel.onPageStateChanged(url, title, loading, canBack, canForward)
            },
            onAdBlocked = { viewModel.onAdBlocked() },
            allowedSessionBaseDomainsProvider = { viewModel.allowedSessionBaseDomains() },
            onRedirectBlocked = { url, host -> viewModel.onRedirectBlocked(url, host) },
            localMediaServer = viewModel.localMediaServer,
            onRendererCrashed = { crashedView ->
                if (webViewInstance === crashedView) {
                    webViewInstance = null
                }
            },
        )
    }

    fun ensureWebView(): WebView {
        webViewInstance?.let { return it }
        if (defaultUserAgent.isEmpty()) {
            defaultUserAgent = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
        }
        val created = WebView(context).apply {
            // Laisser LAYER_TYPE_NONE : l'accélération matérielle fenêtre reste active
            // sans allouer un FBO offscreen géant (2960x1848 sur Tab S8 Ultra).
            setLayerType(View.LAYER_TYPE_NONE, null)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            }
            setBackgroundColor(AndroidColor.parseColor("#0C0E13"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                builtInZoomControls = true
                displayZoomControls = false
                allowFileAccess = false
                allowContentAccess = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(true)
                userAgentString = if (viewModel.currentSettings().desktopMode) DESKTOP_USER_AGENT else defaultUserAgent
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(bridge, "AuraBridge")
            webViewClient = auraWebViewClient
            webChromeClient = AuraWebChromeClient(
                onProgressChangedCallback = { progress -> viewModel.onLoadProgress(progress) },
                onTitleChangedCallback = { title -> viewModel.onPageTitle(title) },
                onEnterFullscreen = { view, callback ->
                    fullscreenCallback?.onCustomViewHidden()
                    fullscreenView = view
                    fullscreenCallback = callback
                },
                onExitFullscreen = {
                    fullscreenView = null
                    fullscreenCallback = null
                },
                adBlockEnabledProvider = { viewModel.currentSettings().adBlockEnabled },
                onAdBlocked = { viewModel.onAdBlocked() },
                allowedSessionBaseDomainsProvider = { viewModel.allowedSessionBaseDomains() },
                onRedirectBlocked = { url, host -> viewModel.onRedirectBlocked(url, host) },
            )
        }
        webViewInstance = created
        return created
    }

    // Apply desktop User-Agent setting dynamically once WebView is initialized
    var appliedDesktopMode by remember { mutableStateOf(uiState.settings.desktopMode) }
    LaunchedEffect(uiState.settings.desktopMode, webViewInstance) {
        val activeWv = webViewInstance ?: return@LaunchedEffect
        val wantDesktop = uiState.settings.desktopMode
        activeWv.settings.userAgentString = if (wantDesktop) DESKTOP_USER_AGENT else defaultUserAgent
        if (wantDesktop != appliedDesktopMode) {
            appliedDesktopMode = wantDesktop
            if (!uiState.isHomeVisible && !uiState.isOfflineLocalPlayer && uiState.currentUrl.isNotBlank()) {
                activeWv.reload()
            }
        }
    }

    var isActivityResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    DisposableEffect(lifecycleOwner, auraWebViewClient) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isActivityResumed = true
                    viewModel.refreshDeviceSnapshot()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    isActivityResumed = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            fullscreenCallback?.onCustomViewHidden()
            auraWebViewClient.shutdown()
            webViewInstance?.let { wv ->
                wv.stopLoading()
                wv.removeJavascriptInterface("AuraBridge")
                wv.destroy()
            }
            webViewInstance = null
        }
    }

    // Coordinate Activity lifecycle & native Media3 offline player so WebView never resumes while paused
    LaunchedEffect(isActivityResumed, isNativeOfflineActive, webViewInstance) {
        val activeWv = webViewInstance ?: return@LaunchedEffect
        if (isActivityResumed && !isNativeOfflineActive) {
            activeWv.onResume()
        } else {
            activeWv.onPause()
        }
    }

    // Lifecycle-safe low-power (~6 Hz) Live Front-Camera Head Tracking for Dynamic XTC
    LaunchedEffect(
        isActivityResumed,
        uiState.settings.liveHeadTrackingEnabled,
        uiState.telemetry.isExternalOutput,
        uiState.telemetry.isLandscape,
        uiState.isCalibrationRunning,
        uiState.isHomeVisible,
        isNativeOfflineActive,
        hasCameraPermission,
    ) {
        val permNow = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (permNow != hasCameraPermission) hasCameraPermission = permNow

        if (uiState.settings.liveHeadTrackingEnabled && !permNow && isActivityResumed && !cameraPermAskedForHeadTrack) {
            cameraPermAskedForHeadTrack = true
            headTrackCameraPermLauncher.launch(Manifest.permission.CAMERA)
            liveHeadTracker.stop()
            viewModel.updateLiveHeadPose(LiveHeadPose(active = false))
            return@LaunchedEffect
        }
        if (!uiState.settings.liveHeadTrackingEnabled) {
            cameraPermAskedForHeadTrack = false
        }

        val shouldRunTracker = isActivityResumed &&
            uiState.settings.liveHeadTrackingEnabled &&
            !uiState.telemetry.isExternalOutput &&
            !uiState.isCalibrationRunning &&
            (!uiState.isHomeVisible || isNativeOfflineActive) &&
            permNow

        if (shouldRunTracker) {
            liveHeadTracker.start(
                context = context.applicationContext,
                isLandscape = uiState.telemetry.isLandscape,
                fallbackDistMeters = uiState.settings.dist,
            ) { pose ->
                viewModel.updateLiveHeadPose(pose)
            }
        } else {
            liveHeadTracker.stop()
            viewModel.updateLiveHeadPose(LiveHeadPose(active = false))
        }
    }

    DisposableEffect(liveHeadTracker) {
        onDispose {
            liveHeadTracker.stop()
        }
    }

    fun navigateTo(raw: String) {
        val resolved = viewModel.openUrl(raw) ?: return
        focusManager.clearFocus()
        ensureWebView().loadUrl(resolved)
    }

    val localVideoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            focusManager.clearFocus()
            viewModel.openLocalVideoUri(uri)
        }
    }

    val csvDoneMsg = stringResource(R.string.diag_export_csv_done)
    val csvErrorMsg = stringResource(R.string.diag_export_csv_error)
    val csvExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            val ok = runCatching {
                val payload = viewModel.exportTelemetryCsv().toByteArray(Charsets.UTF_8)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload)
                    out.flush()
                } ?: error("OutputStream unavailable")
            }.isSuccess
            csvExportStatus = if (ok) csvDoneMsg else csvErrorMsg
        }
    }

    // System back button navigation
    BackHandler(enabled = isFullscreen || showStudioSheet || !uiState.isHomeVisible) {
        when {
            showStudioSheet -> {
                showStudioSheet = false
            }
            isNativeOfflineActive -> {
                viewModel.closeLocalVideo()
            }
            fullscreenView != null -> {
                fullscreenCallback?.onCustomViewHidden()
                fullscreenView = null
                fullscreenCallback = null
            }
            webViewInstance?.canGoBack() == true -> {
                webViewInstance?.goBack()
            }
            else -> {
                viewModel.showHome()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colorScheme.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Sleek Cinema Top Browser Chrome (auto-hidden in fullscreen video)
            if (!isFullscreen) {
                BrowserTopBar(
                    urlInput = urlInput,
                    isUrlFocused = isUrlFocused,
                    isHomeVisible = uiState.isHomeVisible,
                    isOfflineLocalPlayer = uiState.isOfflineLocalPlayer,
                    isLoading = uiState.isLoading,
                    loadProgress = uiState.loadProgress,
                    canGoBack = uiState.canGoBack,
                    canGoForward = uiState.canGoForward,
                    isBookmarked = uiState.isCurrentPageBookmarked,
                    isEngineActive = uiState.settings.enabled && !uiState.isCurrentHostBlocked,
                    isPlaying = uiState.telemetry.isPlaying,
                    latencyMs = uiState.telemetry.latencyMs,
                    calMode = uiState.settings.calMode,
                    abMatchEnabled = uiState.settings.abMatchEnabled,
                    abGainDb = uiState.telemetry.abGainDb,
                    onQuickToggleAB = viewModel::quickToggleAB,
                    onUrlChange = { urlInput = it },
                    onFocusChange = { focused ->
                        isUrlFocused = focused
                        if (focused && !uiState.isHomeVisible) {
                            urlInput = if (uiState.isOfflineLocalPlayer) "" else uiState.currentUrl
                        }
                    },
                    onSubmit = { navigateTo(urlInput) },
                    onClearUrl = { urlInput = "" },
                    onBack = {
                        val wv = webViewInstance
                        if (wv != null && wv.canGoBack()) wv.goBack() else viewModel.showHome()
                    },
                    onForward = {
                        val wv = webViewInstance
                        if (wv != null && wv.canGoForward()) wv.goForward()
                    },
                    onReloadOrStop = {
                        val wv = webViewInstance
                        if (uiState.isLoading) wv?.stopLoading()
                        else if (!uiState.isHomeVisible) wv?.reload()
                    },
                    onToggleBookmark = { viewModel.toggleCurrentPageBookmark() },
                    onOpenFavorites = { viewModel.showHome(HomeTab.FAVORITES) },
                    onPickLocalVideo = { localVideoPicker.launch(arrayOf("video/*")) },
                    onHome = { viewModel.showHome(HomeTab.PORTALS) },
                    onOpenStudio = { showStudioSheet = true },
                )
            }

            // Main content area: lazily created WebView + Start Hub overlay
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(if (isFullscreen) Modifier else Modifier.navigationBarsPadding())
            ) {
                val activeWebView = webViewInstance
                if (activeWebView != null) {
                    AndroidView(
                        factory = { activeWebView },
                        modifier = Modifier.fillMaxSize()
                    )
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = uiState.isHomeVisible && !isFullscreen,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    AuraStartHub(
                        uiState = uiState,
                        onSelectTab = viewModel::selectHomeTab,
                        onOpenUrl = { navigateTo(it) },
                        onOpenStudio = { showStudioSheet = true },
                        onAddFavorite = viewModel::addFavorite,
                        onUpdateFavorite = viewModel::updateFavorite,
                        onDeleteFavorite = viewModel::removeFavorite,
                        onPickLocalVideo = { localVideoPicker.launch(arrayOf("video/*")) },
                        onOpenLocalVideo = { item ->
                            focusManager.clearFocus()
                            viewModel.openRecentLocalVideo(item)
                        },
                        onDeleteLocalVideo = viewModel::removeLocalVideo,
                    )
                }

                // Sleek floating shield banner when an external redirect/popup is intercepted
                androidx.compose.animation.AnimatedVisibility(
                    visible = uiState.blockedRedirect != null && !uiState.isHomeVisible && !isFullscreen,
                    enter = slideInVertically(animationSpec = spring()) { it / 2 } + fadeIn(),
                    exit = slideOutVertically(animationSpec = spring()) { it / 2 } + fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    val pending = uiState.blockedRedirect
                    if (pending != null) {
                        BlockedRedirectBanner(
                            redirect = pending,
                            onAllow = {
                                val allowedUrl = viewModel.allowBlockedRedirect()
                                if (allowedUrl != null) {
                                    ensureWebView().loadUrl(allowedUrl)
                                }
                            },
                            onDismiss = viewModel::dismissBlockedRedirect,
                        )
                    }
                }
            }
        }

        // Fullscreen HTML5 Video Container Overlay + 2.0 s Minimalist Wake HUD
        val activeFullscreenView = fullscreenView
        if (activeFullscreenView != null) {
            var fsHudVisible by remember(activeFullscreenView) { mutableStateOf(true) }
            var fsHudTick by remember(activeFullscreenView) { mutableStateOf(0) }
            LaunchedEffect(fsHudVisible, fsHudTick, showStudioSheet) {
                if (fsHudVisible && !showStudioSheet) {
                    delay(2000L)
                    fsHudVisible = false
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            setBackgroundColor(AndroidColor.BLACK)
                        }
                    },
                    update = { container ->
                        if (activeFullscreenView.parent !== container) {
                            (activeFullscreenView.parent as? ViewGroup)?.removeView(activeFullscreenView)
                            container.removeAllViews()
                            container.addView(
                                activeFullscreenView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Discrete top-right edge tap zone to wake the minimalist HUD without obstructing video taps
                if (!fsHudVisible) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(8.dp)
                            .size(width = 72.dp, height = 56.dp)
                            .testTag("web_fs_wake_zone")
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClickLabel = stringResource(R.string.cd_fs_wake_hud),
                                onClick = {
                                    fsHudVisible = true
                                    fsHudTick++
                                }
                            )
                    )
                }

                // Minimalist 2.0-second auto-hiding cinema audio bar
                AnimatedVisibility(
                    visible = fsHudVisible,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    val isRefMode = uiState.settings.calMode == AuraCalMode.V66 ||
                        uiState.settings.calMode == AuraCalMode.CURRENT
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
                        border = BorderStroke(
                            1.dp,
                            if (isRefMode) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Surface(
                                onClick = {
                                    viewModel.quickToggleAB()
                                    fsHudTick++
                                },
                                shape = CircleShape,
                                color = if (isRefMode) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("web_fs_ab_flip")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.CompareArrows,
                                        contentDescription = stringResource(R.string.cd_ab_quick_toggle),
                                        tint = if (isRefMode) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        },
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = when (uiState.settings.calMode) {
                                            AuraCalMode.V66 -> "B·v66"
                                            AuraCalMode.CURRENT -> "B·Actuel"
                                            AuraCalMode.CUSTOM -> stringResource(R.string.hud_fs_neural_v2)
                                            AuraCalMode.NEXT -> stringResource(R.string.hud_fs_neural_v2)
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isRefMode) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        },
                                        maxLines = 1
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    fsHudTick++
                                    showStudioSheet = true
                                },
                                modifier = Modifier.testTag("web_fs_studio")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.GraphicEq,
                                    contentDescription = stringResource(R.string.hud_fs_studio),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        // Native Jetpack Media3 Offline Cinema Player Overlay
        val activeLocal = uiState.activeLocalVideo
        if (activeLocal != null) {
            AuraNativeOfflinePlayerScreen(
                video = activeLocal,
                uiState = uiState,
                telemetryCsvLogger = viewModel.telemetryCsvLogger,
                onQuickToggleAB = viewModel::quickToggleAB,
                onToggleLiveHeadTracking = ::requestToggleLiveHeadTracking,
                onSetSubtitleScale = viewModel::setSubtitleScale,
                onOpenStudio = { showStudioSheet = true },
                onSaveProgress = viewModel::updateLocalVideoProgress,
                onTelemetryUpdate = viewModel::onNativePlayerTelemetry,
                onTelemetrySnapshot = viewModel::onNativeTelemetrySnapshot,
                onBack = viewModel::closeLocalVideo,
            )
        }
    }

    if (showStudioSheet) {
        AuraControlSheet(
            uiState = uiState,
            csvExportStatus = csvExportStatus,
            onDismiss = { showStudioSheet = false },
            onToggleMaster = viewModel::toggleMaster,
            onToggleAdBlock = { enabled ->
                viewModel.toggleAdBlock(enabled)
                if (!uiState.isHomeVisible && !uiState.isOfflineLocalPlayer && uiState.currentUrl.isNotBlank()) {
                    webViewInstance?.reload()
                }
            },
            onToggleSiteBypass = {
                viewModel.toggleCurrentHostBypass()
                if (!uiState.isHomeVisible && !uiState.isOfflineLocalPlayer && uiState.currentUrl.isNotBlank()) {
                    webViewInstance?.reload()
                }
            },
            onSelectSpace = viewModel::setSpaceMode,
            onSelectSoundLook = viewModel::setSoundLook,
            onSelectCalMode = viewModel::setCalMode,
            onQuickToggleAB = viewModel::quickToggleAB,
            onSelectAbRef = viewModel::setAbRefMode,
            onToggleAbMatch = viewModel::toggleAbMatch,
            onToggleAbLock = viewModel::toggleAbLock,
            onToggleStrictAbReference = viewModel::toggleStrictAbReference,
            onToggleTabS8UltraCal = viewModel::toggleTabS8UltraCal,
            onSelectDeviceProfile = viewModel::setDeviceProfile,
            onToggleRoomEq = viewModel::toggleRoomEq,
            onToggleLiveHeadTracking = ::requestToggleLiveHeadTracking,
            onSelectSceneRespiration = viewModel::setSceneRespiration,
            onCalibrationRunningChanged = viewModel::setCalibrationRunning,
            onSaveCalibration = { dist, spkHalf, hrtf, room, headOffset, xtcCalUs, roomEqBands, roomEqEnabled ->
                viewModel.saveCalibration(
                    dist = dist,
                    spkHalfMeters = spkHalf,
                    hrtfProfile = hrtf,
                    room = room,
                    headOffsetMeters = headOffset,
                    xtcCalOffsetUs = xtcCalUs,
                    roomEqBandsDb = roomEqBands,
                    roomEqEnabled = roomEqEnabled,
                )
            },
            onCalVoiceBodyChange = viewModel::setCalVoiceBody,
            onCalSighDetailChange = viewModel::setCalSighDetail,
            onCalPlaneSepChange = viewModel::setCalPlaneSep,
            onCalAmbClarityChange = viewModel::setCalAmbClarity,
            onCalSubImpactChange = viewModel::setCalSubImpact,
            onResetCalCustom = viewModel::resetCalCustom,
            onVoiceChange = viewModel::setVoice,
            onImmersionChange = viewModel::setImmersion,
            onBassChange = viewModel::setBass,
            onNeuralBassDepthChange = viewModel::setNeuralBassDepth,
            onNeuralVoiceRemixChange = viewModel::setNeuralVoiceRemix,
            onResetNeuralRemix = viewModel::resetNeuralRemix,
            onPunchChange = viewModel::setPunch,
            onRoomChange = viewModel::setRoom,
            onDistChange = viewModel::setDist,
            onToggleCinema = viewModel::toggleCinema,
            onToggleLoudness = viewModel::toggleLoudness,
            onToggleNightMode = viewModel::toggleNightMode,
            onToggleReliefStrong = viewModel::toggleReliefStrong,
            onToggleDolbyEnv = viewModel::toggleDolbyEnv,
            onToggleDolbyFit = viewModel::toggleDolbyFit,
            onToggleDolbySteer = viewModel::toggleDolbySteer,
            onToggleHeightSound = viewModel::toggleHeightSound,
            onTogglePathOn = viewModel::togglePathOn,
            onTuneGainChange = viewModel::setTuneGain,
            onTuneBurstChange = viewModel::setTuneBurst,
            onTuneEnvDbChange = viewModel::setTuneEnvDb,
            onImpactAttackMsChange = viewModel::setImpactAttackMs,
            onImpactBodyMsChange = viewModel::setImpactBodyMs,
            onSelectEnhance = viewModel::setEnhance,
            onSelectBright = viewModel::setBright,
            onToggleDesktopMode = viewModel::toggleDesktopMode,
            onOpenStream = { streamUrl ->
                showStudioSheet = false
                navigateTo(streamUrl)
            },
            onPauseVideos = viewModel::pausePageVideos,
            onExportTelemetryCsv = { csvExportLauncher.launch("aura_cine_telemetry.csv") },
            onResetDefaults = viewModel::resetDefaults,
        )
    }
}

@Composable
private fun BrowserTopBar(
    urlInput: String,
    isUrlFocused: Boolean,
    isHomeVisible: Boolean,
    isOfflineLocalPlayer: Boolean,
    isLoading: Boolean,
    loadProgress: Int,
    canGoBack: Boolean,
    canGoForward: Boolean,
    isBookmarked: Boolean,
    isEngineActive: Boolean,
    isPlaying: Boolean,
    latencyMs: Int?,
    calMode: AuraCalMode,
    abMatchEnabled: Boolean,
    abGainDb: Float,
    onQuickToggleAB: () -> Unit,
    onUrlChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onClearUrl: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReloadOrStop: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenFavorites: () -> Unit,
    onPickLocalVideo: () -> Unit,
    onHome: () -> Unit,
    onOpenStudio: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val isHttps = urlInput.startsWith("https://", ignoreCase = true) || isOfflineLocalPlayer

    Surface(
        color = colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isCompactBar = maxWidth < 520.dp
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (!isHomeVisible) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("nav_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = if (canGoBack) colorScheme.onSurface else colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onHome,
                            modifier = Modifier.testTag("nav_home_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Home,
                                contentDescription = stringResource(R.string.cd_home),
                                tint = colorScheme.primary
                            )
                        }
                    }

                    // URL / Search Bar Pill
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = colorScheme.surfaceVariant,
                        border = BorderStroke(
                            1.dp,
                            if (isUrlFocused) colorScheme.primary else colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .widthIn(min = 120.dp)
                            .height(48.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = 12.dp, end = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isHttps) Icons.Filled.Lock else Icons.Filled.Public,
                                contentDescription = null,
                                tint = if (isHttps) colorScheme.tertiary else colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (urlInput.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.url_placeholder),
                                        style = typography.bodyMedium,
                                        color = colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = urlInput,
                                    onValueChange = onUrlChange,
                                    singleLine = true,
                                    textStyle = typography.bodyMedium.copy(color = colorScheme.onSurface),
                                    cursorBrush = SolidColor(colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Uri,
                                        imeAction = ImeAction.Go
                                    ),
                                    keyboardActions = KeyboardActions(onGo = { onSubmit() }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { onFocusChange(it.isFocused) }
                                        .testTag("url_input_field")
                                )
                            }

                            if (isUrlFocused && urlInput.isNotEmpty()) {
                                IconButton(
                                    onClick = onClearUrl,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("nav_clear_url_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.cd_clear_url),
                                        tint = colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else if (!isHomeVisible) {
                                if (!isOfflineLocalPlayer && !isCompactBar) {
                                    IconButton(
                                        onClick = onToggleBookmark,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("nav_bookmark_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isBookmarked) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                            contentDescription = stringResource(
                                                if (isBookmarked) R.string.cd_bookmark_remove else R.string.cd_bookmark_add
                                            ),
                                            tint = if (isBookmarked) colorScheme.primary else colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = onReloadOrStop,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("nav_reload_button")
                                ) {
                                    Icon(
                                        imageVector = if (isLoading) Icons.Filled.Close else Icons.Filled.Refresh,
                                        contentDescription = stringResource(
                                            if (isLoading) R.string.cd_stop else R.string.cd_reload
                                        ),
                                        tint = colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (!isHomeVisible && canGoForward && !isCompactBar) {
                        IconButton(
                            onClick = onForward,
                            modifier = Modifier.testTag("nav_forward_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = stringResource(R.string.cd_forward),
                                tint = colorScheme.onSurface
                            )
                        }
                    }

                    if (isHomeVisible || isOfflineLocalPlayer) {
                        IconButton(
                            onClick = onPickLocalVideo,
                            modifier = Modifier.testTag("nav_offline_video_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VideoLibrary,
                                contentDescription = stringResource(R.string.cd_pick_local_video),
                                tint = if (isOfflineLocalPlayer) colorScheme.tertiary else colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (!isHomeVisible) {
                        if (!isOfflineLocalPlayer && !isCompactBar) {
                            IconButton(
                                onClick = onOpenFavorites,
                                modifier = Modifier.testTag("nav_favorites_action")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Bookmarks,
                                    contentDescription = stringResource(R.string.cd_open_favorites),
                                    tint = colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = onHome,
                            modifier = Modifier.testTag("nav_home_action")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Home,
                                contentDescription = stringResource(R.string.cd_home),
                                tint = colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (!isHomeVisible && isEngineActive) {
                        val isSideA = calMode == AuraCalMode.NEXT || calMode == AuraCalMode.CUSTOM
                        val modeShort = when (calMode) {
                            AuraCalMode.V66 -> "B·v66"
                            AuraCalMode.CURRENT -> "B·Actu"
                            AuraCalMode.NEXT -> "A·Next"
                            AuraCalMode.CUSTOM -> "A·Perso"
                        }
                        val dbText = if (abMatchEnabled) {
                            val sign = if (abGainDb >= 0f) "+" else ""
                            String.format(Locale.FRANCE, "%s%.1f", sign, abGainDb)
                        } else {
                            stringResource(R.string.ab_status_raw)
                        }
                        val pillLabel = if (isCompactBar) {
                            if (isSideA) "A" else "B"
                        } else {
                            "$modeShort · $dbText"
                        }
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = if (isSideA) colorScheme.secondaryContainer else colorScheme.surfaceVariant,
                            border = BorderStroke(
                                1.dp,
                                if (isSideA) colorScheme.secondary.copy(alpha = 0.65f) else colorScheme.primary.copy(alpha = 0.55f)
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .clickable(onClick = onQuickToggleAB)
                                .testTag("top_ab_flip_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = if (isCompactBar) 8.dp else 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(if (isCompactBar) 4.dp else 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.CompareArrows,
                                    contentDescription = stringResource(R.string.cd_ab_quick_toggle),
                                    tint = if (isSideA) colorScheme.secondary else colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = pillLabel,
                                    style = typography.labelSmall,
                                    color = if (isSideA) colorScheme.onSecondaryContainer else colorScheme.onSurface,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    // Live Aura Ciné Studio Pill (min 48dp touch target)
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = if (isEngineActive) colorScheme.primaryContainer else colorScheme.surfaceVariant,
                        border = BorderStroke(
                            1.dp,
                            if (isEngineActive) colorScheme.primary.copy(alpha = 0.65f) else colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .clickable(onClick = onOpenStudio)
                            .testTag("aura_studio_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = if (isCompactBar) 10.dp else 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            !isEngineActive -> colorScheme.onSurfaceVariant
                                            isPlaying -> colorScheme.tertiary
                                            else -> colorScheme.primary
                                        }
                                    )
                            )
                            Icon(
                                imageVector = Icons.Filled.GraphicEq,
                                contentDescription = stringResource(R.string.cd_aura_controls),
                                tint = if (isEngineActive) colorScheme.primary else colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            if (latencyMs != null && isEngineActive && !isHomeVisible && !isCompactBar) {
                                Text(
                                    text = "${latencyMs}ms",
                                    style = typography.labelSmall,
                                    color = colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }

            if (isLoading && !isHomeVisible) {
                LinearProgressIndicator(
                    progress = { (loadProgress / 100f).coerceIn(0.05f, 1f) },
                    color = colorScheme.primary,
                    trackColor = colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            } else {
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(colorScheme.outlineVariant)
                )
            }
        }
    }
}

@Composable
private fun BlockedRedirectBanner(
    redirect: BlockedRedirect,
    onAllow: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.35f)),
        modifier = Modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth()
            .testTag("blocked_redirect_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Shield,
                contentDescription = null,
                tint = colorScheme.tertiary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.redirect_blocked_label),
                    style = typography.labelMedium,
                    color = colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = redirect.host,
                    style = typography.bodySmall,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colorScheme.primaryContainer,
                border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.55f)),
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onAllow)
                    .testTag("redirect_allow_button")
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.redirect_allow_action),
                        style = typography.labelLarge,
                        color = colorScheme.onPrimaryContainer
                    )
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("redirect_dismiss_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.cd_dismiss_redirect),
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

