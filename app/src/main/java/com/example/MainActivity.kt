package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.i18n.LocalStrings
import com.example.i18n.stringsFor
import com.example.model.AppLanguage
import com.example.model.ThemeMode
import com.example.ui.navigation.EditorRoute
import com.example.ui.navigation.ExportPreviewRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.OcrScannerRoute
import com.example.ui.navigation.SettingsRoute
import com.example.ui.navigation.VersionHistoryRoute
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.ExportPreviewScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.OcrScannerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VersionHistoryScreen
import com.example.ui.theme.SheetForgeTheme
import com.example.viewmodel.MainViewModel
import com.example.viewmodel.UiMessageEvent

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val incomingUri = extractIncomingUri(intent)

        setContent {
            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
            val language by viewModel.language.collectAsStateWithLifecycle()
            val strings = remember(language) { stringsFor(language) }

            CompositionLocalProvider(LocalStrings provides strings) {
                SheetForgeTheme(themeMode = themeMode) {
                    SheetForgeApp(
                        viewModel = viewModel,
                        themeMode = themeMode,
                        language = language,
                        incomingUri = incomingUri
                    )
                }
            }
        }
    }

    private fun extractIncomingUri(intent: Intent?): Uri? {
        return if (intent?.action == Intent.ACTION_VIEW) intent.data else null
    }
}

