package com.xlzhen.codeformer.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xlzhen.codeformer.CodeFormerApp
import com.xlzhen.codeformer.R
import com.xlzhen.codeformer.batch.BatchRestorationService
import com.xlzhen.codeformer.batch.ExportFormat
import com.xlzhen.codeformer.batch.PhotoTaskItem
import com.xlzhen.codeformer.engine.ComputeBackend
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as CodeFormerApp
    val engineManager = app.engineManager
    val metricsMonitor = app.metricsMonitor
    val batchRepository = app.batchRepository

    val engineConfig = engineManager.config
    val modelStatus = engineManager.status
    val currentMetrics = metricsMonitor.current
    val metricsHistory = metricsMonitor.history
    val batchItems = batchRepository.items
    val selectedItemId = batchRepository.selectedId
    val batchSummary = batchRepository.summary

    private val _exportFormat = MutableStateFlow(ExportFormat.PNG)
    val exportFormat: StateFlow<ExportFormat> = _exportFormat.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    init {
        BatchRestorationService.sendAction(app, BatchRestorationService.ACTION_INIT_ENGINE)
    }

    fun startMetrics() = metricsMonitor.start(500L)

    fun stopMetricsIfIdle() {
        // Metrics remain active while BatchRestorationService is protecting the background process
    }

    fun addPhotos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        batchRepository.enqueuePhotoUris(uris)
        _toastEvents.tryEmit(app.getString(R.string.toast_added_photos, uris.size))
    }

    fun addBuiltInSamples() {
        val added = batchRepository.enqueueBuiltInSamples()
        if (added > 0) {
            _toastEvents.tryEmit(app.getString(R.string.toast_added_samples, added))
        } else {
            _toastEvents.tryEmit(app.getString(R.string.toast_samples_exists))
        }
    }

    fun selectItem(id: String) = batchRepository.selectItem(id)

    fun startBatch() {
        if (batchSummary.value.queued == 0) {
            _toastEvents.tryEmit(app.getString(R.string.toast_queue_empty))
            return
        }
        BatchRestorationService.sendAction(app, BatchRestorationService.ACTION_START)
    }

    fun pauseBatch() = BatchRestorationService.sendAction(app, BatchRestorationService.ACTION_PAUSE)

    fun resumeBatch() = BatchRestorationService.sendAction(app, BatchRestorationService.ACTION_RESUME)

    fun cancelBatch() = BatchRestorationService.sendAction(app, BatchRestorationService.ACTION_CANCEL)

    fun retryItem(id: String) {
        batchRepository.retryItem(id)
        if (!batchSummary.value.isRunning) {
            startBatch()
        }
    }

    fun removeItem(id: String) = batchRepository.removeItem(id)

    fun clearAll() {
        if (batchSummary.value.isRunning) {
            cancelBatch()
        }
        batchRepository.clearAll()
    }

    fun exportItem(item: PhotoTaskItem) {
        viewModelScope.launch {
            val ok = batchRepository.exportItemToGallery(item, _exportFormat.value)
            _toastEvents.tryEmit(
                app.getString(if (ok) R.string.toast_saved_gallery else R.string.toast_save_failed)
            )
        }
    }

    fun exportAllCompleted() {
        viewModelScope.launch {
            val count = batchRepository.exportAllCompletedToGallery(_exportFormat.value)
            if (count > 0) {
                _toastEvents.tryEmit(app.getString(R.string.toast_exported_count, count))
            } else {
                _toastEvents.tryEmit(app.getString(R.string.toast_no_new_export))
            }
        }
    }

    fun switchBackend(backend: ComputeBackend) {
        BatchRestorationService.sendAction(app, BatchRestorationService.ACTION_SWITCH_BACKEND) {
            putExtra(BatchRestorationService.EXTRA_BACKEND_ID, backend.id)
        }
        _toastEvents.tryEmit(app.getString(R.string.toast_switching_backend, backend.displayName))
    }

    fun toggleFp16(enabled: Boolean) {
        BatchRestorationService.sendAction(app, BatchRestorationService.ACTION_SET_FP16) {
            putExtra(BatchRestorationService.EXTRA_FP16, enabled)
        }
    }

    fun toggleAutoFaceDetection(enabled: Boolean) {
        viewModelScope.launch {
            engineManager.updateConfig { it.copy(autoFaceDetection = enabled) }
        }
    }

    fun updateFidelityWeight(weight: Float) {
        viewModelScope.launch {
            engineManager.updateConfig { it.copy(fidelityWeight = weight) }
        }
    }

    fun setExportFormat(format: ExportFormat) {
        _exportFormat.value = format
    }

    fun importModel(uri: Uri) {
        BatchRestorationService.sendAction(app, BatchRestorationService.ACTION_IMPORT_MODEL) {
            putExtra(BatchRestorationService.EXTRA_MODEL_URI, uri.toString())
        }
        _toastEvents.tryEmit(app.getString(R.string.toast_importing_model))
    }
}
