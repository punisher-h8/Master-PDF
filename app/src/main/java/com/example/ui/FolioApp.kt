package com.example.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Construction
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.audio.PdfReadAloudManager
import com.example.audio.UiSoundFeedbackEngine
import com.example.audio.UiSoundType
import com.example.cloud.CloudDocuments
import com.example.cloud.CloudPdfProject
import com.example.cloud.CloudSyncRepository
import com.example.cloud.FirestoreProjectStore
import com.example.cloud.authStateFlow
import com.example.cloud.signOutFromGoogle
import com.example.data.AppLanguage
import com.example.data.AppPreferencesRepository
import com.example.data.AppearanceSettings
import com.example.data.FolioDatabase
import com.example.data.PdfDocumentEntity
import com.example.data.PdfRepository
import com.example.ui.components.LocalUiSoundEngine
import com.example.ui.components.TapEffectsOverlayHost
import com.example.ui.components.editorialAmbientBackground
import com.example.ui.i18n.AppStrings
import com.example.ui.i18n.LocalAppStrings
import com.example.printing.printPdfDocument
import com.example.drive.DriveAccount
import com.example.drive.DriveBackupScheduler
import com.example.drive.UploadSessions
import com.example.sync.PcSyncScheduler
import com.example.ui.screens.AiAssistantScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BatchToolsScreen
import com.example.ui.screens.BookmarksScreen
import com.example.security.isBiometricLockAvailable
import com.example.ui.screens.AppLockScreen
import com.example.ui.screens.CompressAndProtectScreen
import com.example.ui.screens.FormFillScreen
import com.example.ui.screens.CreateTextPdfScreen
import com.example.ui.screens.DocumentScannerScreen
import com.example.ui.screens.ImagesToPdfScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.MergePdfScreen
import com.example.ui.screens.NUpPdfScreen
import com.example.ui.screens.PageEditorScreen
import com.example.ui.screens.DriveBackupSection
import com.example.ui.screens.DriveConsentHost
import com.example.ui.screens.DriveMessageAnnouncer
import com.example.ui.screens.PcLinkScreen
import com.example.ui.screens.PdfCompareScreen
import com.example.ui.screens.PdfReaderScreen
import com.example.ui.screens.PdfToImagesScreen
import com.example.ui.screens.QuickCameraScreen
import com.example.ui.screens.SettingsAndCloudScreen
import com.example.ui.screens.SignatureStampScreen
import com.example.ui.screens.SplitPdfScreen
import com.example.ui.screens.StudioHubScreen
import com.example.ui.screens.StudyToolsScreen
import com.example.ui.screens.WatermarkPdfScreen
import com.example.ui.theme.MasterPdfTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

object FolioRoutes {
    const val LIBRARY = "library"
    const val STUDIO = "studio"
    const val CAMERA_TAB = "camera_tab"
    const val SCANNER_TAB = "scanner_tab"
    const val SCANNER_PUSH = "scanner_push"
    const val BOOKMARKS = "bookmarks"
    const val SETTINGS = "settings"
    const val PC_LINK = "pc_link"
    const val COMPOSE_PDF = "compose_pdf"
    const val IMAGES_PDF = "images_pdf"
    const val MERGE_PDF = "merge_pdf"
    const val SPLIT_PDF = "split_pdf?docId={docId}"
    const val ORGANIZE_PDF = "organize_pdf?docId={docId}"
    const val WATERMARK_PDF = "watermark_pdf?docId={docId}"
    const val PDF_TO_IMAGES = "pdf_to_images?docId={docId}"
    const val N_UP_PDF = "n_up_pdf?docId={docId}"
    const val AI_ASSISTANT = "ai_assistant?docId={docId}"
    const val SIGNATURE = "signature?docId={docId}"
    const val COMPRESS_PROTECT = "compress_protect?docId={docId}"
    const val BATCH_TOOLS = "batch_tools"
    const val FORM_FILL = "form_fill?docId={docId}"
    const val STUDY_STUDIO = "study_studio?docId={docId}"
    const val COMPARE_PDF = "compare_pdf"
    const val AUTH = "auth"
    const val READER = "reader/{docId}?page={page}"

    fun reader(docId: Long, page: Int? = null): String {
        return if (page != null) "reader/$docId?page=$page" else "reader/$docId?page=-1"
    }

    fun split(docId: Long? = null): String {
        return if (docId != null) "split_pdf?docId=$docId" else "split_pdf?docId=-1"
    }

    fun organize(docId: Long? = null): String {
        return if (docId != null) "organize_pdf?docId=$docId" else "organize_pdf?docId=-1"
    }

    fun watermark(docId: Long? = null): String {
        return if (docId != null) "watermark_pdf?docId=$docId" else "watermark_pdf?docId=-1"
    }

    fun pdfToImages(docId: Long? = null): String {
        return if (docId != null) "pdf_to_images?docId=$docId" else "pdf_to_images?docId=-1"
    }

    fun nUp(docId: Long? = null): String {
        return if (docId != null) "n_up_pdf?docId=$docId" else "n_up_pdf?docId=-1"
    }

    fun aiAssistant(docId: Long? = null): String {
        return if (docId != null) "ai_assistant?docId=$docId" else "ai_assistant?docId=-1"
    }

    fun signature(docId: Long? = null): String {
        return if (docId != null) "signature?docId=$docId" else "signature?docId=-1"
    }

    fun compressProtect(docId: Long? = null): String {
        return if (docId != null) "compress_protect?docId=$docId" else "compress_protect?docId=-1"
    }

    fun formFill(docId: Long? = null): String {
        return if (docId != null) "form_fill?docId=$docId" else "form_fill?docId=-1"
    }

    fun studyStudio(docId: Long? = null): String {
        return if (docId != null) "study_studio?docId=$docId" else "study_studio?docId=-1"
    }
}

