package com.xlzhen.codeformer.engine

import android.graphics.Bitmap

enum class ComputeBackend(val id: Int, val displayName: String, val shortLabel: String) {
    GPU_OPENCL(1, "GPU (OpenCL)", "OpenCL"),
    GPU_VULKAN(2, "GPU (Vulkan)", "Vulkan"),
    CPU(0, "CPU (Fallback)", "CPU");

    companion object {
        fun fromId(id: Int): ComputeBackend = entries.firstOrNull { it.id == id } ?: CPU
    }
}

data class RestorationResult(
    val bitmap: Bitmap,
    val inferenceTimeMs: Long,
    val totalTimeMs: Long,
    val actualBackend: ComputeBackend,
    val facesDetected: Int,
    val isFp16: Boolean
)

interface FaceRestorationEngine {
    val engineName: String
    val actualBackend: ComputeBackend
    val isReady: Boolean

    fun restoreFace512(input512: Bitmap, fidelityWeight: Float = 0.7f): Pair<Bitmap, Long>
    fun release()
}
