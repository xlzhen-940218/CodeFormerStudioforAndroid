package com.xlzhen.codeformer.engine

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentLinkedDeque

data class EngineConfig(
    val preferredBackend: ComputeBackend = ComputeBackend.GPU_OPENCL,
    val useFp16: Boolean = true,
    val autoFaceDetection: Boolean = true,
    val fidelityWeight: Float = 0.7f,
    val cpuThreads: Int = 4
)

data class ModelInventoryStatus(
    val hasMnnModel: Boolean = false,
    val mnnModelPath: String? = null,
    val mnnModelSizeMb: Float = 0f,
    val hasPtlModel: Boolean = false,
    val ptlModelPath: String? = null,
    val ptlModelSizeMb: Float = 0f,
    val activeEngineName: String = "未加载",
    val actualBackend: ComputeBackend = ComputeBackend.CPU,
    val isReady: Boolean = false,
    val statusMessage: String = "等待初始化"
)

class RestorationEngineManager(private val context: Context) {

    private val mutex = Mutex()
    private var currentEngine: FaceRestorationEngine? = null
    private val aligner = FaceAlignerAndBlender()

    private val _config = MutableStateFlow(EngineConfig())
    val config: StateFlow<EngineConfig> = _config.asStateFlow()

    private val _status = MutableStateFlow(ModelInventoryStatus())
    val status: StateFlow<ModelInventoryStatus> = _status.asStateFlow()

    // Rolling window of recent GPU inference intervals [startMs, endMs] for Tier-2 GPU activity telemetry
    private data class GpuWindow(val startMs: Long, val endMs: Long)
    private val gpuActivityWindows = ConcurrentLinkedDeque<GpuWindow>()
    @Volatile
    private var activeGpuInferenceStartMs: Long = 0L

    private val modelsDir: File by lazy {
        File(context.filesDir, "models").apply { mkdirs() }
    }

    suspend fun ensureInitialized(newConfig: EngineConfig = _config.value) = withContext(Dispatchers.IO) {
        mutex.withLock {
            _config.value = newConfig
            prepareModelsFromAssetsIfNeeded()

            val mnnFile = findMnnModelFile()
            val ptlFile = findPtlModelFile()

            currentEngine?.release()
            currentEngine = null

            var statusMsg: String
            if (mnnFile != null && MnnGpuEngine.nativeLibraryLoaded) {
                val cacheFile = File(context.cacheDir, "mnn_gpu_shader.cache").absolutePath
                var engine = MnnGpuEngine(
                    modelPath = mnnFile.absolutePath,
                    cachePath = cacheFile,
                    requestedBackend = newConfig.preferredBackend,
                    useFp16 = newConfig.useFp16,
                    numThreads = newConfig.cpuThreads
                )
                // If user requested OpenCL but device doesn't expose OpenCL (e.g. Pixel), auto-try Vulkan GPU
                if (engine.isReady &&
                    newConfig.preferredBackend == ComputeBackend.GPU_OPENCL &&
                    engine.actualBackend == ComputeBackend.CPU
                ) {
                    engine.release()
                    engine = MnnGpuEngine(
                        modelPath = mnnFile.absolutePath,
                        cachePath = cacheFile,
                        requestedBackend = ComputeBackend.GPU_VULKAN,
                        useFp16 = newConfig.useFp16,
                        numThreads = newConfig.cpuThreads
                    )
                }
                if (engine.isReady) {
                    currentEngine = engine
                    statusMsg = "MNN 引擎就绪 · ${engine.actualBackend.displayName}" +
                        if (newConfig.useFp16) " (FP16)" else " (FP32)"
                } else {
                    engine.release()
                    statusMsg = "MNN 初始化失败，尝试回退 PyTorch CPU"
                }
            } else if (mnnFile == null) {
                statusMsg = "未检测到 .mnn GPU 模型，当前使用内置 .ptl CPU 兜底"
            } else {
                statusMsg = "MNN 原生库加载失败，使用 PyTorch CPU 兜底"
            }

            if (currentEngine == null && ptlFile != null) {
                try {
                    val fallback = PyTorchCpuFallbackEngine(ptlFile.absolutePath)
                    currentEngine = fallback
                    statusMsg = if (mnnFile == null) {
                        "已启用 CPU 兜底 (codeformer.ptl)；导入 codeformer_fp16.mnn 后可开启 GPU 加速"
                    } else {
                        "GPU 初始化受限，已自动降级为 PyTorch CPU"
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "PyTorch fallback init failed", t)
                    statusMsg = "模型加载失败: ${t.message}"
                }
            }

            _status.value = ModelInventoryStatus(
                hasMnnModel = mnnFile != null,
                mnnModelPath = mnnFile?.absolutePath,
                mnnModelSizeMb = mnnFile?.let { it.length() / (1024f * 1024f) } ?: 0f,
                hasPtlModel = ptlFile != null,
                ptlModelPath = ptlFile?.absolutePath,
                ptlModelSizeMb = ptlFile?.let { it.length() / (1024f * 1024f) } ?: 0f,
                activeEngineName = currentEngine?.engineName ?: "未加载",
                actualBackend = currentEngine?.actualBackend ?: ComputeBackend.CPU,
                isReady = currentEngine?.isReady == true,
                statusMessage = statusMsg
            )
        }
    }

    suspend fun updateConfig(transform: (EngineConfig) -> EngineConfig) {
        val updated = transform(_config.value)
        val needsReload = updated.preferredBackend != _config.value.preferredBackend ||
            updated.useFp16 != _config.value.useFp16 ||
            updated.cpuThreads != _config.value.cpuThreads
        if (needsReload) {
            ensureInitialized(updated)
        } else {
            _config.value = updated
        }
    }

