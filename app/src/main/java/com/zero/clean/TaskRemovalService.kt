package com.zero.clean

import android.app.Service
import android.content.Intent
import android.os.IBinder

class TaskRemovalService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        MaintenanceAccessibilityService.cancelBatch(returnToApp = false)
        MaintenanceAccessibilityService.disableIfRunning()
        stopSelf()
    }
}