@Composable
private fun SheetForgeApp(
    viewModel: MainViewModel,
    themeMode: ThemeMode,
    language: AppLanguage,
    incomingUri: Uri?
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val strings = LocalStrings.current
    val snackbarHostState = remember { SnackbarHostState() }

    val homeState by viewModel.homeState.collectAsStateWithLifecycle()
    val editorState by viewModel.editorState.collectAsStateWithLifecycle()
    val ocrState by viewModel.ocrState.collectAsStateWithLifecycle()
    val activeDraft by viewModel.activeDraft.collectAsStateWithLifecycle()
    val backups by viewModel.versionBackups.collectAsStateWithLifecycle()

    LaunchedEffect(incomingUri) {
        if (incomingUri != null) {
            viewModel.openXlsxUri(incomingUri) {
                navController.navigate(EditorRoute)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is UiMessageEvent.ToastKey -> {
                    val msg = when (event.key) {
                        "backupSavedToast" -> strings.backupSavedToast
                        "backupRestoredToast" -> strings.backupRestoredToast
                        "copiedToast" -> strings.copiedToast
                        "pastedToast" -> strings.pastedToast
                        "cannotDeleteLastSheet" -> strings.cannotDeleteLastSheet
                        "passwordSetSuccess" -> strings.passwordSetSuccess
                        "passwordRemoved" -> strings.passwordRemoved
                        "generating12kToast" -> strings.generating12kToast
                        else -> event.key
                    }
                    snackbarHostState.showSnackbar(msg)
                }
                is UiMessageEvent.ExportSaved -> {
                    snackbarHostState.showSnackbar("${strings.savedToDownloadsSuccess} (${event.fileName})")
                }
                is UiMessageEvent.ShareReady -> {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        putExtra(Intent.EXTRA_STREAM, event.uri)
                        putExtra(Intent.EXTRA_SUBJECT, event.fileName)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        if (event.targetPackage != null) {
                            setPackage(event.targetPackage)
                        }
                    }
                    try {
                        if (event.targetPackage != null) {
                            context.startActivity(sendIntent)
                        } else {
                            context.startActivity(Intent.createChooser(sendIntent, strings.shareViaTitle))
                        }
                    } catch (_: Exception) {
                        // Target app (e.g. WhatsApp/Gmail) not installed: fallback to system chooser
                        val fallback = Intent(Intent.ACTION_SEND).apply {
                            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                            putExtra(Intent.EXTRA_STREAM, event.uri)
                            putExtra(Intent.EXTRA_SUBJECT, event.fileName)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(fallback, strings.shareViaTitle))
                    }
                }
            }
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = navBackStackEntry?.destination
    val showBottomBar = currentDest?.hasRoute<HomeRoute>() == true ||
        currentDest?.hasRoute<VersionHistoryRoute>() == true ||
        currentDest?.hasRoute<SettingsRoute>() == true

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    val isHome = currentDest?.hasRoute<HomeRoute>() == true
                    val isHistory = currentDest?.hasRoute<VersionHistoryRoute>() == true
                    val isSettings = currentDest?.hasRoute<SettingsRoute>() == true

                    NavigationBarItem(
                        selected = isHome,
                        onClick = {
                            navController.navigate(HomeRoute) {
                                popUpTo(HomeRoute) { inclusive = true }
                            }
                        },
                        icon = {
                            Icon(
                                if (isHome) Icons.Filled.Folder else Icons.Outlined.Folder,
                                contentDescription = strings.navHome
                            )
                        },
                        label = { Text(strings.navHome) },
                        modifier = Modifier.testTag("nav_home_tab")
                    )
                    NavigationBarItem(
                        selected = isHistory,
                        onClick = {
                            navController.navigate(VersionHistoryRoute) {
                                popUpTo(HomeRoute)
                            }
                        },
                        icon = {
                            Icon(
                                if (isHistory) Icons.Filled.History else Icons.Outlined.History,
                                contentDescription = strings.navHistory
                            )
                        },
                        label = { Text(strings.navHistory) },
                        modifier = Modifier.testTag("nav_history_tab")
                    )
                    NavigationBarItem(
                        selected = isSettings,
                        onClick = {
                            navController.navigate(SettingsRoute) {
                                popUpTo(HomeRoute)
                            }
                        },
                        icon = {
                            Icon(
                                if (isSettings) Icons.Filled.Settings else Icons.Outlined.Settings,
                                contentDescription = strings.navSettings
                            )
                        },
                        label = { Text(strings.navSettings) },
                        modifier = Modifier.testTag("nav_settings_tab")
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (showBottomBar) innerPadding else androidx.compose.foundation.layout.PaddingValues())
        ) {
            NavHost(
                navController = navController,
                startDestination = HomeRoute
            ) {
                composable<HomeRoute> {
                    HomeScreen(
                        homeState = homeState,
                        activeDraft = activeDraft,
                        language = language,
                        themeMode = themeMode,
                        onToggleLanguage = {
                            viewModel.setLanguage(
                                if (language == AppLanguage.ID) AppLanguage.EN else AppLanguage.ID
                            )
                        },
                        onToggleTheme = {
                            val next = if (themeMode == ThemeMode.DARK) ThemeMode.LIGHT else ThemeMode.DARK
                            viewModel.setThemeMode(next)
                        },
                        onSearchQueryChange = viewModel::updateFileSearchQuery,
                        onScanFolderUri = { uri -> viewModel.refreshScannedFiles(uri) },
                        onOpenFileUri = { uri ->
                            viewModel.openXlsxUri(uri) {
                                navController.navigate(EditorRoute)
                            }
                        },
                        onRefreshScan = { viewModel.refreshScannedFiles() },
                        onNavigateToOcr = {
                            viewModel.clearOcrState()
                            navController.navigate(OcrScannerRoute)
                        },
                        onCreateBlank = {
                            viewModel.openBlankWorkbook {
                                navController.navigate(EditorRoute)
                            }
                        },
                        onGenerate12k = {
                            viewModel.open12kBenchmarkWorkbook {
                                navController.navigate(EditorRoute)
                            }
                        },
                        onRestoreDraft = {
                            viewModel.restoreDraft {
                                navController.navigate(EditorRoute)
                            }
                        },
                        onDiscardDraft = viewModel::discardDraft,
                        onDismissCorruptError = viewModel::dismissCorruptError
                    )
                }

                composable<OcrScannerRoute> {
                    OcrScannerScreen(
                        ocrState = ocrState,
                        onBack = { navController.popBackStack() },
                        onBitmapCaptured = viewModel::processBitmapForOcr,
                        onRetake = viewModel::clearOcrState,
                        onImportToEditor = {
                            viewModel.importOcrTableIntoEditor {
                                navController.navigate(EditorRoute) {
                                    popUpTo(HomeRoute)
                                }
                            }
                        }
                    )
                }

                composable<EditorRoute> {
                    EditorScreen(
                        editorState = editorState,
                        themeMode = themeMode,
                        onBack = { navController.popBackStack() },
                        onUndo = viewModel::undo,
                        onRedo = viewModel::redo,
                        onSelectCell = viewModel::selectCell,
                        onUpdateCell = viewModel::updateCell,
                        onUpdateCellStyle = viewModel::updateCellStyle,
                        onCopyCell = viewModel::copySelectedCell,
                        onPasteCell = viewModel::pasteToSelectedCell,
                        onToggleFreezeHeader = viewModel::toggleFreezeHeader,
                        onInsertRowBelow = viewModel::insertRowBelow,
                        onDeleteRow = viewModel::deleteSelectedRow,
                        onInsertColRight = viewModel::insertColRight,
                        onDeleteCol = viewModel::deleteSelectedCol,
                        onSearchQueryChange = viewModel::updateSearchQuery,
                        onNextMatch = viewModel::nextSearchMatch,
                        onPrevMatch = viewModel::prevSearchMatch,
                        onSortColumn = viewModel::sortColumn,
                        onApplyFilter = viewModel::applyColumnFilter,
                        onSwitchSheet = viewModel::switchSheet,
                        onAddSheet = viewModel::addSheet,
                        onRenameSheet = viewModel::renameActiveSheet,
                        onDeleteSheet = viewModel::deleteActiveSheet,
                        onProtectSheet = viewModel::protectActiveSheet,
                        onUnlockSheet = viewModel::unlockActiveSheet,
                        onSaveBackup = { viewModel.saveManualVersionBackup() },
                        onExportPreview = { navController.navigate(ExportPreviewRoute) }
                    )
                }

                composable<ExportPreviewRoute> {
                    ExportPreviewScreen(
                        editorState = editorState,
                        onBack = { navController.popBackStack() },
                        onSaveToDownloads = viewModel::exportToDownloads,
                        onShareVia = viewModel::shareExport
                    )
                }

                composable<VersionHistoryRoute> {
                    VersionHistoryScreen(
                        backups = backups,
                        onRestoreBackup = { id ->
                            viewModel.restoreVersionBackup(id) {
                                navController.navigate(EditorRoute)
                            }
                        },
                        onDeleteBackup = viewModel::deleteVersionBackup
                    )
                }

                composable<SettingsRoute> {
                    SettingsScreen(
                        themeMode = themeMode,
                        language = language,
                        onThemeModeChange = viewModel::setThemeMode,
                        onLanguageChange = viewModel::setLanguage
                    )
                }
            }
        }
    }
}
