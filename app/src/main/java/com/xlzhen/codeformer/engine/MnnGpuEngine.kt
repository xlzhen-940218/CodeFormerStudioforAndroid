package com.xlzhen.codeformer.engine

import android.graphics.Bitmap
import android.util.Log

class MnnGpuEngine(
    modelPath: String,
    cachePath: String,
    requestedBackend: ComputeBackend,
    private val useFp16: Boolean,
    numThreads: Int = 4
) : FaceRestorationEngine {

    private var nativeHandle: Long = 0L

    override val engineName: String = "MNN"
    override var actualBackend: ComputeBackend = ComputeBackend.CPU
        private set

    override val isReady: Boolean
        get() = nativeHandle != 0L

    init {
        if (nativeLibraryLoaded) {
            nativeHandle = nativeCreateEngine(
                modelPath = modelPath,
                cachePath = cachePath,
                backendType = requestedBackend.id,
                useFp16 = useFp16,
                numThreads = numThreads
            )
            if (nativeHandle != 0L) {
                actualBackend = ComputeBackend.fromId(nativeGetActualBackend(nativeHandle))
            }
        }
    }

    override fun restoreFace512(input512: Bitmap, fidelityWeight: Float): Pair<Bitmap, Long> {
        check(nativeHandle != 0L) { "MnnGpuEngine is not initialized" }
        val normalizedInput = if (input512.config == Bitmap.Config.ARGB_8888 &&
            input512.width == 512 && input512.height == 512
        ) {
            input512
        } else {
            Bitmap.createScaledBitmap(input512, 512, 512, true)
                .copy(Bitmap.Config.ARGB_8888, false)
        }

        val outputBitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val ok = nativeRunInference(nativeHandle, normalizedInput, outputBitmap, fidelityWeight)
        if (normalizedInput !== input512) {
            normalizedInput.recycle()
        }
        check(ok) { "MNN inference failed on backend $actualBackend" }

        val inferenceUs = nativeGetLastInferenceTimeUs(nativeHandle)
        return outputBitmap to (inferenceUs / 1000L).coerceAtLeast(1L)
    }

    override fun release() {
        if (nativeHandle != 0L) {
            nativeReleaseEngine(nativeHandle)
            nativeHandle = 0L
        }
    }

    private external fun nativeCreateEngine(
        modelPath: String,
        cachePath: String,
        backendType: Int,
        useFp16: Boolean,
        numThreads: Int
    ): Long

    private external fun nativeGetActualBackend(handle: Long): Int
    private external fun nativeGetLastInferenceTimeUs(handle: Long): Long
    private external fun nativeRunInference(
        handle: Long,
        inputBitmap: Bitmap,
        outputBitmap: Bitmap,
        fidelityWeight: Float
    ): Boolean

    private external fun nativeReleaseEngine(handle: Long)

    companion object {
        private const val TAG = "MnnGpuEngine"
        val nativeLibraryLoaded: Boolean = try {
            System.loadLibrary("MNN")
            System.loadLibrary("codeformer_mnn")
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to load MNN native libraries", t)
            false
        }
    }
}
