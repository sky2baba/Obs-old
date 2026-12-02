package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.Settings
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.StreamCaptureManager
import com.example.data.VideoLinkExtractor
import com.example.model.ObsScene
import com.example.model.ObsSource
import com.example.model.SettingsSectionId
import com.example.model.SourceType
import com.example.model.StreamConnectionPhase
import com.example.model.StreamDestination
import com.example.service.BroadcastEventLog
import com.example.service.BroadcastSessionManager
import com.example.ui.components.AddSourceDialog
import com.example.ui.components.BroadcastLogDialog
import com.example.ui.components.ConfigureSourceDialog
import com.example.ui.components.CustomBitrateDialog
import com.example.ui.components.DestinationEditDialog
import com.example.ui.components.DeviceChecklistDialog
import com.example.ui.components.FacebookProducerScreen
import com.example.ui.components.SaveFacebookCredentialsDialog
import com.example.ui.components.InteractiveVideoPickerDialog
import com.example.ui.components.ObsBottomNavBar
import com.example.ui.components.ObsMainTopBar
import com.example.ui.components.ObsRoute
import com.example.ui.components.ObsSettingsTopBar
import com.example.ui.components.OptionPickerDialog
import com.example.ui.components.PermissionsDialog
import com.example.ui.components.QrScannerDialog
import com.example.ui.components.SinglePreviewViewport
import com.example.ui.components.StopConfirmationDialog
import com.example.ui.components.StudioCircularSplashOverlay
import com.example.ui.components.StudioQuickMenuDialog
import com.example.ui.components.TextInputDialog
import com.example.ui.components.WebLoginDialog
import com.example.ui.screens.HomeDashboardContent
import com.example.ui.screens.SettingsContent
import com.example.ui.screens.StreamDestinationScreen
import com.example.ui.theme.LocalObsPalette
import com.example.ui.theme.ObsStudioTheme
import com.example.viewmodel.ObsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val incomingSharedLink = MutableStateFlow<String?>(null)
    private val isInPipModeFlow = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StreamCaptureManager.attachActivity(this)
        handleShareIntent(intent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashScreenView ->
                splashScreenView.remove()
            }
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        setContent {
            val sharedText by incomingSharedLink.collectAsStateWithLifecycle()
            val isInPip by isInPipModeFlow.collectAsStateWithLifecycle()
            ObsStudioApp(
                pendingSharedLink = sharedText,
                onConsumeSharedLink = { incomingSharedLink.value = null },
                isInPipMode = isInPip
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && BroadcastSessionManager.isStreaming.value) {
            runCatching {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipModeFlow.value = isInPictureInPictureMode
    }

    private fun handleShareIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SEND -> {
                if (intent.type == "text/plain") {
                    val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
                    if (!shared.isNullOrEmpty()) {
                        incomingSharedLink.value = shared
                    }
                }
            }
            Intent.ACTION_VIEW -> {
                val dataUri = intent.dataString?.trim()
                if (!dataUri.isNullOrEmpty()) {
                    incomingSharedLink.value = dataUri
                }
            }
        }
    }

    override fun onDestroy() {
        StreamCaptureManager.detachActivity()
        super.onDestroy()
    }
}

private data class PickerRequest(
    val title: String,
    val options: List<String>,
    val current: String,
    val onSelected: (String) -> Unit
)