private data class TopLevelDestination(
    val route: String,
    val labelOf: (AppStrings) -> String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val TOP_LEVEL_DESTINATIONS = listOf(
    TopLevelDestination(
        route = FolioRoutes.LIBRARY,
        labelOf = { it.navLibrary },
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home,
        testTag = "nav_tab_library"
    ),
    TopLevelDestination(
        route = FolioRoutes.STUDIO,
        labelOf = { it.navStudio },
        selectedIcon = Icons.Filled.Construction,
        unselectedIcon = Icons.Outlined.Construction,
        testTag = "nav_tab_studio"
    ),
    TopLevelDestination(
        route = FolioRoutes.CAMERA_TAB,
        labelOf = { it.navCamera },
        selectedIcon = Icons.Filled.PhotoCamera,
        unselectedIcon = Icons.Outlined.PhotoCamera,
        testTag = "nav_tab_camera"
    ),
    TopLevelDestination(
        route = FolioRoutes.SCANNER_TAB,
        labelOf = { it.navScanner },
        selectedIcon = Icons.Filled.DocumentScanner,
        unselectedIcon = Icons.Outlined.DocumentScanner,
        testTag = "nav_tab_scanner"
    ),
    TopLevelDestination(
        route = FolioRoutes.SETTINGS,
        labelOf = { it.navProfile },
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_tab_settings"
    )
)

@Composable
fun MasterPdfRoot(
    pdfRepository: PdfRepository,
    preferencesRepository: AppPreferencesRepository,
    incomingPdfUri: Uri?,
    onIncomingUriHandled: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val cloudRepository = remember(context.applicationContext) {
        CloudSyncRepository(context.applicationContext)
    }
    val cloudDocuments = remember(cloudRepository) {
        val database = FolioDatabase.getInstance(context.applicationContext)
        CloudDocuments(
            pdfRepository, database.pdfDao(), database.driveBackupDao(), preferencesRepository,
            FirestoreProjectStore(cloudRepository)
        )
    }

    val appearanceSettings by preferencesRepository.settingsFlow
        .collectAsStateWithLifecycle(initialValue = AppearanceSettings())

    val currentUser by Firebase.auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

    val isBiometricAvailable = remember(context) { isBiometricLockAvailable(context.applicationContext) }
    val lockEnabled = appearanceSettings.biometricLockEnabled && isBiometricAvailable
    var isUnlocked by rememberSaveable { mutableStateOf(true) }
    var hasAppliedInitialLock by rememberSaveable { mutableStateOf(false) }

    // Once at startup. It does nothing unless a PC is linked.
    LaunchedEffect(Unit) {
        PcSyncScheduler.ensurePeriodic(context.applicationContext)
        DriveBackupScheduler.cancelOldUploads(context.applicationContext)
    }

    // At the start and whenever the user changes. Only a user who has the backup on gets one.
    var backupUser by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(currentUser?.uid) {
        val uid = currentUser?.uid
        if (backupUser != null && backupUser != uid) stopDriveBackup(context)
        backupUser = uid
        if (uid != null) {
            DriveBackupScheduler.ensureDaily(context.applicationContext)
            DriveBackupScheduler.requestSoon(context.applicationContext)
        }
    }

    LaunchedEffect(lockEnabled) {
        if (!hasAppliedInitialLock) {
            hasAppliedInitialLock = true
            if (lockEnabled) isUnlocked = false
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, lockEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && lockEnabled) {
                isUnlocked = false
                PcLinkWork.shared.appLocked()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    MasterPdfTheme(settings = appearanceSettings) {
        DriveConsentHost(DriveBackupWork.shared)
        if (lockEnabled && !isUnlocked) {
            AppLockScreen(onUnlocked = { isUnlocked = true })
        } else {
            val user = currentUser
            val sessionKey = user?.uid ?: "guest_local"

            key(sessionKey) {
                val vm: FolioViewModel = viewModel(
                    key = sessionKey,
                    factory = FolioViewModelFactory(
                        repository = pdfRepository,
                        cloudRepository = cloudRepository,
                        preferencesRepository = preferencesRepository,
                        cloudDocuments = cloudDocuments,
                        currentUserId = user?.uid,
                        userDisplayName = user?.displayName?.takeIf { it.isNotBlank() }
                            ?: user?.email?.substringBefore("@"),
                        userEmail = user?.email
                    )
                )

                val aiVm: AiAssistantViewModel = viewModel(
                    key = "ai_$sessionKey",
                    factory = AiAssistantViewModelFactory(context.applicationContext)
                )

                val studyVm: StudyToolsViewModel = viewModel(
                    key = "study_$sessionKey",
                    factory = StudyToolsViewModelFactory(context.applicationContext)
                )

                val driveVm: DriveBackupViewModel? = user?.let {
                    viewModel(
                        key = "drive_$sessionKey",
                        factory = DriveBackupViewModel.Factory(
                            context, DriveAccount(it.uid, it.email.orEmpty()), pdfRepository, vm.cloudProjects
                        )
                    )
                }

                FolioApp(
                    viewModel = vm,
                    driveViewModel = driveVm,
                    aiViewModel = aiVm,
                    studyViewModel = studyVm,
                    incomingPdfUri = incomingPdfUri,
                    onIncomingUriHandled = onIncomingUriHandled,
                    isBiometricAvailable = isBiometricAvailable,
                    onSignOut = {
                        stopDriveBackup(context)
                        signOutFromGoogle(
                            credentialManager = credentialManager,
                            scope = scope
                        )
                    }
                )
            }
        }
    }
}

/** Another user must not get anything of the one who signs out. */
private fun stopDriveBackup(context: Context) {
    DriveBackupScheduler.cancelAll(context.applicationContext)
    DriveBackupWork.shared.stop()
    UploadSessions.shared.clear()
}

@Composable
fun FolioApp(
    viewModel: FolioViewModel,
    /** Null for guests. */
    driveViewModel: DriveBackupViewModel?,
    aiViewModel: AiAssistantViewModel,
    studyViewModel: StudyToolsViewModel,
    incomingPdfUri: Uri?,
    onIncomingUriHandled: () -> Unit,
    isBiometricAvailable: Boolean,
    onSignOut: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val view = LocalView.current
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val soundEngine = remember(context.applicationContext) {
        UiSoundFeedbackEngine(context.applicationContext)
    }
    DisposableEffect(soundEngine) {
        onDispose { soundEngine.release() }
    }

    val readAloudManager = remember(context.applicationContext) {
        PdfReadAloudManager(context.applicationContext)
    }
    DisposableEffect(readAloudManager) {
        onDispose { readAloudManager.shutdown() }
    }
    val readAloudState by readAloudManager.state.collectAsStateWithLifecycle()

    val appearanceSettings by viewModel.appearanceSettings.collectAsStateWithLifecycle()
    LaunchedEffect(
        appearanceSettings.soundEffectsEnabled,
        appearanceSettings.hapticFeedbackEnabled,
        appearanceSettings.touchEffectsEnabled
    ) {
        soundEngine.soundEnabled = appearanceSettings.soundEffectsEnabled
        soundEngine.hapticEnabled = appearanceSettings.hapticFeedbackEnabled
        soundEngine.visualEffectsEnabled = appearanceSettings.touchEffectsEnabled
    }

    val libraryState by viewModel.libraryUiState.collectAsStateWithLifecycle()
    val allDocuments by viewModel.allDocuments.collectAsStateWithLifecycle()
    val savedSignatures by viewModel.savedSignatures.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val cloudProjectsState by viewModel.cloudProjectsState.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val aiUiState by aiViewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(appearanceSettings.geminiApiKey) {
        aiViewModel.geminiApiKey = appearanceSettings.geminiApiKey
    }
    val studyUiState by studyViewModel.uiState.collectAsStateWithLifecycle()

    var pendingExportDoc by remember { mutableStateOf<PdfDocumentEntity?>(null) }
    var draftToEdit by remember { mutableStateOf<CloudPdfProject?>(null) }
    var pendingUnlockDoc by remember { mutableStateOf<PdfDocumentEntity?>(null) }

    val driveState = driveViewModel?.state?.collectAsStateWithLifecycle()?.value
    DriveMessageAnnouncer(
        message = driveState?.message,
        announced = driveState?.messageAnnounced == true,
        show = { snackbarHostState.showSnackbar(it) },
        onAnnounced = { driveViewModel?.messageAnnounced() }
    )

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let { msg ->
            soundEngine.trigger(UiSoundType.SUCCESS, view, forcePriority = true)
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    LaunchedEffect(incomingPdfUri) {
        incomingPdfUri?.let { uri ->
            onIncomingUriHandled()
            viewModel.importExternalPdf(uri) { docId ->
                navController.navigate(FolioRoutes.reader(docId))
            }
        }
    }

    val openPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importExternalPdf(uri) { docId ->
                navController.navigate(FolioRoutes.reader(docId))
            }
        }
    }

    val importWordLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val fileTitle = com.example.pdf.PdfEngine.queryDisplayName(context, uri)
                .removeSuffix(".docx")
                .removeSuffix(".DOCX")
                .ifBlank { "Imported Document" }
            viewModel.importWordDocument(uri, fileTitle) { docId ->
                navController.navigate(FolioRoutes.reader(docId))
            }
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { destUri ->
        val doc = pendingExportDoc
        pendingExportDoc = null
        if (destUri != null && doc != null) {
            viewModel.saveDocumentCopyToUri(doc, destUri)
        }
    }

    val shareDocument: (PdfDocumentEntity) -> Unit = { doc ->
        scope.launch {
            val uri = viewModel.getShareUri(doc)
            if (uri != null) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, doc.title)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(shareIntent, "${strings.share} ${doc.title}"))
            } else {
                viewModel.showMessage(if (appearanceSettings.language == AppLanguage.AR) "تعذّر تجهيز الملف للمشاركة." else "Unable to prepare PDF for sharing.")
            }
        }
    }

    val saveScanImages: (String, List<com.example.data.ScannedPageItem>, (String) -> Unit) -> Unit = { title, pages, onMessage ->
        viewModel.saveScanImagesToGallery(title, pages) { count ->
            onMessage(
                if (count > 0) strings.scanGallerySaved(count) else strings.scanNothingToExport()
            )
        }
    }

    val shareScan: (String, List<com.example.data.ScannedPageItem>, com.example.data.ScanOutputFormat, com.example.data.PageSizePreset, (String) -> Unit) -> Unit =
        { title, pages, format, size, onMessage ->
            viewModel.shareScan(title, pages, format, size, onReady = { share ->
                val shareIntent = if (share.uris.size == 1) {
                    Intent(Intent.ACTION_SEND).apply {
                        putExtra(Intent.EXTRA_STREAM, share.uris.first())
                    }
                } else {
                    Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(share.uris))
                    }
                }
                shareIntent.apply {
                    type = share.mimeType
                    putExtra(Intent.EXTRA_SUBJECT, title)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(shareIntent, "${strings.share} $title"))
            }, onError = { onMessage(strings.scanShareFailed()) })
        }

    val exportCopy: (PdfDocumentEntity) -> Unit = { doc ->
        pendingExportDoc = doc
        createDocumentLauncher.launch("${doc.title}.pdf")
    }

    val printDocument: (PdfDocumentEntity) -> Unit = { doc ->
        printPdfDocument(context, doc)
    }

    val exportToWord: (PdfDocumentEntity) -> Unit = { doc ->
        viewModel.exportToWord(doc) { uri ->
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, doc.title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "${strings.exportToWordAction} ${doc.title}"))
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // A message about the backup ends with the visit to the settings. The app lock does not count as leaving.
    var visitedSettings by remember { mutableStateOf(false) }
    LaunchedEffect(currentRoute) {
        if (currentRoute == FolioRoutes.SETTINGS) {
            visitedSettings = true
        } else if (currentRoute != null && visitedSettings) {
            visitedSettings = false
            driveViewModel?.messageSeen()
        }
    }

    // A locked document asks for its password first, from wherever it is opened.
    val openDocument: (PdfDocumentEntity) -> Unit = { doc ->
        if (doc.isLocked) pendingUnlockDoc = doc else navController.navigate(FolioRoutes.reader(doc.id))
    }
    val showTopLevelChrome = currentRoute in TOP_LEVEL_DESTINATIONS.map { it.route }

    CompositionLocalProvider(LocalUiSoundEngine provides soundEngine) {
    TapEffectsOverlayHost(
        visualEffectsEnabled = appearanceSettings.touchEffectsEnabled,
        soundEngine = soundEngine
    ) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .editorialAmbientBackground()
    ) {
        val useNavRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (showTopLevelChrome && useNavRail) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                ) {
                    TOP_LEVEL_DESTINATIONS.forEach { dest ->
                        val selected = currentRoute == dest.route
                        val label = dest.labelOf(strings)
                        NavigationRailItem(
                            selected = selected,
                            onClick = {
                                soundEngine.trigger(UiSoundType.NAV, view, forcePriority = true)
                                if (!selected) {
                                    navController.navigate(dest.route) {
                                        popUpTo(FolioRoutes.LIBRARY) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                    contentDescription = label
                                )
                            },
                            label = { Text(label, maxLines = 1) },
                            modifier = Modifier.testTag(dest.testTag)
                        )
                    }
                }
            }

            Scaffold(
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    if (showTopLevelChrome && !useNavRail) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            tonalElevation = 8.dp,
                            shadowElevation = 10.dp,
                            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NavigationBar(
                                containerColor = Color.Transparent,
                                tonalElevation = 0.dp,
                                modifier = Modifier.navigationBarsPadding()
                            ) {
                                TOP_LEVEL_DESTINATIONS.forEach { dest ->
                                    val selected = currentRoute == dest.route
                                    val label = dest.labelOf(strings)
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = {
                                            soundEngine.trigger(UiSoundType.NAV, view, forcePriority = true)
                                            if (!selected) {
                                                navController.navigate(dest.route) {
                                                    popUpTo(FolioRoutes.LIBRARY) { saveState = true }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            }
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                contentDescription = label
                                            )
                                        },
                                        label = { Text(label, maxLines = 1) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                        ),
                                        modifier = Modifier.testTag(dest.testTag)
                                    )
                                }
                            }
                        }
                    }
                },
                floatingActionButton = {
                    if (currentRoute == FolioRoutes.LIBRARY) {
                        ExtendedFloatingActionButton(
                            onClick = {
                                soundEngine.trigger(UiSoundType.NAV, view, forcePriority = true)
                                openPdfLauncher.launch(arrayOf("application/pdf"))
                            },
                            icon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                            text = { Text(strings.openPdf) },
                            shape = RoundedCornerShape(18.dp),
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.testTag("fab_open_pdf")
                        )
                    }
                },
                modifier = Modifier.weight(1f)
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = FolioRoutes.LIBRARY,
                        enterTransition = {
                            fadeIn(animationSpec = tween(220)) + scaleIn(
                                initialScale = 0.97f,
                                animationSpec = tween(220)
                            )
                        },
                        exitTransition = { fadeOut(animationSpec = tween(170)) },
                        popEnterTransition = {
                            fadeIn(animationSpec = tween(200)) + scaleIn(
                                initialScale = 0.985f,
                                animationSpec = tween(200)
                            )
                        },
                        popExitTransition = { fadeOut(animationSpec = tween(160)) }
                    ) {
                        composable(FolioRoutes.LIBRARY) {
                            LibraryScreen(
                                uiState = libraryState,
                                isSignedIn = viewModel.isSignedIn,
                                backedUpDocuments = driveState?.backedUpDocuments.orEmpty(),
                                bookmarkCount = bookmarks.size,
                                onOpenBookmarks = {
                                    navController.navigate(FolioRoutes.BOOKMARKS)
                                },
                                onOpenAccount = {
                                    if (viewModel.isSignedIn) {
                                        navController.navigate(FolioRoutes.SETTINGS) {
                                            popUpTo(FolioRoutes.LIBRARY) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    } else {
                                        navController.navigate(FolioRoutes.AUTH)
                                    }
                                },
                                onSearchQueryChange = viewModel::updateSearchQuery,
                                onFilterSelected = viewModel::selectFilter,
                                onSelectFolder = viewModel::selectFolder,
                                onCreateFolder = viewModel::createFolder,
                                onDeleteFolder = viewModel::deleteFolder,
                                onUpdateFolderAndTags = viewModel::updateDocumentFolderAndTags,
                                onToggleLayout = viewModel::toggleLayoutMode,
                                onOpenDevicePdf = { openPdfLauncher.launch(arrayOf("application/pdf")) },
                                onQuickCreateTextPdf = {
                                    draftToEdit = null
                                    navController.navigate(FolioRoutes.COMPOSE_PDF)
                                },
                                onQuickScanDocument = {
                                    navController.navigate(FolioRoutes.SCANNER_PUSH)
                                },
                                onOpenAiAssistant = {
                                    navController.navigate(FolioRoutes.aiAssistant())
                                },
                                onDocumentClick = openDocument,
                                onToggleFavorite = viewModel::toggleFavorite,
                                onAskAiDocument = { doc ->
                                    navController.navigate(FolioRoutes.aiAssistant(doc.id))
                                },
                                onStudyDocument = { doc ->
                                    navController.navigate(FolioRoutes.studyStudio(doc.id))
                                },
                                onSignDocument = { doc ->
                                    navController.navigate(FolioRoutes.signature(doc.id))
                                },
                                onCompressProtectDocument = { doc ->
                                    navController.navigate(FolioRoutes.compressProtect(doc.id))
                                },
                                onShareDocument = shareDocument,
                                onExportCopy = exportCopy,
                                onOrganizePages = { doc ->
                                    navController.navigate(FolioRoutes.organize(doc.id))
                                },
                                onWatermarkDocument = { doc ->
                                    navController.navigate(FolioRoutes.watermark(doc.id))
                                },
                                onConvertToImages = { doc ->
                                    navController.navigate(FolioRoutes.pdfToImages(doc.id))
                                },
                                onExtractPages = { doc ->
                                    navController.navigate(FolioRoutes.split(doc.id))
                                },
                                onRenameDocument = viewModel::renameDocument,
                                onDeleteDocument = viewModel::deleteDocument,
                                onSetDocumentReminder = viewModel::setDocumentReminder,
                                modifier = Modifier.statusBarsPadding()
                            )
                        }

                        composable(FolioRoutes.STUDIO) {
                            StudioHubScreen(
                                documentCount = allDocuments.size,
                                bookmarkCount = bookmarks.size,
                                onOpenBookmarks = { navController.navigate(FolioRoutes.BOOKMARKS) },
                                onOpenAiAssistant = { navController.navigate(FolioRoutes.aiAssistant()) },
                                onOpenStudyStudio = { navController.navigate(FolioRoutes.studyStudio()) },
                                onOpenSignature = { navController.navigate(FolioRoutes.signature()) },
                                onOpenCompressProtect = { navController.navigate(FolioRoutes.compressProtect()) },
                                onOpenBatchTools = { navController.navigate(FolioRoutes.BATCH_TOOLS) },
                                onOpenFillForm = { navController.navigate(FolioRoutes.formFill()) },
                                onOpenScanner = { navController.navigate(FolioRoutes.SCANNER_PUSH) },
                                onOpenDevicePdf = { openPdfLauncher.launch(arrayOf("application/pdf")) },
                                onOpenTextComposer = {
                                    draftToEdit = null
                                    navController.navigate(FolioRoutes.COMPOSE_PDF)
                                },
                                onOpenPageOrganizer = { navController.navigate(FolioRoutes.organize()) },
                                onOpenWatermark = { navController.navigate(FolioRoutes.watermark()) },
                                onOpenPdfToImages = { navController.navigate(FolioRoutes.pdfToImages()) },
                                onOpenImagesToPdf = { navController.navigate(FolioRoutes.IMAGES_PDF) },
                                onOpenMergePdfs = { navController.navigate(FolioRoutes.MERGE_PDF) },
                                onOpenSplitPdf = { navController.navigate(FolioRoutes.split()) },
                                onOpenWordToPdf = {
                                    importWordLauncher.launch(
                                        arrayOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
                                    )
                                },
                                onOpenNUp = { navController.navigate(FolioRoutes.nUp()) },
                                onOpenComparePdf = { navController.navigate(FolioRoutes.COMPARE_PDF) },
                                modifier = Modifier.statusBarsPadding()
                            )
                        }

                        composable(FolioRoutes.COMPARE_PDF) {
                            PdfCompareScreen(
                                allDocuments = allDocuments,
                                onBack = { navController.popBackStack() },
                                onCompare = { docA, docB -> viewModel.compareDocuments(docA, docB) }
                            )
                        }

                        composable(FolioRoutes.CAMERA_TAB) {
                            // The pages are saved state, so they would still be here on the way
                            // back from the reader: a saved scan starts a fresh screen.
                            var savedScans by rememberSaveable { mutableIntStateOf(0) }
                            key(savedScans) {
                                QuickCameraScreen(
                                    isBusy = libraryState.isBusy,
                                    onCompileCapture = { title, pages, size ->
                                        viewModel.createScannedPdf(title, pages, size) { newId ->
                                            savedScans++
                                            navController.navigate(FolioRoutes.reader(newId))
                                        }
                                    },
                                    onSaveImagesToGallery = saveScanImages,
                                    onShareScan = shareScan,
                                    onOpenScannerTab = {
                                        navController.navigate(FolioRoutes.SCANNER_TAB) {
                                            popUpTo(FolioRoutes.LIBRARY) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    },
                                    modifier = Modifier.statusBarsPadding()
                                )
                            }
                        }

                        composable(FolioRoutes.SCANNER_TAB) {
                            // The pages are saved state, so they would still be here on the way
                            // back from the reader: a saved scan starts a fresh screen.
                            var savedScans by rememberSaveable { mutableIntStateOf(0) }
                            key(savedScans) {
                                DocumentScannerScreen(
                                    isBusy = libraryState.isBusy,
                                    showBackButton = false,
                                    onBack = {},
                                    onCompileScan = { title, pages, size ->
                                        viewModel.createScannedPdf(title, pages, size) { newId ->
                                            savedScans++
                                            navController.navigate(FolioRoutes.reader(newId))
                                        }
                                    },
                                    onSaveImagesToGallery = saveScanImages,
                                    onShareScan = shareScan
                                )
                            }
                        }

                        composable(FolioRoutes.SCANNER_PUSH) {
                            DocumentScannerScreen(
                                isBusy = libraryState.isBusy,
                                showBackButton = true,
                                onBack = { navController.popBackStack() },
                                onCompileScan = { title, pages, size ->
                                    viewModel.createScannedPdf(title, pages, size) { newId ->
                                        navController.popBackStack()
                                        navController.navigate(FolioRoutes.reader(newId))
                                    }
                                },
                                onSaveImagesToGallery = saveScanImages,
                                onShareScan = shareScan
                            )
                        }

                        composable(FolioRoutes.BOOKMARKS) {
                            BookmarksScreen(
                                bookmarks = bookmarks,
                                onOpenBookmark = { docId, pageIdx ->
                                    navController.navigate(FolioRoutes.reader(docId, pageIdx))
                                },
                                onDeleteBookmark = viewModel::deleteBookmark,
                                onBack = { navController.popBackStack() },
                                modifier = Modifier.statusBarsPadding()
                            )
                        }

                        composable(FolioRoutes.PC_LINK) {
                            val appContext = context.applicationContext
                            PcLinkScreen(
                                viewModel = viewModel(factory = remember { PcLinkViewModel.Factory(appContext) }),
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(FolioRoutes.SETTINGS) {
                            SettingsAndCloudScreen(
                                onOpenPcLink = { navController.navigate(FolioRoutes.PC_LINK) },
                                settings = appearanceSettings,
                                isSignedIn = viewModel.isSignedIn,
                                userDisplayName = viewModel.userDisplayName,
                                userEmail = viewModel.userEmail,
                                cloudProjectsState = cloudProjectsState,
                                driveBackup = driveState,
                                driveBackupSection = { driveViewModel?.let { DriveBackupSection(it) } },
                                onSelectLanguage = {
                                    soundEngine.trigger(UiSoundType.TOGGLE, view, forcePriority = true)
                                    viewModel.setLanguage(it)
                                },
                                onSelectThemeMode = {
                                    soundEngine.trigger(UiSoundType.TOGGLE, view, forcePriority = true)
                                    viewModel.setThemeMode(it)
                                },
                                onSelectStylePalette = {
                                    soundEngine.trigger(UiSoundType.SUCCESS, view, forcePriority = true)
                                    viewModel.setStylePalette(it)
                                },
                                onChangeFontScale = { scale ->
                                    soundEngine.trigger(UiSoundType.TOGGLE, view, forcePriority = true)
                                    viewModel.setFontScale(scale)
                                },
                                onToggleSoundEffects = { enabled ->
                                    soundEngine.soundEnabled = enabled
                                    viewModel.setSoundEffectsEnabled(enabled)
                                    if (enabled) {
                                        soundEngine.trigger(UiSoundType.SUCCESS, view, forcePriority = true)
                                    }
                                },
                                onToggleHapticFeedback = { enabled ->
                                    soundEngine.hapticEnabled = enabled
                                    viewModel.setHapticFeedbackEnabled(enabled)
                                    soundEngine.trigger(UiSoundType.TOGGLE, view, forcePriority = true)
                                },
                                onToggleTouchEffects = { enabled ->
                                    soundEngine.visualEffectsEnabled = enabled
                                    viewModel.setTouchEffectsEnabled(enabled)
                                    soundEngine.trigger(UiSoundType.TOGGLE, view, forcePriority = true)
                                },
                                isBiometricAvailable = isBiometricAvailable,
                                onToggleBiometricLock = { enabled ->
                                    viewModel.setBiometricLockEnabled(enabled)
                                    soundEngine.trigger(UiSoundType.TOGGLE, view, forcePriority = true)
                                },
                                onOpenCloudProject = { project -> driveViewModel?.openProject(project) },
                                onEditCloudDraft = { project ->
                                    draftToEdit = project
                                    navController.navigate(FolioRoutes.COMPOSE_PDF)
                                },
                                onDeleteCloudProject = viewModel::deleteCloudProject,
                                onSignOut = onSignOut,
                                modifier = Modifier.statusBarsPadding()
                            )
                        }

                        composable(FolioRoutes.AUTH) {
                            AuthScreen(
                                currentLanguage = appearanceSettings.language,
                                onSelectLanguage = viewModel::setLanguage,
                                onAuthenticated = {
                                    navController.popBackStack()
                                },
                                onContinueWithoutSignIn = {
                                    navController.popBackStack()
                                }
                            )
                        }

                        composable(FolioRoutes.COMPOSE_PDF) {
                            val activeDraft = draftToEdit
                            CreateTextPdfScreen(
                                isBusy = libraryState.isBusy,
                                draftState = aiUiState.draftState,
                                currentLanguage = appearanceSettings.language,
                                initialTitle = activeDraft?.title ?: "",
                                initialSubtitle = activeDraft?.subtitle ?: "",
                                initialBody = activeDraft?.editableBody ?: "",
                                initialStyle = activeDraft?.paperStyleEnum() ?: com.example.data.PaperStyle.EDITORIAL_CLASSIC,
                                initialSize = activeDraft?.pageSizeEnum() ?: com.example.data.PageSizePreset.A4,
                                editingCloudId = activeDraft?.id,
                                onGenerateAiDraft = { prompt, existing, lang, onUpdate ->
                                    aiViewModel.generateComposerDraft(
                                        prompt,
                                        existing,
                                        lang,
                                        onUpdate,
                                        appearanceSettings.aiProvider,
                                        appearanceSettings.openAiApiKey
                                    )
                                },
                                onBack = {
                                    aiViewModel.clearDraftState()
                                    draftToEdit = null
                                    navController.popBackStack()
                                },
                                onCreatePdf = { title, subtitle, body, style, size, existingCloudId ->
                                    viewModel.createTextPdf(title, subtitle, body, style, size, existingCloudId) { newId ->
                                        aiViewModel.clearDraftState()
                                        draftToEdit = null
                                        navController.popBackStack()
                                        navController.navigate(FolioRoutes.reader(newId))
                                    }
                                }
                            )
                        }

                        composable(FolioRoutes.IMAGES_PDF) {
                            ImagesToPdfScreen(
                                isBusy = libraryState.isBusy,
                                onBack = { navController.popBackStack() },
                                onBuildImagesPdf = { title, uris, size, fit ->
                                    viewModel.createImagesPdf(title, uris, size, fit) { newId ->
                                        navController.popBackStack()
                                        navController.navigate(FolioRoutes.reader(newId))
                                    }
                                }
                            )
                        }

                        composable(FolioRoutes.MERGE_PDF) {
                            MergePdfScreen(
                                allDocuments = allDocuments,
                                isBusy = libraryState.isBusy,
                                onBack = { navController.popBackStack() },
                                onImportAnotherPdf = { openPdfLauncher.launch(arrayOf("application/pdf")) },
                                onMergeConfirm = { title, docs ->
                                    viewModel.mergePdfs(title, docs) { newId ->
                                        navController.popBackStack()
                                        navController.navigate(FolioRoutes.reader(newId))
                                    }
                                }
                            )
                        }

                        composable(
                            route = FolioRoutes.SPLIT_PDF,
                            arguments = listOf(
                                navArgument("docId") {
                                    type = NavType.LongType
                                    defaultValue = -1L
                                }
                            )
                        ) { entry ->
                            val preselected = entry.arguments?.getLong("docId")?.takeIf { it > 0L }
                            SplitPdfScreen(
                                allDocuments = allDocuments,
                                preselectedDocId = preselected,
                                isBusy = libraryState.isBusy,
                                onBack = { navController.popBackStack() },
                                onExtractConfirm = { title, sourceDoc, startPage, endPage ->
                                    viewModel.extractPageRange(title, sourceDoc, startPage, endPage) { newId ->
                                        navController.popBackStack()
                                        navController.navigate(FolioRoutes.reader(newId))
                                    }
                                }
                            )
                        }

                        composable(
                            route = FolioRoutes.ORGANIZE_PDF,
                            arguments = listOf(
                                navArgument("docId") {
                                    type = NavType.LongType
                                    defaultValue = -1L
                                }
                            )
                        ) { entry ->
                            val preselected = entry.arguments?.getLong("docId")?.takeIf { it > 0L }
                            PageEditorScreen(
                                allDocuments = allDocuments,
                                preselectedDocId = preselected,
                                isBusy = libraryState.isBusy,
                                onBack = { navController.popBackStack() },
                                onSaveEdited = { title, sourceDoc, specs ->
                                    viewModel.saveEditedPagesPdf(title, sourceDoc, specs) { newId ->
                                        navController.popBackStack()
                                        navController.navigate(FolioRoutes.reader(newId))
                                    }
                                }
                            )
                        }

                        composable(
                            route = FolioRoutes.WATERMARK_PDF,
                            arguments = listOf(
                                navArgument("docId") {
                                    type = NavType.LongType
                                    defaultValue = -1L
                                }
                            )
                        ) { entry ->
                            val preselected = entry.arguments?.getLong("docId")?.takeIf { it > 0L }
                            WatermarkPdfScreen(
                                allDocuments = allDocuments,
                                preselectedDocId = preselected,
                                isBusy = libraryState.isBusy,
                                onBack = { navController.popBackStack() },
                                onApplyWatermark = { title, sourceDoc, text, colorArgb, opacity ->
                                    viewModel.applyWatermarkPdf(title, sourceDoc, text, colorArgb, opacity) { newId ->
                                        navController.popBackStack()
                                        navController.navigate(FolioRoutes.reader(newId))
                                    }
                                }
                            )
                        }

                        composable(
                            route = FolioRoutes.PDF_TO_IMAGES,
                            arguments = listOf(
                                navArgument("docId") {
                                    type = NavType.LongType
                                    defaultValue = -1L
                                }
                            )
                        ) { entry ->
                            val preselected = entry.arguments?.getLong("docId")?.takeIf { it > 0L }
                            PdfToImagesScreen(
                                allDocuments = allDocuments,
                                preselectedDocId = preselected,
                                isBusy = libraryState.isBusy,
                                onBack = { navController.popBackStack() },
                                onExportImages = { sourceDoc, startPage, endPage, format ->
                                    viewModel.exportPdfToImages(sourceDoc, startPage, endPage, format) {
                                        navController.popBackStack()
                                    }
                                }
                            )
                        }

                        composable(
                            route = FolioRoutes.N_UP_PDF,
                            arguments = listOf(
                                navArgument("docId") {
                                    type = NavType.LongType
                                    defaultValue = -1L
                                }
                            )
                        ) { entry ->
                            val preselected = entry.arguments?.getLong("docId")?.takeIf { it > 0L }
                            NUpPdfScreen(
                                allDocuments = allDocuments,
                                preselectedDocId = preselected,
                                isBusy = libraryState.isBusy,
                                onBack = { navController.popBackStack() },
                                onGenerate = { sourceDoc, pagesPerSheet ->
                                    viewModel.createNUpLayout(
                                        "${sourceDoc.title} (${pagesPerSheet}-up)",
                                        sourceDoc,
                                        pagesPerSheet
                                    ) { newId ->
                                        navController.popBackStack()
                                        navController.navigate(FolioRoutes.reader(newId))
                                    }
                                }
                            )
                        }

                        composable(
                            route = FolioRoutes.AI_ASSISTANT,
                            arguments = listOf(
                                navArgument("docId") {
                                    type = NavType.LongType
                                    defaultValue = -1L
                                }
                            )
                        ) { entry ->
                            val preselected = entry.arguments?.getLong("docId")?.takeIf { it > 0L }
                            AiAssistantScreen(
                                uiState = aiUiState,
                                allDocuments = allDocuments,
                                preselectedDocId = preselected,
                                currentLanguage = appearanceSettings.language,
                                isSavingPdf = libraryState.isBusy,
                                onSelectDocument = aiViewModel::selectDocument,
                                onRunQuickAction = { action, label, lang ->
                                    aiViewModel.runQuickAction(
                                        action,
                                        label,
                                        lang,
                                        appearanceSettings.aiProvider,
                                        appearanceSettings.openAiApiKey
                                    )
                                },
                                onSendQuestion = { question ->
                                    aiViewModel.sendUserQuestion(
                                        question,
                                        appearanceSettings.aiProvider,
                                        appearanceSettings.openAiApiKey,
                                        appearanceSettings.language
                                    )
                                },
                                onClearChat = aiViewModel::clearConversation,
                                aiProvider = appearanceSettings.aiProvider,
                                openAiApiKey = appearanceSettings.openAiApiKey,
                                onSelectAiProvider = viewModel::setAiProvider,
                                onSaveOpenAiKey = viewModel::setOpenAiApiKey,
                                geminiApiKey = appearanceSettings.geminiApiKey,
                                onSaveGeminiKey = viewModel::setGeminiApiKey,
                                onSaveMessageAsPdf = { title, body ->
                                    viewModel.createTextPdf(
                                        title = title,
                                        subtitle = "Master PDF AI",
                                        bodyText = body,
                                        paperStyle = com.example.data.PaperStyle.CLEAN_MODERN,
                                        pageSize = com.example.data.PageSizePreset.A4
                                    ) { newId ->
                                        navController.navigate(FolioRoutes.reader(newId))
                                    }
                                },
                                onSpeakText = { text ->
                                    readAloudManager.speakText(
                                        text = text,
                                        preferredLanguage = appearanceSettings.language,
                                        label = strings.aiAssistantTitle
                                    )
                                },
                                onDecreaseFontSize = {
                                    soundEngine.trigger(UiSoundType.TOGGLE, view, forcePriority = true)
                                    viewModel.adjustFontScale(-0.05f)
                                },
                                onIncreaseFontSize = {
                                    soundEngine.trigger(UiSoundType.TOGGLE, view, forcePriority = true)
                                    viewModel.adjustFontScale(0.05f)
                                },
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(
                            route = FolioRoutes.SIGNATURE,
                            arguments = listOf(
                                navArgument("docId") {
                                    type = NavType.LongType
                                    defaultValue = -1L
                                }
                            )
                        ) { entry ->
                            val preselected = entry.arguments?.getLong("docId")?.takeIf { it > 0L }
                            SignatureStampScreen(
                                allDocuments = allDocuments,
                                savedSignatures = savedSignatures,
                                preselectedDocId = preselected,
                                isBusy = libraryState.isBusy,
                                onSaveSignature = viewModel::saveHandwrittenSignature,
                                onDeleteSignature = viewModel::deleteSavedSignature,
                                onApplySignature = { title, sourceDoc, request ->
                                    viewModel.applySignaturePdf(title, sourceDoc, request) { newId ->
                                        navController.popBackStack()
                                        navController.navigate(FolioRoutes.reader(newId))
                                    }
                                },
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(
                            route = FolioRoutes.COMPRESS_PROTECT,
                            arguments = listOf(
                                navArgument("docId") {
                                    type = NavType.LongType
                                    defaultValue = -1L
                                }
                            )
                        ) { entry ->
                            val preselected = entry.arguments?.getLong("docId")?.takeIf { it > 0L }
                            CompressAndProtectScreen(
                                allDocuments = allDocuments,
                                preselectedDocId = preselected,
                                isBusy = libraryState.isBusy,
                                onCompressPdf = { title, sourceDoc, level, onDone ->
                                    viewModel.compressPdf(title, sourceDoc, level, onDone)
                                },
                                onLockPdf = { sourceDoc, password, onDone ->
                                    viewModel.lockDocumentWithPassword(sourceDoc, password, onDone)
                                },
                                onVerifyPassword = viewModel::verifyDocumentPassword,
                                onRemoveLock = viewModel::removeDocumentLock,
                                onOpenDocument = { docId ->
                                    navController.navigate(FolioRoutes.reader(docId))
                                },
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(FolioRoutes.BATCH_TOOLS) {
                            BatchToolsScreen(
                                allDocuments = allDocuments,
                                isBusy = libraryState.isBusy,
                                onRunBatch = { operation, documents, level, watermarkText, tagToAdd, renameFind, renameReplace, onDone ->
                                    viewModel.runBatchOperation(
                                        operation, documents, level, watermarkText, tagToAdd, renameFind, renameReplace, onDone
                                    )
                                },
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(
                            route = FolioRoutes.FORM_FILL,
                            arguments = listOf(
                                navArgument("docId") {
                                    type = NavType.LongType
                                    defaultValue = -1L
                                }
                            )
                        ) { entry ->
                            val preselected = entry.arguments?.getLong("docId")?.takeIf { it > 0L }
                            FormFillScreen(
                                allDocuments = allDocuments,
                                preselectedDocId = preselected,
                                isBusy = libraryState.isBusy,
                                onLoadFormFields = { doc -> viewModel.listFormFields(doc) },
                                onFillForm = { title, sourceDoc, values, onDone ->
                                    viewModel.fillPdfForm(title, sourceDoc, values, onDone)
                                },
                                onOpenDocument = { docId ->
                                    navController.navigate(FolioRoutes.reader(docId))
                                },
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(
                            route = FolioRoutes.STUDY_STUDIO,
                            arguments = listOf(
                                navArgument("docId") {
                                    type = NavType.LongType
                                    defaultValue = -1L
                                }
                            )
                        ) { entry ->
                            val preselected = entry.arguments?.getLong("docId")?.takeIf { it > 0L }
                            StudyToolsScreen(
                                uiState = studyUiState,
                                allDocuments = allDocuments,
                                preselectedDocId = preselected,
                                currentLanguage = appearanceSettings.language,
                                isSavingPdf = libraryState.isBusy,
                                onSelectDocument = studyViewModel::selectDocument,
                                onSelectTab = studyViewModel::selectTab,
                                onGenerateFlashcards = studyViewModel::generateFlashcards,
                                onGenerateQuiz = studyViewModel::generateQuiz,
                                onToggleMastered = studyViewModel::toggleMastered,
                                onSelectQuizAnswer = studyViewModel::selectQuizAnswer,
                                onRetakeQuiz = studyViewModel::retakeQuiz,
                                onSpeakText = { text ->
                                    readAloudManager.speakText(
                                        text = text,
                                        preferredLanguage = appearanceSettings.language,
                                        label = strings.toolStudyStudioTitle
                                    )
                                },
                                onSaveStudyGuidePdf = { title, body ->
                                    viewModel.createTextPdf(
                                        title = title,
                                        subtitle = strings.toolStudyStudioTitle,
                                        bodyText = body,
                                        paperStyle = com.example.data.PaperStyle.CLEAN_MODERN,
                                        pageSize = com.example.data.PageSizePreset.A4
                                    ) { newId ->
                                        navController.navigate(FolioRoutes.reader(newId))
                                    }
                                },
                                buildStudyGuideText = studyViewModel::buildStudyGuideText,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(
                            route = FolioRoutes.READER,
                            arguments = listOf(
                                navArgument("docId") { type = NavType.LongType },
                                navArgument("page") {
                                    type = NavType.IntType
                                    defaultValue = -1
                                }
                            )
                        ) { entry ->
                            val docId = entry.arguments?.getLong("docId") ?: -1L
                            val requestedPage = entry.arguments?.getInt("page")?.takeIf { it >= 0 }

                            val doc by viewModel.observeDocument(docId)
                                .collectAsStateWithLifecycle(initialValue = null)
                            val docBookmarks by viewModel.observeDocumentBookmarks(docId)
                                .collectAsStateWithLifecycle(initialValue = emptyList())
                            val docStrokes by viewModel.observeDocumentStrokes(docId)
                                .collectAsStateWithLifecycle(initialValue = emptyMap())

                            PdfReaderScreen(
                                document = doc,
                                initialPage = requestedPage,
                                bookmarks = docBookmarks,
                                strokesByPage = docStrokes,
                                isBusy = libraryState.isBusy,
                                currentLanguage = appearanceSettings.language,
                                readAloudState = readAloudState,
                                onSpeakText = { text, lang, label ->
                                    readAloudManager.speakText(text, lang, label)
                                },
                                onToggleReadAloud = readAloudManager::togglePlayPause,
                                onSkipNextAudio = readAloudManager::skipNext,
                                onSkipPrevAudio = readAloudManager::skipPrevious,
                                onCycleAudioSpeed = readAloudManager::cycleSpeechRate,
                                onStopAudio = readAloudManager::stop,
                                onBack = {
                                    readAloudManager.stop()
                                    navController.popBackStack()
                                },
                                onPageChanged = { pageIdx ->
                                    viewModel.updateReadingProgress(docId, pageIdx)
                                },
                                onToggleFavorite = viewModel::toggleFavorite,
                                onAskAi = { activeDoc ->
                                    navController.navigate(FolioRoutes.aiAssistant(activeDoc.id))
                                },
                                onShareDocument = shareDocument,
                                onExportCopy = exportCopy,
                                onPrintDocument = printDocument,
                                onApplyDigitalSignature = { activeDoc, signerName, reason ->
                                    viewModel.signPdfDigitally(activeDoc, signerName, reason)
                                },
                                onRunOcr = { activeDoc -> viewModel.runOcr(activeDoc, appearanceSettings.language) },
                                onExportToWord = exportToWord,
                                onSaveBookmark = { pageIdx, label, note ->
                                    viewModel.saveBookmark(docId, pageIdx, label, note)
                                },
                                onDeleteBookmark = viewModel::deleteBookmark,
                                onSavePageStrokes = { pageIdx, strokes ->
                                    viewModel.savePageStrokes(docId, pageIdx, strokes)
                                },
                                onExportAnnotated = {
                                    viewModel.exportAnnotatedCopy(docId) { annotatedId ->
                                        navController.navigate(FolioRoutes.reader(annotatedId))
                                    }
                                }
                            )
                        }
                    }

                    // Back from the app lock that a QR scan set off, to the screen that shows its result.
                    // Here, after the NavHost, so that there is a graph to navigate in.
                    LaunchedEffect(Unit) {
                        if (PcLinkWork.shared.takeReturn()) {
                            navController.navigate(FolioRoutes.PC_LINK) { launchSingleTop = true }
                        }
                    }

                    // A document that was restored. It may have become ready behind the app lock.
                    val driveWork by DriveBackupWork.shared.status.collectAsStateWithLifecycle()
                    LaunchedEffect(driveWork.openDocument) {
                        DriveBackupWork.shared.takeOpenDocument()?.let(openDocument)
                    }
                }
            }
        }
    }
    }
    }

    pendingUnlockDoc?.let { lockedDoc ->
        UnlockPdfDialog(
            document = lockedDoc,
            onVerify = { pwd ->
                viewModel.verifyDocumentPassword(lockedDoc, pwd).also { if (it) viewModel.documentUnlocked(lockedDoc, pwd) }
            },
            onUnlocked = {
                pendingUnlockDoc = null
                navController.navigate(FolioRoutes.reader(lockedDoc.id))
            },
            onDismiss = { pendingUnlockDoc = null }
        )
    }
}

@Composable
private fun UnlockPdfDialog(
    document: PdfDocumentEntity,
    onVerify: (String) -> Boolean,
    onUnlocked: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    var password by remember(document.id) { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Lock, contentDescription = null) },
        title = { Text(strings.protectUnlockTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${document.title}\n${strings.protectUnlockHint}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        errorText = null
                    },
                    singleLine = true,
                    label = { Text(strings.protectPasswordLabel) },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = null
                            )
                        }
                    },
                    isError = errorText != null,
                    supportingText = errorText?.let { err -> { Text(err) } },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("unlock_pdf_password_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (onVerify(password)) {
                        onUnlocked()
                    } else {
                        errorText = strings.protectWrongPassword
                    }
                },
                enabled = password.isNotEmpty(),
                modifier = Modifier.testTag("unlock_pdf_confirm_btn")
            ) {
                Text(strings.protectUnlockBtn)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        }
    )
}
