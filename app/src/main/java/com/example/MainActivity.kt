package com.example

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.CameraScanScreen
import com.example.ui.ExportVerifyScreen
import com.example.ui.HomeScreen
import com.example.ui.MainViewModel
import com.example.ui.OcrEditorScreen
import com.example.ui.PdfPreviewScreen
import com.example.ui.theme.RepliGoOcrTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable object RouteHome
@Serializable object RouteOcrEditor
@Serializable object RoutePdfPreview
@Serializable object RouteExportVerify
@Serializable object RouteCameraScan

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RepliGoOcrTheme {
                RepliGoCreatorRoot()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepliGoCreatorRoot(vm: MainViewModel = viewModel()) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val documents by vm.documents.collectAsStateWithLifecycle()
    val exportHistory by vm.exportHistory.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.statusSnackbar) {
        val msg = uiState.statusSnackbar
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            vm.consumeSnackbar()
        }
    }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val name = queryDisplayName(context, uri) ?: "Scanned_Document.pdf"
            vm.importPdfFromUri(uri, name)
        }
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(20)
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            vm.importImagesFromUris(uris)
        }
    }

    val saveSafLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val ok = vm.copyExportedPdfToUri(uri)
                snackbarHostState.showSnackbar(
                    if (ok) "PDF saved to selected folder" else "Failed to write PDF"
                )
            }
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route.orEmpty()
    val isCamera = currentRoute.contains("RouteCameraScan")

    val navItems = listOf(
        Triple("Documents", RouteHome, Icons.Filled.FolderOpen to Icons.Outlined.FolderOpen),
        Triple("OCR Editor", RouteOcrEditor, Icons.Filled.EditNote to Icons.Outlined.EditNote),
        Triple("Preview", RoutePdfPreview, Icons.Filled.Preview to Icons.Outlined.Preview),
        Triple("Export", RouteExportVerify, Icons.Filled.Build to Icons.Outlined.Build)
    )

    if (isCamera) {
        CameraScanScreen(
            capturedCount = uiState.capturedScanPaths.size,
            onCapturedFile = { vm.addCapturedCameraImage(it) },
            onFinishBatch = {
                vm.processCapturedCameraBatch()
                navController.popBackStack()
            },
            onBack = { navController.popBackStack() }
        )
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("RepliGo OCR PDF Creator") }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        navItems.forEach { (label, routeObj, icons) ->
                            val routeName = routeObj::class.qualifiedName.orEmpty()
                            val selected = currentRoute == routeName
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(routeObj) {
                                        popUpTo(RouteHome) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) icons.first else icons.second,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("nav_${label.lowercase().replace(" ", "_")}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail {
                        navItems.forEach { (label, routeObj, icons) ->
                            val routeName = routeObj::class.qualifiedName.orEmpty()
                            val selected = currentRoute == routeName
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(routeObj) {
                                        popUpTo(RouteHome) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) icons.first else icons.second,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = RouteHome,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<RouteHome> {
                        HomeScreen(
                            uiState = uiState,
                            documents = documents,
                            exportHistory = exportHistory,
                            onPickPdf = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                            onPickImages = {
                                imagePickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            onOpenCamera = { navController.navigate(RouteCameraScan) },
                            onRunReferenceFixture = { vm.runReferenceFixturePipeline() },
                            onDownloadTesseract = { vm.downloadTesseractTrainedData() },
                            onOpenDocument = { docId ->
                                vm.openDocument(docId)
                                navController.navigate(RouteOcrEditor)
                            },
                            onDeleteDocument = { vm.deleteDocument(it) }
                        )
                    }
                    composable<RouteOcrEditor> {
                        OcrEditorScreen(
                            uiState = uiState,
                            onSelectPage = vm::selectPage,
                            onEditLine = vm::updateOcrLineText,
                            onCycleRegionType = vm::cycleRegionType,
                            onMoveRegionOrder = vm::moveRegionReadingOrder,
                            onRemoveTable = vm::removeTable,
                            onRemoveFigure = vm::removeFigure
                        )
                    }
                    composable<RoutePdfPreview> {
                        PdfPreviewScreen(
                            uiState = uiState,
                            onSelectPage = vm::selectPage,
                            onUpdateReflowParams = vm::updateReflowPreviewParams
                        )
                    }
                    composable<RouteExportVerify> {
                        ExportVerifyScreen(
                            uiState = uiState,
                            onSelectMode = vm::selectExportMode,
                            onExportAndValidate = vm::exportAndValidateCurrentDocument,
                            onSaveViaSaf = { suggestedName -> saveSafLauncher.launch(suggestedName) },
                            onEnqueueBackgroundExport = vm::enqueueBackgroundExportWork,
                            onValidateReferencePdf = vm::validateReferenceRepliGoPdf
                        )
                    }
                }
            }
        }
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
}