@Composable
fun ObsStudioApp(
    viewModel: ObsViewModel = viewModel(),
    pendingSharedLink: String? = null,
    onConsumeSharedLink: () -> Unit = {},
    isInPipMode: Boolean = false
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRouteName = backStackEntry?.destination?.route ?: ObsRoute.HOME.route
    val currentRoute = ObsRoute.entries.firstOrNull { it.route == currentRouteName } ?: ObsRoute.HOME

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> {
                    viewModel.setAppForeground(true)
                    viewModel.refreshPermissions()
                    viewModel.refreshEstimatedUploadSpeed()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    viewModel.flushAllStateToDisk()
                }
                Lifecycle.Event.ON_STOP -> {
                    viewModel.setAppForeground(false)
                    viewModel.flushAllStateToDisk()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            viewModel.flushAllStateToDisk()
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    BackHandler(
        enabled = currentRoute == ObsRoute.HOME && state.stats.isStreaming
    ) {
        (context as? android.app.Activity)?.moveTaskToBack(true)
    }

    // Modal dialog states
    var showSplash by remember { mutableStateOf(true) }
    var showAddSceneDialog by remember { mutableStateOf(false) }
    var renameSceneTarget by remember { mutableStateOf<ObsScene?>(null) }
    var renameSourceTarget by remember { mutableStateOf<ObsSource?>(null) }
    var showAddSourceDialog by remember { mutableStateOf(false) }
    var configureSourceTarget by remember { mutableStateOf<ObsSource?>(null) }
    var pendingPickedImageUri by remember { mutableStateOf<String?>(null) }
    var pendingPickedLogoUri by remember { mutableStateOf<String?>(null) }
    var pendingPickedMediaUri by remember { mutableStateOf<String?>(null) }
    var pendingPickedMediaPlaylist by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingPickedAudioPlaylist by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingPickedAnimationVideoUri by remember { mutableStateOf<String?>(null) }
    var activePicker by remember { mutableStateOf<PickerRequest?>(null) }
    var editingDestination by remember { mutableStateOf<StreamDestination?>(null) }
    var showCustomBitrateDialog by remember { mutableStateOf(false) }
    var showPermissionsDialog by remember { mutableStateOf(false) }
    var showQuickMenuDialog by remember { mutableStateOf(false) }
    var showStopConfirmationDialog by remember { mutableStateOf(false) }
    var showDeviceChecklistDialog by remember { mutableStateOf(false) }
    var showBroadcastLogDialog by remember { mutableStateOf(false) }
    var showQrScannerDialog by remember { mutableStateOf(false) }
    var qrTargetIsAdd by remember { mutableStateOf(true) }
    var scannedQrUrlForAdd by remember { mutableStateOf<String?>(null) }
    var scannedQrUrlForConfig by remember { mutableStateOf<String?>(null) }
    var pickVideoElementTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var webLoginTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showFacebookProducer by remember { mutableStateOf(false) }
    var showFacebookCredentialsDialog by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            pendingPickedImageUri = uri.toString()
        }
    }

    val logoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            pendingPickedLogoUri = uri.toString()
        }
    }

    val mediaVideoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            val list = uris.map { it.toString() }
            pendingPickedMediaPlaylist = list
            pendingPickedMediaUri = list.firstOrNull()
        }
    }

    val mediaFileDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            val list = uris.map { it.toString() }
            pendingPickedMediaPlaylist = list
            pendingPickedMediaUri = list.firstOrNull()
        }
    }

    val audioPlaylistPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
            pendingPickedAudioPlaylist = uris.map { it.toString() }
        }
    }

    val animationVideoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            pendingPickedAnimationVideoUri = uri.toString()
        }
    }

    val mediaFolderTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            scope.launch {
                val found = withContext(Dispatchers.IO) {
                    scanMediaTreeUri(context, treeUri)
                }
                if (found.isNotEmpty()) {
                    pendingPickedMediaPlaylist = found
                    pendingPickedMediaUri = found.first()
                } else {
                    snackbarHostState.showSnackbar("No video or audio file found in selected folder")
                }
            }
        }
    }

    val navigateTo: (ObsRoute) -> Unit = { target ->
        if (currentRoute != target) {
            navController.navigate(target.route) {
                popUpTo(ObsRoute.HOME.route) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    // Load incoming ACTION_SEND links directly into active Preview
    LaunchedEffect(pendingSharedLink) {
        if (!pendingSharedLink.isNullOrBlank()) {
            viewModel.handleIncomingSharedLink(pendingSharedLink)
            onConsumeSharedLink()
            navigateTo(ObsRoute.HOME)
        }
    }

    LaunchedEffect(state.stats.lastStatusNotice) {
        val msg = state.stats.lastStatusNotice
        if (msg != null) {
            val isError = msg.contains("error", ignoreCase = true) ||
                msg.contains("failed", ignoreCase = true) ||
                msg.contains("rejected", ignoreCase = true)
            snackbarHostState.showSnackbar(
                message = msg,
                duration = if (isError) SnackbarDuration.Long else SnackbarDuration.Short
            )
            viewModel.clearStatusNotice()
        }
    }

    // Keep all scenes' STREAM_LINK sources pre-warmed in SharedMediaPlayerController so
    // switching scenes during live broadcast is instant with zero reload delay.
    LaunchedEffect(state.scenes, state.selectedSceneId) {
        viewModel.mediaPlayerController.syncAllSceneSources(
            scenes = state.scenes,
            activeSceneId = state.selectedSceneId,
            onTrackCompleted = viewModel::nextMediaTrack
        )
    }

    val handleStartOrStopStreaming: () -> Unit = {
        if (state.stats.isStreaming) {
            if (state.stats.connectionPhase == StreamConnectionPhase.LIVE) {
                showStopConfirmationDialog = true
            } else {
                viewModel.startOrStopStreaming()
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !state.hasNotificationPermission) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            viewModel.startOrStopStreaming()
        }
    }

    @SuppressLint("BatteryLife")
    val requestBatteryExemption: () -> Unit = {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val alreadyIgnored = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        val intent = if (!alreadyIgnored && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    ObsStudioTheme(themeName = state.settings.themeName) {
        val palette = LocalObsPalette.current
        val activity = context as? ComponentActivity
        SideEffect {
            activity?.let { act ->
                act.enableEdgeToEdge(
                    statusBarStyle = if (palette.isLight) {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (palette.isLight) {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    }
                )
                runCatching {
                    val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
                    controller.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    controller.hide(WindowInsetsCompat.Type.statusBars())
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(palette.bgTop, palette.bgBottom)
                    )
                )
                .drawBehind {
                    val topLeftGlowAlpha = if (palette.isLight) 0.10f else 0.20f
                    val rightMidGlowAlpha = if (palette.isLight) 0.08f else 0.14f
                    val bottomGlowAlpha = if (palette.isLight) 0.08f else 0.16f

                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                palette.neonBorder.copy(alpha = topLeftGlowAlpha),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.18f, size.height * 0.12f),
                            radius = size.maxDimension * 0.55f
                        )
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                palette.neonGlow.copy(alpha = rightMidGlowAlpha),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.88f, size.height * 0.42f),
                            radius = size.maxDimension * 0.48f
                        )
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                palette.activeGradientStart.copy(alpha = bottomGlowAlpha),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.35f, size.height * 0.90f),
                            radius = size.maxDimension * 0.50f
                        )
                    )
                }
        ) {
            if (isInPipMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    contentAlignment = androidx.compose.ui.Alignment.Center
                ) {
                    val anySceneHasCamera = state.scenes.any { sc ->
                        sc.isVisible && sc.sources.any { it.type == SourceType.WEBCAM && it.isVisible }
                    }
                    SinglePreviewViewport(
                        previewScene = state.activeScene,
                        isStreaming = state.stats.isStreaming,
                        hasCameraPermission = state.hasCameraPermission,
                        useFrontCamera = state.settings.cameraSelection == "Front Camera",
                        mediaPlayback = state.mediaPlayback,
                        mediaController = viewModel.mediaPlayerController,
                        linkStatuses = state.linkStatuses,
                        anySceneHasCamera = anySceneHasCamera
                    )
                }
            } else {
                Scaffold(
                    containerColor = Color.Transparent,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = {
                        SnackbarHost(hostState = snackbarHostState) { data ->
                            Snackbar(
                                snackbarData = data,
                                shape = RoundedCornerShape(14.dp),
                                containerColor = palette.panelBg.copy(alpha = 0.94f),
                                contentColor = palette.textPrimary,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp)
                                    .border(
                                        width = 1.dp,
                                        color = palette.neonGlow.copy(alpha = 0.45f),
                                        shape = RoundedCornerShape(14.dp)
                                    )
                            )
                        }
                    },
                    topBar = {
                        if (currentRoute == ObsRoute.SETTINGS) {
                            ObsSettingsTopBar(
                                onBackClick = { navigateTo(ObsRoute.HOME) }
                            )
                        } else {
                            ObsMainTopBar(
                                connectionPhase = state.stats.connectionPhase,
                                elapsedSeconds = if (state.stats.isStreaming) state.stats.elapsedStreamSeconds else 0L,
                                bitrateKbps = state.stats.activeBitrateKbps,
                                onMenuClick = { showQuickMenuDialog = true },
                                onStatusPillClick = {
                                    if (currentRoute != ObsRoute.STREAM) {
                                        navigateTo(ObsRoute.STREAM)
                                    } else {
                                        handleStartOrStopStreaming()
                                    }
                                }
                            )
                        }
                    },
                    bottomBar = {
                        ObsBottomNavBar(
                            currentRoute = currentRoute,
                            onNavigate = navigateTo,
                            isStreaming = state.stats.isStreaming
                        )
                    }
                ) { innerPadding ->
                    NavHost(
                        navController = navController,
                        startDestination = ObsRoute.HOME.route,
                        enterTransition = { fadeIn(animationSpec = tween(150)) },
                        exitTransition = { fadeOut(animationSpec = tween(150)) },
                        popEnterTransition = { fadeIn(animationSpec = tween(150)) },
                        popExitTransition = { fadeOut(animationSpec = tween(150)) },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        composable(ObsRoute.HOME.route) {
                            HomeDashboardContent(
                                state = state,
                                mediaController = viewModel.mediaPlayerController,
                                onSelectScene = viewModel::selectScene,
                                onAddSceneClick = { showAddSceneDialog = true },
                                onToggleSceneVisibility = viewModel::toggleSceneVisibility,
                                onToggleSceneAudioSource = viewModel::setSceneAudioSource,
                                onToggleActiveSceneAudioSource = viewModel::toggleActiveSceneAudioSource,
                                onRenameSceneClick = { scene -> renameSceneTarget = scene },
                                onDuplicateScene = viewModel::duplicateScene,
                                onMoveScene = viewModel::moveScene,
                                onSetDefaultScene = { sceneName ->
                                    viewModel.updateSettings { it.copy(defaultSceneName = sceneName) }
                                },
                                onDeleteScene = viewModel::deleteScene,
                                onAddSourceClick = {
                                    pendingPickedImageUri = null
                                    pendingPickedLogoUri = null
                                    pendingPickedMediaUri = null
                                    pendingPickedMediaPlaylist = emptyList()
                                    pendingPickedAudioPlaylist = emptyList()
                                    pendingPickedAnimationVideoUri = null
                                    scannedQrUrlForAdd = null
                                    showAddSourceDialog = true
                                },
                                onToggleSourceVisibility = viewModel::toggleSourceVisibility,
                                onToggleSourceLock = viewModel::toggleSourceLock,
                                onConfigureSourceClick = { source ->
                                    pendingPickedImageUri = null
                                    pendingPickedLogoUri = null
                                    pendingPickedMediaUri = null
                                    pendingPickedMediaPlaylist = emptyList()
                                    pendingPickedAudioPlaylist = emptyList()
                                    pendingPickedAnimationVideoUri = null
                                    scannedQrUrlForConfig = null
                                    configureSourceTarget = source
                                },
                                onRenameSource = { source -> renameSourceTarget = source },
                                onDuplicateSource = viewModel::duplicateSource,
                                onMoveSource = viewModel::moveSource,
                                onDeleteSource = viewModel::deleteSource,
                                onToggleMediaPlayPause = viewModel::toggleMediaPlayPause,
                                onToggleMediaMute = viewModel::toggleMediaMute,
                                onNextMediaTrack = viewModel::nextMediaTrack,
                                onPreviousMediaTrack = viewModel::previousMediaTrack,
                                onSeekMediaTo = viewModel::seekMediaTo,
                                onRetryMedia = viewModel::retryMedia,
                                onRetryLinkSource = viewModel::retryLinkSource,
                                onSignInLinkSource = { src ->
                                    src.activeMediaUri?.let { webLoginTarget = src.id to it }
                                },
                                onOpenInBrowserLinkSource = { src ->
                                    openUrlInBrowser(context, src.activeMediaUri)
                                },
                                onRequestCameraPermission = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                                onUpdateLogoPosition = viewModel::updateLogoPosition,
                                onUpdateWebcamPosition = viewModel::updateWebcamPosition,
                                onUpdateTextPosition = viewModel::updateTextPosition
                            )
                        }

                    composable(ObsRoute.STREAM.route) {
                        StreamDestinationScreen(
                            state = state,
                            onToggleDestinationEnabled = viewModel::toggleDestinationEnabled,
                            onEditDestinationClick = { dest -> editingDestination = dest },
                            onClearDestinationClick = viewModel::clearDestination,
                            onSaveClick = viewModel::saveDestinationsExplicitly,
                            onStartOrStopClick = handleStartOrStopStreaming
                        )
                    }

                    composable(ObsRoute.SETTINGS.route) {
                        SettingsContent(
                            state = state,
                            onBackClick = { navigateTo(ObsRoute.HOME) },
                            onToggleSection = { section: SettingsSectionId ->
                                viewModel.toggleSettingsSection(section)
                            },
                            onUpdateSettings = viewModel::updateSettings,
                            onOpenPicker = { title, options, current, onSelected ->
                                activePicker = PickerRequest(title, options, current, onSelected)
                            },
                            onOpenCustomBitrateDialog = { showCustomBitrateDialog = true },
                            onOpenPermissionsDialog = {
                                viewModel.refreshPermissions()
                                showPermissionsDialog = true
                            },
                            onRequestBatteryOptimizationExemption = requestBatteryExemption,
                            onOpenFacebookProducer = { showFacebookProducer = true },
                            onOpenFacebookCredentials = { showFacebookCredentialsDialog = true },
                            facebookDestinations = state.destinations.filter {
                                it.platform == com.example.model.StreamPlatform.FACEBOOK
                            },
                            onSaveFacebookCredentials = { slotId, rtmpUrl, key ->
                                viewModel.updateDestinationEndpoint(slotId, rtmpUrl, key)
                            },
                            onDeleteFacebookCredentials = { slotId ->
                                viewModel.clearDestination(slotId)
                            },
                            onStatusNotice = { msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        )
                    }
                }
            }
        }
    }

        // Modal Dialogs
        if (showAddSceneDialog) {
            TextInputDialog(
                title = "New Scene",
                label = "Scene Name",
                initialValue = "Scene ${state.scenes.size + 1}",
                confirmText = "Create",
                onDismiss = { showAddSceneDialog = false },
                onConfirm = { name ->
                    viewModel.addScene(name)
                    showAddSceneDialog = false
                }
            )
        }

        renameSceneTarget?.let { target ->
            TextInputDialog(
                title = "Rename Scene",
                label = "Scene Name",
                initialValue = target.name,
                confirmText = "Rename",
                onDismiss = { renameSceneTarget = null },
                onConfirm = { newName ->
                    viewModel.renameScene(target.id, newName)
                    renameSceneTarget = null
                }
            )
        }

        renameSourceTarget?.let { target ->
            TextInputDialog(
                title = "Rename Source",
                label = "Source Name",
                initialValue = target.name,
                confirmText = "Rename",
                onDismiss = { renameSourceTarget = null },
                onConfirm = { newName ->
                    viewModel.renameSource(target.id, newName)
                    renameSourceTarget = null
                }
            )
        }

        if (showAddSourceDialog) {
            AddSourceDialog(
                onDismiss = {
                    pendingPickedImageUri = null
                    pendingPickedLogoUri = null
                    pendingPickedMediaUri = null
                    pendingPickedMediaPlaylist = emptyList()
                    pendingPickedAudioPlaylist = emptyList()
                    pendingPickedAnimationVideoUri = null
                    scannedQrUrlForAdd = null
                    showAddSourceDialog = false
                },
                onPickImageForSource = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onPickLogoForSource = {
                    logoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onPickMediaVideoForSource = {
                    mediaVideoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                    )
                },
                onPickMediaFileForSource = {
                    mediaFileDocumentLauncher.launch(arrayOf("video/*", "audio/*"))
                },
                onPickMediaFolderForSource = {
                    mediaFolderTreeLauncher.launch(null)
                },
                onPickMp3FilesForSource = {
                    audioPlaylistPickerLauncher.launch(arrayOf("audio/*"))
                },
                onPickAnimationVideoForSource = {
                    animationVideoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                    )
                },
                onScanQrClick = {
                    qrTargetIsAdd = true
                    showQrScannerDialog = true
                },
                scannedQrUrl = scannedQrUrlForAdd,
                pendingImageUri = pendingPickedImageUri,
                pendingLogoUri = pendingPickedLogoUri,
                pendingMediaUri = pendingPickedMediaUri,
                pendingMediaPlaylist = pendingPickedMediaPlaylist,
                pendingAudioPlaylist = pendingPickedAudioPlaylist,
                pendingAnimationVideoUri = pendingPickedAnimationVideoUri,
                onAddSource = { draft ->
                    viewModel.addSourceToActiveScene(
                        name = draft.name,
                        type = draft.type,
                        textOverlay = draft.textOverlay,
                        textColorHex = draft.textColorHex,
                        textBgColorHex = draft.textBgColorHex,
                        textBgOpacity = draft.textBgOpacity,
                        textHasShadow = draft.textHasShadow,
                        textAlignment = draft.textAlignment,
                        textFontFamily = draft.textFontFamily,
                        textScrollDirection = draft.textScrollDirection,
                        isTextScrolling = draft.isTextScrolling,
                        scrollSpeed = draft.scrollSpeed,
                        textSizeSp = draft.textSizeSp,
                        textPosX = draft.textPosX,
                        textPosY = draft.textPosY,
                        animationCategory = draft.animationCategory,
                        animationPreset = draft.animationPreset,
                        animationSpeed = draft.animationSpeed,
                        animationBrightness = draft.animationBrightness,
                        animationFullScreen = draft.animationFullScreen,
                        isAnimationPlaying = draft.isAnimationPlaying,
                        imageUri = draft.imageUri,
                        logoUri = draft.logoUri,
                        mediaUri = draft.mediaUri,
                        mediaPlaylist = draft.mediaPlaylist,
                        loopMedia = draft.loopMedia,
                        muteMedia = draft.muteMedia,
                        mediaScaleMode = draft.mediaScaleMode,
                        opacity = draft.opacity,
                        rotationDegrees = draft.rotationDegrees,
                        isMirrored = draft.isMirrored
                    )
                    pendingPickedImageUri = null
                    pendingPickedLogoUri = null
                    pendingPickedMediaUri = null
                    pendingPickedMediaPlaylist = emptyList()
                    pendingPickedAudioPlaylist = emptyList()
                    pendingPickedAnimationVideoUri = null
                    scannedQrUrlForAdd = null
                    showAddSourceDialog = false
                }
            )
        }

        configureSourceTarget?.let { target ->
            val liveSource = state.activeScene.sources.firstOrNull { it.id == target.id } ?: target
            ConfigureSourceDialog(
                source = liveSource,
                linkStatus = state.linkStatuses[liveSource.id],
                pendingImageUri = pendingPickedImageUri,
                pendingLogoUri = pendingPickedLogoUri,
                pendingMediaUri = pendingPickedMediaUri,
                pendingMediaPlaylist = pendingPickedMediaPlaylist,
                pendingAudioPlaylist = pendingPickedAudioPlaylist,
                pendingAnimationVideoUri = pendingPickedAnimationVideoUri,
                scannedQrUrl = scannedQrUrlForConfig,
                onPickImage = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onPickLogo = {
                    logoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onPickMediaVideo = {
                    mediaVideoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                    )
                },
                onPickMediaFile = {
                    mediaFileDocumentLauncher.launch(arrayOf("video/*", "audio/*"))
                },
                onPickMediaFolder = {
                    mediaFolderTreeLauncher.launch(null)
                },
                onPickMp3Files = {
                    audioPlaylistPickerLauncher.launch(arrayOf("audio/*"))
                },
                onPickAnimationVideo = {
                    animationVideoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                    )
                },
                onScanQrClick = {
                    qrTargetIsAdd = false
                    showQrScannerDialog = true
                },
                onPickVideoElement = { url ->
                    pickVideoElementTarget = liveSource.id to url
                },
                onSignInPage = { url ->
                    webLoginTarget = liveSource.id to url
                },
                onRetrySource = {
                    viewModel.retryLinkSource(liveSource.id)
                },
                onOpenInBrowser = { url ->
                    openUrlInBrowser(context, url)
                },
                onToggleMediaPlayPause = { viewModel.toggleMediaPlayPause(liveSource.id) },
                onNextMediaTrack = { viewModel.nextMediaTrack(liveSource.id) },
                onPreviousMediaTrack = { viewModel.previousMediaTrack(liveSource.id) },
                onSetAnimationPlayState = { playing, stopAndReset ->
                    viewModel.setAnimationPlayState(liveSource.id, playing, stopAndReset)
                },
                onDismiss = {
                    pendingPickedImageUri = null
                    pendingPickedLogoUri = null
                    pendingPickedMediaUri = null
                    pendingPickedMediaPlaylist = emptyList()
                    pendingPickedAudioPlaylist = emptyList()
                    pendingPickedAnimationVideoUri = null
                    scannedQrUrlForConfig = null
                    configureSourceTarget = null
                },
                onSave = { updated ->
                    viewModel.updateSource(
                        sourceId = liveSource.id,
                        name = updated.name,
                        textOverlay = updated.textOverlay,
                        textColorHex = updated.textColorHex,
                        textBgColorHex = updated.textBgColorHex,
                        textBgOpacity = updated.textBgOpacity,
                        textHasShadow = updated.textHasShadow,
                        textAlignment = updated.textAlignment,
                        textFontFamily = updated.textFontFamily,
                        textScrollDirection = updated.textScrollDirection,
                        isTextScrolling = updated.isTextScrolling,
                        scrollSpeed = updated.scrollSpeed,
                        textSizeSp = updated.textSizeSp,
                        textPosX = updated.textPosX,
                        textPosY = updated.textPosY,
                        animationCategory = updated.animationCategory,
                        animationPreset = updated.animationPreset,
                        animationSpeed = updated.animationSpeed,
                        animationBrightness = updated.animationBrightness,
                        animationFullScreen = updated.animationFullScreen,
                        isAnimationPlaying = updated.isAnimationPlaying,
                        imageUri = updated.imageUri,
                        logoUri = updated.logoUri,
                        mediaUri = updated.mediaUri,
                        mediaPlaylist = updated.mediaPlaylist,
                        loopMedia = updated.loopMedia,
                        muteMedia = updated.muteMedia,
                        useFrontCamera = updated.useFrontCamera,
                        mediaScaleMode = updated.mediaScaleMode,
                        opacity = updated.opacity,
                        rotationDegrees = updated.rotationDegrees,
                        logoPosX = updated.logoPosX,
                        logoPosY = updated.logoPosY,
                        logoSizeDp = updated.logoSizeDp,
                        webcamPosX = updated.webcamPosX,
                        webcamPosY = updated.webcamPosY,
                        webcamWidthPercent = updated.webcamWidthPercent,
                        isWebcamFullScreen = updated.isWebcamFullScreen,
                        isMirrored = updated.isMirrored,
                        cropLeft = updated.cropLeft,
                        cropTop = updated.cropTop,
                        cropRight = updated.cropRight,
                        cropBottom = updated.cropBottom,
                        zoomScale = updated.zoomScale
                    )
                    pendingPickedImageUri = null
                    pendingPickedLogoUri = null
                    pendingPickedMediaUri = null
                    pendingPickedMediaPlaylist = emptyList()
                    pendingPickedAudioPlaylist = emptyList()
                    pendingPickedAnimationVideoUri = null
                    scannedQrUrlForConfig = null
                    configureSourceTarget = null
                }
            )
        }

        activePicker?.let { picker ->
            OptionPickerDialog(
                title = picker.title,
                options = picker.options,
                selectedOption = picker.current,
                onDismiss = { activePicker = null },
                onSelect = { selected ->
                    picker.onSelected(selected)
                    activePicker = null
                }
            )
        }

        editingDestination?.let { dest ->
            DestinationEditDialog(
                destination = dest,
                onDismiss = { editingDestination = null },
                onSave = { rtmpUrl, streamKey ->
                    viewModel.updateDestinationEndpoint(dest.id, rtmpUrl, streamKey)
                    editingDestination = null
                }
            )
        }

        if (showCustomBitrateDialog) {
            CustomBitrateDialog(
                currentBitrateKbps = state.settings.bitrateKbps,
                onDismiss = { showCustomBitrateDialog = false },
                onSave = { kbps ->
                    viewModel.updateSettings { it.copy(bitrateKbps = kbps) }
                    showCustomBitrateDialog = false
                }
            )
        }

        if (showPermissionsDialog) {
            PermissionsDialog(
                hasCamera = state.hasCameraPermission,
                hasMic = state.hasMicPermission,
                hasNotifications = state.hasNotificationPermission,
                onRequestCamera = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                onRequestMic = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                onRequestNotifications = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                onDismiss = { showPermissionsDialog = false }
            )
        }

        if (showQuickMenuDialog) {
            StudioQuickMenuDialog(
                stats = state.stats,
                onResetScenes = viewModel::resetDefaultScenes,
                onOpenPermissions = {
                    viewModel.refreshPermissions()
                    showPermissionsDialog = true
                },
                onOpenSettings = { navigateTo(ObsRoute.SETTINGS) },
                onOpenChecklist = { showDeviceChecklistDialog = true },
                onOpenLog = { showBroadcastLogDialog = true },
                onDismiss = { showQuickMenuDialog = false }
            )
        }

        if (showStopConfirmationDialog) {
            StopConfirmationDialog(
                onConfirmStop = {
                    showStopConfirmationDialog = false
                    viewModel.startOrStopStreaming()
                },
                onDismiss = { showStopConfirmationDialog = false }
            )
        }

        if (showDeviceChecklistDialog) {
            DeviceChecklistDialog(
                onOpenBatteryExemption = requestBatteryExemption,
                onDismiss = { showDeviceChecklistDialog = false }
            )
        }

        if (showBroadcastLogDialog) {
            val logEntries by BroadcastEventLog.logs.collectAsStateWithLifecycle()
            BroadcastLogDialog(
                logs = logEntries,
                onDismiss = { showBroadcastLogDialog = false }
            )
        }

        if (showQrScannerDialog) {
            QrScannerDialog(
                hasCameraPermission = state.hasCameraPermission,
                onRequestCameraPermission = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                onQrUrlScanned = { url ->
                    if (qrTargetIsAdd) {
                        scannedQrUrlForAdd = url
                    } else {
                        scannedQrUrlForConfig = url
                    }
                    showQrScannerDialog = false
                },
                onDismiss = { showQrScannerDialog = false }
            )
        }

        pickVideoElementTarget?.let { (sourceId, url) ->
            InteractiveVideoPickerDialog(
                url = url,
                onElementPicked = { selector, iframePath ->
                    viewModel.updateSource(
                        sourceId = sourceId,
                        savedElementSelector = selector,
                        savedIframePath = iframePath
                    )
                    pickVideoElementTarget = null
                },
                onDismiss = { pickVideoElementTarget = null }
            )
        }

        webLoginTarget?.let { (sourceId, url) ->
            WebLoginDialog(
                url = url,
                onDoneReload = {
                    viewModel.retryLinkSource(sourceId)
                    webLoginTarget = null
                },
                onDismiss = { webLoginTarget = null }
            )
        }

        if (showFacebookProducer) {
            FacebookProducerScreen(
                facebookDestinations = state.destinations.filter {
                    it.platform == com.example.model.StreamPlatform.FACEBOOK
                },
                onSaveCredentials = { slotId, rtmpUrl, streamKey ->
                    viewModel.updateDestinationEndpoint(slotId, rtmpUrl, streamKey)
                },
                onDeleteCredentials = { slotId ->
                    viewModel.clearDestination(slotId)
                },
                onClose = { showFacebookProducer = false }
            )
        }

        if (showFacebookCredentialsDialog) {
            SaveFacebookCredentialsDialog(
                facebookDestinations = state.destinations.filter {
                    it.platform == com.example.model.StreamPlatform.FACEBOOK
                },
                onSave = { slotId, rtmpUrl, streamKey ->
                    viewModel.updateDestinationEndpoint(slotId, rtmpUrl, streamKey)
                },
                onDelete = { slotId ->
                    viewModel.clearDestination(slotId)
                },
                onDismiss = { showFacebookCredentialsDialog = false }
            )
        }

        if (showSplash) {
            StudioCircularSplashOverlay(
                onFinished = { showSplash = false }
            )
        }
    }
}

