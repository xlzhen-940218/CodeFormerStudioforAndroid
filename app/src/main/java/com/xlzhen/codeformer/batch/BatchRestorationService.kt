package com.xlzhen.codeformer.batch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.xlzhen.codeformer.CodeFormerApp
import com.xlzhen.codeformer.MainActivity
import com.xlzhen.codeformer.R
import com.xlzhen.codeformer.engine.ComputeBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground Service hosting all CodeFormer model initialization, backend switching,
 * and batch inference so the process is protected from background kills by the OS.
 */
class BatchRestorationService : LifecycleService() {

    private var workerJob: Job? = null
    private var engineJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val app: CodeFormerApp
        get() = application as CodeFormerApp

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CodeFormer::BatchInferenceLock")
        app.metricsMonitor.start(500L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        ensureForeground(getString(R.string.notif_starting))

        when (intent?.action) {
            ACTION_INIT_ENGINE -> initEngineInService()
            ACTION_SWITCH_BACKEND -> {
                val backendId = intent.getIntExtra(EXTRA_BACKEND_ID, ComputeBackend.GPU_OPENCL.id)
                switchBackendInService(ComputeBackend.fromId(backendId))
            }
            ACTION_SET_FP16 -> {
                val enabled = intent.getBooleanExtra(EXTRA_FP16, true)
                setFp16InService(enabled)
            }
            ACTION_IMPORT_MODEL -> {
                val uriStr = intent.getStringExtra(EXTRA_MODEL_URI)
                if (!uriStr.isNullOrEmpty()) {
                    importModelInService(Uri.parse(uriStr))
                }
            }
            ACTION_START -> startProcessing()
            ACTION_PAUSE -> pauseProcessing()
            ACTION_RESUME -> resumeProcessing()
            ACTION_CANCEL -> cancelProcessing()
            ACTION_STOP_SERVICE -> stopServiceCompletely()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        workerJob?.cancel()
        engineJob?.cancel()
        app.metricsMonitor.stop()
        super.onDestroy()
    }

    private fun initEngineInService() {
        if (engineJob?.isActive == true) return
        engineJob = lifecycleScope.launch(Dispatchers.IO) {
            updateNotification(getString(R.string.notif_loading_model))
            app.engineManager.ensureInitialized()
            val st = app.engineManager.status.value
            updateNotification(getString(R.string.notif_ready, st.actualBackend.displayName))
        }
    }

    private fun switchBackendInService(backend: ComputeBackend) {
        engineJob?.cancel()
        engineJob = lifecycleScope.launch(Dispatchers.IO) {
            updateNotification(getString(R.string.notif_switching, backend.displayName))
            app.engineManager.updateConfig { it.copy(preferredBackend = backend) }
            val st = app.engineManager.status.value
            updateNotification(getString(R.string.notif_ready, st.actualBackend.displayName))
        }
    }

    private fun setFp16InService(enabled: Boolean) {
        engineJob?.cancel()
        engineJob = lifecycleScope.launch(Dispatchers.IO) {
            app.engineManager.updateConfig { it.copy(useFp16 = enabled) }
            val st = app.engineManager.status.value
            updateNotification(getString(R.string.notif_ready, st.actualBackend.displayName))
        }
    }

    private fun importModelInService(uri: Uri) {
        engineJob?.cancel()
        engineJob = lifecycleScope.launch(Dispatchers.IO) {
            updateNotification(getString(R.string.notif_importing))
            app.engineManager.importModel(uri)
            val st = app.engineManager.status.value
            updateNotification(getString(R.string.notif_ready, st.actualBackend.displayName))
        }
    }

    private fun startProcessing() {
        app.batchRepository.setRunningState(running = true, paused = false)
        ensureForeground(getString(R.string.notif_preparing))

        if (workerJob?.isActive == true) return
        workerJob = lifecycleScope.launch(Dispatchers.Default) {
            acquireWakeLock()
            try {
                app.engineManager.ensureInitialized()
                val repo = app.batchRepository

                while (isActive) {
                    if (repo.isPaused.value) {
                        updateNotification(getString(R.string.notif_paused))
                        delay(350)
                        continue
                    }

                    val next = repo.nextQueuedItem() ?: break
                    repo.updateItem(next.id) {
                        it.copy(status = TaskStatus.PROCESSING, errorMessage = null)
                    }

                    val summary = repo.summary.value
                    val currentIndex = summary.completed + summary.failed + 1
                    val backendLabel = app.engineManager.status.value.actualBackend.shortLabel
                    updateNotification(
                        text = getString(R.string.notif_progress, currentIndex, summary.total, backendLabel),
                        progress = currentIndex - 1,
                        max = summary.total
                    )

                    runCatching {
                        val srcBitmap = repo.decodeSourceBitmap(next)
                        val width = srcBitmap.width
                        val height = srcBitmap.height
                        val result = app.engineManager.restoreBitmap(srcBitmap)
                        srcBitmap.recycle()

                        val outPath = repo.saveRestoredBitmapToCache(next.id, result.bitmap)
                        result.bitmap.recycle()

                        repo.updateItem(next.id) {
                            it.copy(
                                status = TaskStatus.SUCCESS,
                                outputFilePath = outPath,
                                inferenceTimeMs = result.inferenceTimeMs,
                                totalTimeMs = result.totalTimeMs,
                                usedBackend = result.actualBackend,
                                facesDetected = result.facesDetected,
                                width = width,
                                height = height
                            )
                        }
                    }.onFailure { err ->
                        Log.e(TAG, "Failed to restore ${next.displayName}", err)
                        repo.updateItem(next.id) {
                            it.copy(
                                status = TaskStatus.FAILED,
                                errorMessage = err.message ?: "推理失败"
                            )
                        }
                    }
                }
            } finally {
                releaseWakeLock()
                app.batchRepository.setRunningState(running = false, paused = false)
                val finalSummary = app.batchRepository.summary.value
                val backend = app.engineManager.status.value.actualBackend.shortLabel
                updateNotification(
                    text = if (finalSummary.total > 0) {
                        getString(R.string.notif_done, finalSummary.completed, finalSummary.total, backend)
                    } else {
                        getString(R.string.notif_idle_protected, backend)
                    }
                )
            }
        }
    }

    private fun pauseProcessing() {
        releaseWakeLock()
        app.batchRepository.setRunningState(running = true, paused = true)
        updateNotification(getString(R.string.notif_paused))
    }

    private fun resumeProcessing() {
        app.batchRepository.setRunningState(running = true, paused = false)
        if (workerJob?.isActive != true) {
            startProcessing()
        } else {
            acquireWakeLock()
        }
    }

    private fun cancelProcessing() {
        workerJob?.cancel()
        workerJob = null
        releaseWakeLock()
        app.batchRepository.resetProcessingToQueued()
        app.batchRepository.setRunningState(running = false, paused = false)
        val backend = app.engineManager.status.value.actualBackend.shortLabel
        updateNotification(getString(R.string.notif_cancelled, backend))
    }

    private fun stopServiceCompletely() {
        workerJob?.cancel()
        engineJob?.cancel()
        releaseWakeLock()
        app.batchRepository.resetProcessingToQueued()
        app.batchRepository.setRunningState(running = false, paused = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(30 * 60 * 1000L)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
    }

    private fun ensureForeground(text: String) {
        val notification = buildNotification(getString(R.string.notif_title), text, 0, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String, progress: Int = 0, max: Int = 0) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(getString(R.string.notif_title), text, progress, max))
    }

    private fun buildNotification(
        contentTitle: String,
        contentText: String,
        progress: Int,
        max: Int
    ): Notification {
        val launchIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BatchRestorationService::class.java).apply { action = ACTION_STOP_SERVICE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(contentTitle)
            .setContentText(contentText)
            .setContentIntent(launchIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.notif_action_stop), stopIntent)

        if (max > 0) {
            builder.setProgress(max, progress, false)
        }
        return builder.build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "BatchRestorationSvc"
        private const val CHANNEL_ID = "codeformer_batch_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_INIT_ENGINE = "com.xlzhen.codeformer.action.INIT_ENGINE"
        const val ACTION_SWITCH_BACKEND = "com.xlzhen.codeformer.action.SWITCH_BACKEND"
        const val ACTION_SET_FP16 = "com.xlzhen.codeformer.action.SET_FP16"
        const val ACTION_IMPORT_MODEL = "com.xlzhen.codeformer.action.IMPORT_MODEL"
        const val ACTION_START = "com.xlzhen.codeformer.action.START_BATCH"
        const val ACTION_PAUSE = "com.xlzhen.codeformer.action.PAUSE_BATCH"
        const val ACTION_RESUME = "com.xlzhen.codeformer.action.RESUME_BATCH"
        const val ACTION_CANCEL = "com.xlzhen.codeformer.action.CANCEL_BATCH"
        const val ACTION_STOP_SERVICE = "com.xlzhen.codeformer.action.STOP_SERVICE"

        const val EXTRA_BACKEND_ID = "extra_backend_id"
        const val EXTRA_FP16 = "extra_fp16"
        const val EXTRA_MODEL_URI = "extra_model_uri"

        fun sendAction(
            context: Context,
            action: String,
            configureIntent: (Intent.() -> Unit)? = null
        ) {
            val intent = Intent(context, BatchRestorationService::class.java).apply {
                this.action = action
                configureIntent?.invoke(this)
            }
            context.startForegroundService(intent)
        }
    }
}
