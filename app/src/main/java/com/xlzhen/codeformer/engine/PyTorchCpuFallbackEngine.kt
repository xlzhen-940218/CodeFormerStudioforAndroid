package com.xlzhen.codeformer.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import org.pytorch.IValue
import org.pytorch.LiteModuleLoader
import org.pytorch.MemoryFormat
import org.pytorch.Module
import org.pytorch.torchvision.TensorImageUtils

class PyTorchCpuFallbackEngine(modelPath: String) : FaceRestorationEngine {

    private var module: Module? = LiteModuleLoader.load(modelPath)

    override val engineName: String = "PyTorch Lite (XNNPACK)"
    override val actualBackend: ComputeBackend = ComputeBackend.CPU
    override val isReady: Boolean
        get() = module != null

    override fun restoreFace512(input512: Bitmap, fidelityWeight: Float): Pair<Bitmap, Long> {
        val loadedModule = checkNotNull(module) { "PyTorchCpuFallbackEngine has been released" }
        val sizedBitmap = if (input512.width == 512 && input512.height == 512 &&
            input512.config == Bitmap.Config.ARGB_8888
        ) {
            input512
        } else {
            Bitmap.createScaledBitmap(input512, 512, 512, true)
                .copy(Bitmap.Config.ARGB_8888, false)
        }

        val startMs = SystemClock.elapsedRealtime()
        val inputTensor = TensorImageUtils.bitmapToFloat32Tensor(
            sizedBitmap,
            floatArrayOf(0.5f, 0.5f, 0.5f),
            floatArrayOf(0.5f, 0.5f, 0.5f),
            MemoryFormat.CHANNELS_LAST
        )
        val outputValue = loadedModule.forward(IValue.from(inputTensor))
        val tensors = outputValue.toTuple()
        val floatArray = tensors[0].toTensor().dataAsFloatArray
        val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)

        if (sizedBitmap !== input512) {
            sizedBitmap.recycle()
        }

        val outBitmap = floatArrayToBitmap(floatArray, 512, 512)
        return outBitmap to elapsedMs
    }

    private fun floatArrayToBitmap(floatArray: FloatArray, width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val hw = width * height
        val pixels = IntArray(hw)
        for (i in 0 until hw) {
            val r = clampToByte(floatArray[i])
            val g = clampToByte(floatArray[i + hw])
            val b = clampToByte(floatArray[i + 2 * hw])
            pixels[i] = Color.rgb(r, g, b)
        }
        bmp.setPixels(pixels, 0, width, 0, 0, width, height)
        return bmp
    }

    private fun clampToByte(v: Float): Int {
        val clamped = v.coerceIn(-1f, 1f)
        return ((clamped * 0.5f + 0.5f) * 255f + 0.5f).toInt().coerceIn(0, 255)
    }

    override fun release() {
        module?.destroy()
        module = null
    }
}
