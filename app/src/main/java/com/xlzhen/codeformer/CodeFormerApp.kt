package com.xlzhen.codeformer

import android.app.Application
import com.xlzhen.codeformer.batch.BatchRepository
import com.xlzhen.codeformer.engine.RestorationEngineManager
import com.xlzhen.codeformer.monitor.SystemMetricsMonitor

class CodeFormerApp : Application() {

    lateinit var engineManager: RestorationEngineManager
        private set

    lateinit var metricsMonitor: SystemMetricsMonitor
        private set

    lateinit var batchRepository: BatchRepository
        private set

    override fun onCreate() {
        super.onCreate()
        engineManager = RestorationEngineManager(this)
        metricsMonitor = SystemMetricsMonitor(this, engineManager)
        batchRepository = BatchRepository(this)
    }

    override fun onTerminate() {
        metricsMonitor.stop()
        engineManager.release()
        super.onTerminate()
    }
}
