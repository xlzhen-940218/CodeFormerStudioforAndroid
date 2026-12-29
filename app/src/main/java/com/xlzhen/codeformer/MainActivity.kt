package com.xlzhen.codeformer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xlzhen.codeformer.ui.MainViewModel
import com.xlzhen.codeformer.ui.components.LiveTelemetryPill
import com.xlzhen.codeformer.ui.components.TelemetryDashboardSheet
import com.xlzhen.codeformer.ui.screens.EngineSettingsScreen
import com.xlzhen.codeformer.ui.screens.GalleryScreen
import com.xlzhen.codeformer.ui.screens.RestoreWorkbenchScreen
import com.xlzhen.codeformer.ui.theme.CodeFormerTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional notification permission */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()

        setContent {
            CodeFormerTheme {
                CodeFormerMainApp(viewModel = viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.startMetrics()
    }

    override fun onStop() {
        viewModel.stopMetricsIfIdle()
        super.onStop()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CodeFormerMainApp(viewModel: MainViewModel) {
    val items by viewModel.batchItems.collectAsStateWithLifecycle()
    val selectedId by viewModel.selectedItemId.collectAsStateWithLifecycle()
    val summary by viewModel.batchSummary.collectAsStateWithLifecycle()
    val metrics by viewModel.currentMetrics.collectAsStateWithLifecycle()
    val metricsHistory by viewModel.metricsHistory.collectAsStateWithLifecycle()
    val engineConfig by viewModel.engineConfig.collectAsStateWithLifecycle()
    val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
    val exportFormat by viewModel.exportFormat.collectAsStateWithLifecycle()

    val selectedItem = remember(items, selectedId) {
        items.firstOrNull { it.id == selectedId } ?: items.firstOrNull()
    }

    var currentTab by rememberSaveable { mutableIntStateOf(0) }
    var showTelemetrySheet by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 50)
    ) { uris ->
        viewModel.addPhotos(uris)
    }

    val mnnModelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importModel(uri)
        }
    }

    val openPhotoPicker = {
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = "CodeFormer Studio",
                            fontWeight = FontWeight.Bold
                        )
                    }
                )
                LiveTelemetryPill(
                    metrics = metrics,
                    modelStatus = modelStatus,
                    onClick = { showTelemetrySheet = true },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = currentTab == 0,
                    onClick = { currentTab = 0 },
                    icon = { Icon(Icons.Rounded.AutoFixHigh, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_workbench)) }
                )
                NavigationBarItem(
                    selected = currentTab == 1,
                    onClick = { currentTab = 1 },
                    icon = { Icon(Icons.Rounded.PhotoLibrary, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_gallery, summary.completed)) }
                )
                NavigationBarItem(
                    selected = currentTab == 2,
                    onClick = { currentTab = 2 },
                    icon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_engine)) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(top = 6.dp)
        ) {
            when (currentTab) {
                0 -> RestoreWorkbenchScreen(
                    items = items,
                    selectedItem = selectedItem,
                    summary = summary,
                    onPickPhotos = openPhotoPicker,
                    onLoadSamples = viewModel::addBuiltInSamples,
                    onSelectItem = viewModel::selectItem,
                    onStartBatch = viewModel::startBatch,
                    onPauseBatch = viewModel::pauseBatch,
                    onResumeBatch = viewModel::resumeBatch,
                    onCancelBatch = viewModel::cancelBatch,
                    onRetryItem = viewModel::retryItem,
                    onExportItem = viewModel::exportItem,
                    onExportAll = viewModel::exportAllCompleted,
                    onClearAll = viewModel::clearAll
                )
                1 -> GalleryScreen(
                    items = items,
                    onInspectItem = { item ->
                        viewModel.selectItem(item.id)
                        currentTab = 0
                    },
                    onExportItem = viewModel::exportItem,
                    onExportAll = viewModel::exportAllCompleted
                )
                2 -> EngineSettingsScreen(
                    config = engineConfig,
                    modelStatus = modelStatus,
                    metrics = metrics,
                    exportFormat = exportFormat,
                    onSwitchBackend = viewModel::switchBackend,
                    onToggleFp16 = viewModel::toggleFp16,
                    onToggleAutoFace = viewModel::toggleAutoFaceDetection,
                    onFidelityChange = viewModel::updateFidelityWeight,
                    onExportFormatChange = viewModel::setExportFormat,
                    onImportModel = {
                        mnnModelPickerLauncher.launch(arrayOf("*/*"))
                    }
                )
            }
        }
    }

    if (showTelemetrySheet) {
        TelemetryDashboardSheet(
            metrics = metrics,
            history = metricsHistory,
            modelStatus = modelStatus,
            onDismiss = { showTelemetrySheet = false }
        )
    }
}
