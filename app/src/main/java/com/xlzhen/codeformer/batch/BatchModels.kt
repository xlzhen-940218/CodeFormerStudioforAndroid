package com.xlzhen.codeformer.batch

import android.net.Uri
import androidx.annotation.StringRes
import com.xlzhen.codeformer.R
import com.xlzhen.codeformer.engine.ComputeBackend

enum class TaskStatus {
    QUEUED,
    PROCESSING,
    SUCCESS,
    FAILED,
    CANCELLED
}

enum class ExportFormat(@StringRes val labelRes: Int, val mimeType: String, val ext: String) {
    PNG(R.string.export_png, "image/png", "png"),
    JPEG(R.string.export_jpeg, "image/jpeg", "jpg")
}

data class PhotoTaskItem(
    val id: String,
    val displayName: String,
    val sourceUri: Uri? = null,
    val assetPath: String? = null,
    val outputFilePath: String? = null,
    val status: TaskStatus = TaskStatus.QUEUED,
    val errorMessage: String? = null,
    val inferenceTimeMs: Long = 0L,
    val totalTimeMs: Long = 0L,
    val usedBackend: ComputeBackend? = null,
    val facesDetected: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val exportedToGallery: Boolean = false
)

data class BatchSummary(
    val total: Int = 0,
    val completed: Int = 0,
    val failed: Int = 0,
    val processing: Int = 0,
    val queued: Int = 0,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val avgTimeMs: Long = 0L,
    val etaSeconds: Long = 0L
) {
    val progress: Float
        get() = if (total <= 0) 0f else (completed + failed).toFloat() / total.toFloat()
}