private fun openUrlInBrowser(context: Context, rawUrl: String?) {
    val clean = rawUrl?.trim().orEmpty()
    if (!VideoLinkExtractor.isSafeUrl(clean)) return
    runCatching {
        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(viewIntent)
    }
}

private fun scanMediaTreeUri(context: Context, treeUri: Uri): List<String> {
    val resolver = context.contentResolver
    val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return emptyList()
    val collected = mutableListOf<Pair<String, String>>()
    val queue = ArrayDeque<String>()
    queue.add(rootDocId)

    val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE
    )

    while (queue.isNotEmpty() && collected.size < 200) {
        val parentId = queue.removeFirst()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        runCatching {
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext() && collected.size < 200) {
                    val docId = cursor.getString(idIdx) ?: continue
                    val name = cursor.getString(nameIdx) ?: docId
                    val mime = cursor.getString(mimeIdx) ?: ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        queue.add(docId)
                    } else if (mime.startsWith("video/") || mime.startsWith("audio/") ||
                        name.endsWith(".mp4", true) || name.endsWith(".mkv", true) ||
                        name.endsWith(".webm", true) || name.endsWith(".mp3", true) ||
                        name.endsWith(".wav", true) || name.endsWith(".m4a", true)
                    ) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        collected.add(name.lowercase() to docUri.toString())
                    }
                }
            }
        }
    }
    return collected.sortedBy { it.first }.map { it.second }
}
