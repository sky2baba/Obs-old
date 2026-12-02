package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class BroadcastForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        BroadcastSessionManager.ensureInitialized(applicationContext)
        acquireLocks()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        acquireLocks()
        when (intent?.action) {
            ACTION_STOP -> {
                BroadcastSessionManager.stopStreaming(applicationContext, clearRecovery = true)
                releaseLocks()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SWITCH_SCENE -> {
                val sceneId = intent.getStringExtra(EXTRA_SCENE_ID)
                if (!sceneId.isNullOrBlank()) {
                    BroadcastSessionManager.switchActiveScene(sceneId)
                }
            }
            ACTION_NEXT_SCENE -> {
                BroadcastSessionManager.switchToNextScene()
            }
            ACTION_START, ACTION_UPDATE -> {
                val statusText = intent.getStringExtra(EXTRA_STATUS) ?: "Live stream running"
                val hasCamera = intent.getBooleanExtra(EXTRA_HAS_CAMERA, false)
                val hasMic = intent.getBooleanExtra(EXTRA_HAS_MIC, false)
                ensureChannel()
                val notification = buildNotification(statusText)
                startCompatForeground(notification, hasCamera, hasMic)
            }
            null -> {
                // OS restarted START_STICKY service after process eviction
                ensureChannel()
                startCompatForeground(buildNotification("Reconnecting live broadcast..."), false, false)
                serviceScope.launch {
                    BroadcastSessionManager.attemptRecoveryStart(applicationContext)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun acquireLocks() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OBSStudio::BroadcastWakeLock").apply {
                    setReferenceCounted(false)
                    acquire(12 * 3600 * 1000L)
                }
            }
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "OBSStudio::BroadcastWifiLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wakeLock = null
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    private fun startCompatForeground(
        notification: Notification,
        hasCamera: Boolean,
        hasMic: Boolean
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            val canUseCam = hasCamera && ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            val canUseMic = hasMic && ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (canUseCam && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            if (canUseMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            if (types == 0) {
                types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
            try {
                startForeground(NOTIFICATION_ID, notification, types)
            } catch (_: Throwable) {
                try {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } catch (_: Throwable) {
                    runCatching { startForeground(NOTIFICATION_ID, notification) }
                }
            }
        } else {
            runCatching { startForeground(NOTIFICATION_ID, notification) }
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "OBS Studio Live Stream",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps multi-platform live streaming running in the background"
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, BroadcastForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("OBS Studio Android")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPendingIntent)

        // Add quick scene switch buttons directly inside the ongoing notification (Play-compliant)
        val scenes = BroadcastSessionManager.getCurrentScenesSnapshot()
        val activeId = BroadcastSessionManager.getActiveSceneId()
        if (scenes.size > 1) {
            val quickScenes = scenes.take(2)
            quickScenes.forEachIndexed { idx, scene ->
                val switchIntent = Intent(this, BroadcastForegroundService::class.java).apply {
                    action = ACTION_SWITCH_SCENE
                    putExtra(EXTRA_SCENE_ID, scene.id)
                }
                val pi = PendingIntent.getService(
                    this,
                    10 + idx,
                    switchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val label = if (scene.id == activeId) "● ${scene.name}" else scene.name
                builder.addAction(0, label, pi)
            }
            if (scenes.size > 2) {
                val nextIntent = Intent(this, BroadcastForegroundService::class.java).apply {
                    action = ACTION_NEXT_SCENE
                }
                val nextPi = PendingIntent.getService(
                    this,
                    19,
                    nextIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(0, "Next Scene", nextPi)
            }
        }

        builder.addAction(0, "Stop Stream", stopPendingIntent)
        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "obs_broadcast_channel"
        private const val NOTIFICATION_ID = 1042
        private const val ACTION_START = "com.example.action.START_BROADCAST"
        private const val ACTION_UPDATE = "com.example.action.UPDATE_BROADCAST"
        const val ACTION_SWITCH_SCENE = "com.example.action.SWITCH_SCENE"
        const val ACTION_NEXT_SCENE = "com.example.action.NEXT_SCENE"
        const val ACTION_STOP = "com.example.action.STOP_BROADCAST"
        private const val EXTRA_STATUS = "extra_status"
        private const val EXTRA_HAS_CAMERA = "extra_has_camera"
        private const val EXTRA_HAS_MIC = "extra_has_mic"
        const val EXTRA_SCENE_ID = "extra_scene_id"

        fun startOrUpdate(
            context: Context,
            statusText: String,
            hasCamera: Boolean,
            hasMic: Boolean,
            scenes: List<com.example.model.ObsScene> = emptyList(),
            activeSceneId: String? = null
        ) {
            val intent = Intent(context, BroadcastForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_STATUS, statusText)
                putExtra(EXTRA_HAS_CAMERA, hasCamera)
                putExtra(EXTRA_HAS_MIC, hasMic)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, BroadcastForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
            }
        }
    }
}
