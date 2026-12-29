package com.xlzhen.codeformer.batch

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class BatchRepository(private val context: Context) {

    private val _items = MutableStateFlow<List<PhotoTaskItem>>(emptyList())
    val items: StateFlow<List<PhotoTaskItem>> = _items.asStateFlow()

    private val _selectedId = MutableStateFlow<String?>(null)
    val selectedId: StateFlow<String?> = _selectedId.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _summary = MutableStateFlow(BatchSummary())
    val summary: StateFlow<BatchSummary> = _summary.asStateFlow()

    private val outputDir: File by lazy {
        File(context.filesDir, "restored_gallery").apply { mkdirs() }
    }

    fun selectItem(id: String?) {
        _selectedId.value = id
    }

    fun setRunningState(running: Boolean, paused: Boolean = _isPaused.value) {
        _isRunning.value = running
        _isPaused.value = paused
        recomputeSummary()
    }

    fun enqueuePhotoUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val newItems = uris.map { uri ->
            PhotoTaskItem(
                id = UUID.randomUUID().toString(),
                displayName = queryDisplayName(uri),
                sourceUri = uri
            )
        }
        _items.update { current -> current + newItems }
        if (_selectedId.value == null) {
            _selectedId.value = newItems.firstOrNull()?.id
        }
        recomputeSummary()
    }

    fun enqueueBuiltInSamples(): Int {
        val assetFiles = runCatching {
            context.assets.list("cropped_faces")?.sorted()?.filter {
                it.endsWith(".png", true) || it.endsWith(".jpg", true)
            } ?: emptyList()
        }.getOrDefault(emptyList())

        if (assetFiles.isEmpty()) return 0
        val existingAssets = _items.value.mapNotNull { it.assetPath }.toSet()
        val newItems = assetFiles.mapNotNull { name ->
            val path = "cropped_faces/$name"
            if (existingAssets.contains(path)) null
            else PhotoTaskItem(
                id = UUID.randomUUID().toString(),
                displayName = name,
                assetPath = path
            )
        }
        if (newItems.isNotEmpty()) {
            _items.update { it + newItems }
            if (_selectedId.value == null) {
                _selectedId.value = newItems.firstOrNull()?.id
            }
            recomputeSummary()
        }
        return newItems.size
    }

    fun updateItem(id: String, transform: (PhotoTaskItem) -> PhotoTaskItem) {
        _items.update { list ->
            list.map { if (it.id == id) transform(it) else it }
        }
        recomputeSummary()
    }

    fun retryItem(id: String) {
        updateItem(id) {
            it.copy(status = TaskStatus.QUEUED, errorMessage = null)
        }
    }

    fun removeItem(id: String) {
        val item = _items.value.firstOrNull { it.id == id }
        item?.outputFilePath?.let { File(it).delete() }
        _items.update { list -> list.filterNot { it.id == id } }
        if (_selectedId.value == id) {
            _selectedId.value = _items.value.firstOrNull()?.id
        }
        recomputeSummary()
    }

    fun clearAll() {
        _items.value.forEach { item ->
            item.outputFilePath?.let { File(it).delete() }
        }
        _items.value = emptyList()
        _selectedId.value = null
        recomputeSummary()
    }

    fun nextQueuedItem(): PhotoTaskItem? =
        _items.value.firstOrNull { it.status == TaskStatus.QUEUED }

    fun resetProcessingToQueued() {
        _items.update { list ->
            list.map {
                if (it.status == TaskStatus.PROCESSING) it.copy(status = TaskStatus.QUEUED) else it
            }
        }
        recomputeSummary()
    }

    suspend fun decodeSourceBitmap(item: PhotoTaskItem, maxEdge: Int = 2048): Bitmap =
        withContext(Dispatchers.IO) {
            if (item.assetPath != null) {
                context.assets.open(item.assetPath).use { stream ->
                    BitmapFactory.decodeStream(stream)
                } ?: error("无法解码内置样例: ${item.displayName}")
            } else if (item.sourceUri != null) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(item.sourceUri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                var sampleSize = 1
                val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                while (maxDim / sampleSize > maxEdge) {
                    sampleSize *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = context.contentResolver.openInputStream(item.sourceUri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                } ?: error("无法解码图片: ${item.displayName}")

                applyExifOrientation(item.sourceUri, decoded)
            } else {
                error("无效的图片任务项")
            }
        }

    private fun applyExifOrientation(uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    suspend fun saveRestoredBitmapToCache(itemId: String, bitmap: Bitmap): String =
        withContext(Dispatchers.IO) {
            val outFile = File(outputDir, "$itemId.png")
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                fos.flush()
            }
            outFile.absolutePath
        }

    suspend fun exportItemToGallery(
        item: PhotoTaskItem,
        format: ExportFormat = ExportFormat.PNG,
        jpegQuality: Int = 95
    ): Boolean = withContext(Dispatchers.IO) {
        val outPath = item.outputFilePath ?: return@withContext false
        val file = File(outPath)
        if (!file.exists()) return@withContext false

        val baseName = item.displayName.substringBeforeLast('.')
        val exportName = "${baseName}_codeformer.${format.ext}"

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, exportName)
            put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CodeFormer")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        val destUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return@withContext false

        val success = runCatching {
            resolver.openOutputStream(destUri)?.use { outStream ->
                if (format == ExportFormat.PNG) {
                    file.inputStream().use { it.copyTo(outStream) }
                } else {
                    val bmp = BitmapFactory.decodeFile(outPath) ?: error("Decode failed")
                    bmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(70, 100), outStream)
                    bmp.recycle()
                }
            } ?: error("OpenOutputStream returned null")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
            }
            true
        }.getOrElse {
            resolver.delete(destUri, null, null)
            false
        }

        if (success) {
            updateItem(item.id) { it.copy(exportedToGallery = true) }
        }
        success
    }

    suspend fun exportAllCompletedToGallery(
        format: ExportFormat = ExportFormat.PNG,
        jpegQuality: Int = 95
    ): Int {
        val completed = _items.value.filter { it.status == TaskStatus.SUCCESS && !it.exportedToGallery }
        var count = 0
        for (item in completed) {
            if (exportItemToGallery(item, format, jpegQuality)) {
                count++
            }
        }
        return count
    }

    private fun queryDisplayName(uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "photo_${System.currentTimeMillis()}.jpg"
    }

    private fun recomputeSummary() {
        val list = _items.value
        val completedItems = list.filter { it.status == TaskStatus.SUCCESS }
        val completed = completedItems.size
        val failed = list.count { it.status == TaskStatus.FAILED }
        val processing = list.count { it.status == TaskStatus.PROCESSING }
        val queued = list.count { it.status == TaskStatus.QUEUED }
        val avgMs = if (completedItems.isNotEmpty()) {
            completedItems.map { it.totalTimeMs }.average().toLong()
        } else {
            0L
        }
        val remaining = queued + processing
        val etaSec = if (avgMs > 0L && remaining > 0) (avgMs * remaining) / 1000L else 0L

        _summary.value = BatchSummary(
            total = list.size,
            completed = completed,
            failed = failed,
            processing = processing,
            queued = queued,
            isRunning = _isRunning.value,
            isPaused = _isPaused.value,
            avgTimeMs = avgMs,
            etaSeconds = etaSec
        )
    }
}