    suspend fun importModel(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = queryFileName(uri).lowercase()
            val isPtl = when {
                displayName.endsWith(".ptl") || displayName.endsWith(".pt") -> true
                displayName.endsWith(".mnn") -> false
                else -> isZipArchiveHeader(uri)
            }

            val dest = if (isPtl) {
                File(context.filesDir, "codeformer.ptl")
            } else {
                File(modelsDir, "codeformer_fp16.mnn")
            }
            val tmp = File(dest.parentFile, "${dest.name}.tmp")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output, bufferSize = 65536)
                }
            } ?: error("Cannot read selected model file")
            if (dest.exists()) dest.delete()
            check(tmp.renameTo(dest)) { "Failed to save model file" }
            ensureInitialized(_config.value)
            dest
        }
    }

    private fun queryFileName(uri: Uri): String {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        }
        return uri.lastPathSegment ?: ""
    }

    private fun isZipArchiveHeader(uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val b0 = input.read()
                val b1 = input.read()
                b0 == 0x50 && b1 == 0x4B // 'PK'
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun restoreBitmap(source: Bitmap): RestorationResult = withContext(Dispatchers.Default) {
        val cfg = _config.value
        val totalStart = SystemClock.elapsedRealtime()
        val engine = mutex.withLock {
            currentEngine ?: error("推理引擎未就绪，请检查模型文件")
        }

        val (restoredBitmap, inferenceMs, facesDetected) = aligner.restorePhoto(
            source = source,
            autoDetectFaces = cfg.autoFaceDetection,
            fidelityWeight = cfg.fidelityWeight
        ) { face512, weight ->
            val isGpu = engine.actualBackend != ComputeBackend.CPU
            val infStart = SystemClock.elapsedRealtime()
            if (isGpu) activeGpuInferenceStartMs = infStart
            try {
                val result = engine.restoreFace512(face512, weight)
                val infEnd = SystemClock.elapsedRealtime()
                if (isGpu) {
                    recordGpuActivity(infStart, infEnd)
                }
                result
            } finally {
                if (isGpu) activeGpuInferenceStartMs = 0L
            }
        }

        val totalMs = (SystemClock.elapsedRealtime() - totalStart).coerceAtLeast(1L)
        RestorationResult(
            bitmap = restoredBitmap,
            inferenceTimeMs = inferenceMs,
            totalTimeMs = totalMs,
            actualBackend = engine.actualBackend,
            facesDetected = facesDetected,
            isFp16 = cfg.useFp16 && engine is MnnGpuEngine
        )
    }

    private fun recordGpuActivity(startMs: Long, endMs: Long) {
        gpuActivityWindows.addLast(GpuWindow(startMs, endMs))
        val cutoff = endMs - 3000L
        while (true) {
            val head = gpuActivityWindows.peekFirst() ?: break
            if (head.endMs < cutoff) {
                gpuActivityWindows.pollFirst()
            } else {
                break
            }
        }
    }

    /**
     * Tier-2 GPU activity percentage over the last [windowMs] milliseconds.
     */
    fun getEngineGpuActivityPercent(windowMs: Long = 1000L): Float {
        val now = SystemClock.elapsedRealtime()
        val windowStart = now - windowMs
        var busyMs = 0L
        for (w in gpuActivityWindows) {
            val overlapStart = maxOf(w.startMs, windowStart)
            val overlapEnd = minOf(w.endMs, now)
            if (overlapEnd > overlapStart) {
                busyMs += (overlapEnd - overlapStart)
            }
        }
        val inFlightStart = activeGpuInferenceStartMs
        if (inFlightStart > 0L) {
            val overlapStart = maxOf(inFlightStart, windowStart)
            if (now > overlapStart) {
                busyMs += (now - overlapStart)
            }
        }
        return ((busyMs.toFloat() / windowMs.toFloat()) * 100f).coerceIn(0f, 100f)
    }

    private fun prepareModelsFromAssetsIfNeeded() {
        val assetNames = runCatching { context.assets.list("")?.toSet() ?: emptySet() }
            .getOrDefault(emptySet())

        listOf("codeformer_fp16.mnn", "codeformer.mnn").forEach { name ->
            if (assetNames.contains(name)) {
                val target = File(modelsDir, name)
                if (!target.exists()) {
                    copyAssetToFile(name, target)
                }
            }
        }

        val legacyPtl = File(context.filesDir, "codeformer.ptl")
        if (assetNames.contains("codeformer.ptl") && !legacyPtl.exists()) {
            copyAssetToFile("codeformer.ptl", legacyPtl)
        }
    }

    private fun copyAssetToFile(assetName: String, dest: File) {
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        context.assets.open(assetName).use { input ->
            FileOutputStream(tmp).use { output ->
                input.copyTo(output, bufferSize = 65536)
            }
        }
        if (dest.exists()) dest.delete()
        tmp.renameTo(dest)
    }

    private fun findMnnModelFile(): File? {
        val candidates = listOf(
            File(modelsDir, "codeformer_fp16.mnn"),
            File(modelsDir, "codeformer.mnn"),
            File(context.filesDir, "codeformer_fp16.mnn"),
            File(context.filesDir, "codeformer.mnn")
        )
        return candidates.firstOrNull { it.exists() && it.length() > 1024 }
    }

    private fun findPtlModelFile(): File? {
        val candidates = listOf(
            File(context.filesDir, "codeformer.ptl"),
            File(modelsDir, "codeformer.ptl")
        )
        return candidates.firstOrNull { it.exists() && it.length() > 1024 }
    }

    fun release() {
        currentEngine?.release()
        currentEngine = null
        aligner.close()
    }

    companion object {
        private const val TAG = "RestorationEngineMgr"
    }
}
