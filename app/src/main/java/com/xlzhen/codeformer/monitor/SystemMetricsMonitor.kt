package com.xlzhen.codeformer.monitor

import android.app.ActivityManager
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import com.xlzhen.codeformer.engine.RestorationEngineManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

import androidx.annotation.StringRes
import com.xlzhen.codeformer.R

enum class GpuMetricSource(@StringRes val labelRes: Int) {
    HARDWARE_SYSFS(R.string.gpu_source_sysfs),
    ENGINE_ACTIVITY(R.string.gpu_source_engine)
}

enum class ThermalLevel(@StringRes val labelRes: Int) {
    NORMAL(R.string.thermal_normal),
    LIGHT(R.string.thermal_light),
    MODERATE(R.string.thermal_moderate),
    SEVERE(R.string.thermal_severe),
    CRITICAL(R.string.thermal_critical)
}

data class HardwareMetricsSnapshot(
    val timestampMs: Long = System.currentTimeMillis(),
    val gpuUsagePercent: Float = 0f,
    val gpuSource: GpuMetricSource = GpuMetricSource.ENGINE_ACTIVITY,
    val gpuRendererName: String = "检测中...",
    val cpuUsagePercent: Float = 0f,
    val cpuFreqMhz: Int = 0,
    val systemRamUsedPercent: Float = 0f,
    val systemRamUsedGb: Float = 0f,
    val systemRamTotalGb: Float = 0f,
    val appMemoryMb: Float = 0f,
    val javaHeapMb: Float = 0f,
    val thermalLevel: ThermalLevel = ThermalLevel.NORMAL
)

