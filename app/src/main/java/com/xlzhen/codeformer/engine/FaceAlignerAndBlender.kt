package com.xlzhen.codeformer.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class FaceAlignerAndBlender {

    private val detector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setMinFaceSize(0.08f)
            .build()
        FaceDetection.getClient(options)
    }

    suspend fun detectFaces(bitmap: Bitmap): List<Face> = suspendCancellableCoroutine { cont ->
        val image = InputImage.fromBitmap(bitmap, 0)
        detector.process(image)
            .addOnSuccessListener { faces ->
                if (cont.isActive) cont.resume(faces)
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume(emptyList())
            }
    }

    /**
     * Restores all detected faces in [source] and blends them back seamlessly.
     * If [autoDetectFaces] is false or no faces are detected, treats the whole image as a portrait crop.
     */
    suspend fun restorePhoto(
        source: Bitmap,
        autoDetectFaces: Boolean,
        fidelityWeight: Float,
        restore512: (Bitmap, Float) -> Pair<Bitmap, Long>
    ): Triple<Bitmap, Long, Int> {
        val faces = if (autoDetectFaces) detectFaces(source) else emptyList()

        if (faces.isEmpty()) {
            val (restored512, infMs) = restore512(source, fidelityWeight)
            val finalBitmap = if (source.width == 512 && source.height == 512) {
                restored512
            } else {
                val scaled = Bitmap.createScaledBitmap(restored512, source.width, source.height, true)
                restored512.recycle()
                scaled
            }
            return Triple(finalBitmap, infMs, 0)
        }

        val resultBitmap = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(resultBitmap)
        var totalInferenceMs = 0L

        for (face in faces) {
            val cropRect = expandFaceBoxToSquare(face.boundingBox, source.width, source.height)
            if (cropRect.width() < 24 || cropRect.height() < 24) continue

            val faceCrop = Bitmap.createBitmap(
                source,
                cropRect.left,
                cropRect.top,
                cropRect.width(),
                cropRect.height()
            )
            val face512 = if (faceCrop.width == 512 && faceCrop.height == 512) {
                faceCrop
            } else {
                Bitmap.createScaledBitmap(faceCrop, 512, 512, true).also { faceCrop.recycle() }
            }

            val (restored512, infMs) = restore512(face512, fidelityWeight)
            face512.recycle()
            totalInferenceMs += infMs

            val featheredFace = applyFeatheredMask(restored512, cropRect.width(), cropRect.height())
            restored512.recycle()

            canvas.drawBitmap(
                featheredFace,
                null,
                RectF(cropRect),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            )
            featheredFace.recycle()
        }

        return Triple(resultBitmap, totalInferenceMs, faces.size)
    }

    private fun expandFaceBoxToSquare(box: Rect, imgW: Int, imgH: Int): Rect {
        val cx = box.exactCenterX()
        val cy = box.exactCenterY() - box.height() * 0.06f
        val size = max(box.width(), box.height()) * 1.48f
        val half = size / 2f

        val left = max(0, (cx - half).roundToInt())
        val top = max(0, (cy - half).roundToInt())
        val right = min(imgW, (cx + half).roundToInt())
        val bottom = min(imgH, (cy + half).roundToInt())
        return Rect(left, top, right, bottom)
    }

    private fun applyFeatheredMask(src512: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val scaled = if (targetW == 512 && targetH == 512) {
            src512.copy(Bitmap.Config.ARGB_8888, true)
        } else {
            Bitmap.createScaledBitmap(src512, targetW, targetH, true)
        }

        val masked = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(masked)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        val cx = targetW / 2f
        val cy = targetH / 2f
        val radius = max(targetW, targetH) * 0.52f
        val matrix = Matrix()
        matrix.setScale(targetW / (radius * 2f), targetH / (radius * 2f), cx, cy)

        val gradient = RadialGradient(
            cx,
            cy,
            radius,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0x00FFFFFF),
            floatArrayOf(0f, 0.72f, 1.0f),
            Shader.TileMode.CLAMP
        )
        gradient.setLocalMatrix(matrix)
        paint.shader = gradient
        canvas.drawRect(0f, 0f, targetW.toFloat(), targetH.toFloat(), paint)

        paint.shader = null
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        scaled.recycle()

        return masked
    }

    fun close() {
        detector.close()
    }
}