class SystemMetricsMonitor(
    private val context: Context,
    private val engineManager: RestorationEngineManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollingJob: Job? = null

    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val _current = MutableStateFlow(HardwareMetricsSnapshot())
    val current: StateFlow<HardwareMetricsSnapshot> = _current.asStateFlow()

    private val _history = MutableStateFlow<List<HardwareMetricsSnapshot>>(emptyList())
    val history: StateFlow<List<HardwareMetricsSnapshot>> = _history.asStateFlow()

    private var gpuRendererName: String = "Unknown GPU"
    private var lastProcCpuTicks: Long = -1L
    private var lastSampleWallMs: Long = -1L
    private val clkTck: Long = runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(100L)
    private val cpuCores: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    private var cachedSysfsGpuReader: (() -> Float?)? = null
    private var sysfsProbed = false

    fun start(intervalMs: Long = 500L) {
        if (pollingJob?.isActive == true) return
        pollingJob = scope.launch {
            if (gpuRendererName == "Unknown GPU") {
                gpuRendererName = queryEglRendererName()
            }
            while (isActive) {
                val snapshot = collectSnapshot()
                _current.value = snapshot
                val updated = (_history.value + snapshot).takeLast(MAX_HISTORY_POINTS)
                _history.value = updated
                delay(intervalMs)
            }
        }
    }

    fun stop() {
        pollingJob?.cancel()
        pollingJob = null
    }

    private fun collectSnapshot(): HardwareMetricsSnapshot {
        val (gpuPct, gpuSource) = readGpuUsage()
        val cpuPct = readProcessCpuPercent()
        val cpuFreq = readPeakCpuFreqMhz()

        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val totalRamBytes = memInfo.totalMem.coerceAtLeast(1L)
        val availRamBytes = memInfo.availMem.coerceAtLeast(0L)
        val usedRamBytes = (totalRamBytes - availRamBytes).coerceAtLeast(0L)
        val systemRamPct = (usedRamBytes.toFloat() / totalRamBytes.toFloat() * 100f).coerceIn(0f, 100f)

        val pssKb = runCatching {
            val pids = intArrayOf(Process.myPid())
            val infos = activityManager.getProcessMemoryInfo(pids)
            if (infos.isNotEmpty()) infos[0].totalPss else Debug.getPss().toInt()
        }.getOrDefault(0)
        val appMemoryMb = pssKb / 1024f

        val rt = Runtime.getRuntime()
        val javaHeapMb = (rt.totalMemory() - rt.freeMemory()) / (1024f * 1024f)

        return HardwareMetricsSnapshot(
            timestampMs = System.currentTimeMillis(),
            gpuUsagePercent = gpuPct,
            gpuSource = gpuSource,
            gpuRendererName = gpuRendererName,
            cpuUsagePercent = cpuPct,
            cpuFreqMhz = cpuFreq,
            systemRamUsedPercent = systemRamPct,
            systemRamUsedGb = usedRamBytes / (1024f * 1024f * 1024f),
            systemRamTotalGb = totalRamBytes / (1024f * 1024f * 1024f),
            appMemoryMb = appMemoryMb,
            javaHeapMb = javaHeapMb,
            thermalLevel = readThermalLevel()
        )
    }

    private fun readGpuUsage(): Pair<Float, GpuMetricSource> {
        if (!sysfsProbed) {
            sysfsProbed = true
            cachedSysfsGpuReader = probeVendorGpuSysfsReader()
        }
        val sysfsVal = cachedSysfsGpuReader?.invoke()
        if (sysfsVal != null) {
            return sysfsVal.coerceIn(0f, 100f) to GpuMetricSource.HARDWARE_SYSFS
        }
        return engineManager.getEngineGpuActivityPercent(1000L) to GpuMetricSource.ENGINE_ACTIVITY
    }

    private fun probeVendorGpuSysfsReader(): (() -> Float?)? {
        // 1. Qualcomm Adreno gpubusy ("busy total")
        val adrenoBusy = File("/sys/class/kgsl/kgsl-3d0/gpubusy")
        if (adrenoBusy.canRead()) {
            val test = parseAdrenoBusy(adrenoBusy)
            if (test != null) return { parseAdrenoBusy(adrenoBusy) }
        }

        // 2. Qualcomm Adreno gpu_busy_percentage ("45 %")
        val adrenoPct = File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage")
        if (adrenoPct.canRead()) {
            val test = parseFirstFloat(adrenoPct)
            if (test != null) return { parseFirstFloat(adrenoPct) }
        }

        // 3. ARM Mali / MediaTek utilization
        val maliCandidates = listOf(
            "/sys/class/misc/mali0/device/utilization",
            "/proc/mali/utilization"
        )
        for (path in maliCandidates) {
            val f = File(path)
            if (f.canRead()) {
                val test = parseFirstFloat(f)
                if (test != null) return { parseFirstFloat(f) }
            }
        }
        return null
    }

    private fun parseAdrenoBusy(file: File): Float? = runCatching {
        val parts = file.readText().trim().split(Regex("\\s+"))
        if (parts.size >= 2) {
            val busy = parts[0].toFloatOrNull() ?: return@runCatching null
            val total = parts[1].toFloatOrNull() ?: return@runCatching null
            if (total > 0f) (busy / total * 100f).coerceIn(0f, 100f) else 0f
        } else {
            null
        }
    }.getOrNull()

    private fun parseFirstFloat(file: File): Float? = runCatching {
        val text = file.readText().trim()
        val match = Regex("(\\d+(?:\\.\\d+)?)").find(text)
        match?.groupValues?.get(1)?.toFloatOrNull()
    }.getOrNull()

    private fun readProcessCpuPercent(): Float {
        return runCatching {
            val statText = File("/proc/self/stat").readText()
            val closeParen = statText.lastIndexOf(')')
            if (closeParen < 0) return@runCatching 0f
            val fields = statText.substring(closeParen + 2).trim().split(Regex("\\s+"))
            // Field 14 (utime) is index 11 after comm, Field 15 (stime) is index 12
            val utime = fields[11].toLong()
            val stime = fields[12].toLong()
            val totalTicks = utime + stime
            val nowMs = SystemClock.elapsedRealtime()

            val pct = if (lastProcCpuTicks >= 0L && lastSampleWallMs > 0L) {
                val deltaTicks = (totalTicks - lastProcCpuTicks).coerceAtLeast(0L)
                val deltaSec = (nowMs - lastSampleWallMs) / 1000f
                if (deltaSec > 0.05f) {
                    val cpuSec = deltaTicks.toFloat() / clkTck.toFloat()
                    (cpuSec / (deltaSec * cpuCores) * 100f).coerceIn(0f, 100f)
                } else {
                    _current.value.cpuUsagePercent
                }
            } else {
                0f
            }

            lastProcCpuTicks = totalTicks
            lastSampleWallMs = nowMs
            pct
        }.getOrDefault(0f)
    }

    private fun readPeakCpuFreqMhz(): Int {
        var peakKhz = 0
        for (i in 0 until minOf(cpuCores, 8)) {
            val f = File("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq")
            if (f.canRead()) {
                val khz = runCatching { f.readText().trim().toIntOrNull() ?: 0 }.getOrDefault(0)
                if (khz > peakKhz) peakKhz = khz
            }
        }
        return peakKhz / 1000
    }

    private fun readThermalLevel(): ThermalLevel {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalLevel.NORMAL
        return when (powerManager.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> ThermalLevel.NORMAL
            PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.LIGHT
            PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
            PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalLevel.CRITICAL
            else -> ThermalLevel.NORMAL
        }
    }

    private fun queryEglRendererName(): String {
        return runCatching {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return@runCatching "Android GPU"
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
                return@runCatching "Android GPU"
            }

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0)
            val config = configs[0] ?: run {
                EGL14.eglTerminate(display)
                return@runCatching "Android GPU"
            }

            val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            val eglContext = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
            val surfaceAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            val surface = EGL14.eglCreatePbufferSurface(display, config, surfaceAttribs, 0)

            EGL14.eglMakeCurrent(display, surface, surface, eglContext)
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: "Android GPU"

            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, eglContext)
            EGL14.eglTerminate(display)
            renderer
        }.getOrDefault("Android GPU")
    }

    companion object {
        private const val MAX_HISTORY_POINTS = 60
    }
}
