package com.concorde.os.host.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.concorde.os.host.ConcordeHostApp
import com.concorde.os.host.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Foreground runtime service keeping active ConcordeOS guest container processes alive under
 * Android 10-16 background execution limits (`foregroundServiceType="specialUse"`).
 */
class ConcordeVmService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            promoteToForeground(buildNotification("", "ConcordeOS", "IDLE"))
            finishForeground(startId)
            return START_NOT_STICKY
        }

        val action = intent.action ?: ACTION_START
        val vmId = intent.getStringExtra(EXTRA_VM_ID).orEmpty()
        val vmName = intent.getStringExtra(EXTRA_VM_NAME).orEmpty().ifBlank { "ConcordeOS VM" }
        val trinityMode = intent.getStringExtra(EXTRA_TRINITY_MODE).orEmpty().ifBlank { "PERFORMANCE" }
        val startGen = intent.getLongExtra(EXTRA_START_GEN, 0L)

        // Android 8-16 strictly requires startForeground() for every startForegroundService() call,
        // even when stopping immediately because a child exited before onStartCommand() ran.
        promoteToForeground(buildNotification(vmId, vmName, trinityMode))

        when (action) {
            ACTION_STOP -> {
                val app = application as? ConcordeHostApp
                if (app == null) {
                    finishForeground(startId)
                    return START_NOT_STICKY
                }
                serviceScope.launch {
                    val shouldStopService = try {
                        if (vmId.isNotBlank()) {
                            app.container.vmRepository.stopInstance(vmId, force = false)
                        }
                        !app.container.vmRepository.hasActiveInstances()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Log.e(TAG, "Failed to stop VM $vmId from foreground service", t)
                        true
                    }
                    if (shouldStopService && inFlightStartCount.get() <= 0) {
                        withContext(Dispatchers.Main) {
                            if (inFlightStartCount.get() <= 0) {
                                finishForeground(startId)
                            }
                        }
                    }
                }
                return START_NOT_STICKY
            }

            ACTION_QUICK_SNAPSHOT -> {
                if (vmId.isNotBlank()) {
                    serviceScope.launch {
                        val stamp = SimpleDateFormat("HHmmss", Locale.US).format(Date())
                        val app = application as? ConcordeHostApp
                        try {
                            app?.container?.vmRepository?.createSnapshot(
                                vmId = vmId,
                                label = "Quick Snapshot $stamp",
                                passphrase = null,
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            Log.e(TAG, "Quick snapshot failed for VM $vmId", t)
                            postStatusNotification(
                                title = "$vmName · Snapshot Failed",
                                text = t.message ?: "Unable to create snapshot",
                            )
                        }
                    }
                }
                return START_NOT_STICKY
            }

            else -> {
                if (startGen > 0L) {
                    inFlightStartCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
                    if (startGen <= stoppedThroughGeneration.get() && inFlightStartCount.get() <= 0) {
                        finishForeground(startId)
                    }
                }
                return START_NOT_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isForegroundActive.set(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun finishForeground(startId: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        isForegroundActive.set(false)
        stopSelf(startId)
    }

    private fun promoteToForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isForegroundActive.set(true)
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun postStatusNotification(title: String, text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        manager.notify(NOTIFICATION_ID_STATUS, notification)
    }

    private fun buildNotification(
        vmId: String,
        vmName: String,
        trinityMode: String,
    ): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val contentPendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                REQUEST_CODE_OPEN,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        val stopIntent = Intent(this, ConcordeVmService::class.java).apply {
            action = ACTION_STOP
            putExtra(EXTRA_VM_ID, vmId)
            putExtra(EXTRA_VM_NAME, vmName)
            putExtra(EXTRA_TRINITY_MODE, trinityMode)
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val snapshotIntent = Intent(this, ConcordeVmService::class.java).apply {
            action = ACTION_QUICK_SNAPSHOT
            putExtra(EXTRA_VM_ID, vmId)
            putExtra(EXTRA_VM_NAME, vmName)
            putExtra(EXTRA_TRINITY_MODE, trinityMode)
        }
        val snapshotPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_SNAPSHOT,
            snapshotIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("$vmName · Running")
            .setContentText("Trinity Engine: $trinityMode")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPendingIntent)
            .addAction(
                0,
                getString(R.string.notification_action_snapshot),
                snapshotPendingIntent,
            )
            .addAction(
                0,
                getString(R.string.notification_action_stop),
                stopPendingIntent,
            )
            .build()
    }

    companion object {
        const val CHANNEL_ID: String = "concorde_hypervisor"
        const val NOTIFICATION_ID: Int = 16001
        private const val NOTIFICATION_ID_STATUS: Int = 16002
        private const val TAG: String = "ConcordeVmService"

        const val ACTION_START: String = "com.concorde.os.host.action.START_VM_SERVICE"
        const val ACTION_STOP: String = "com.concorde.os.host.action.STOP_VM_SERVICE"
        const val ACTION_QUICK_SNAPSHOT: String = "com.concorde.os.host.action.QUICK_SNAPSHOT"

        const val EXTRA_VM_ID: String = "extra_vm_id"
        const val EXTRA_VM_NAME: String = "extra_vm_name"
        const val EXTRA_TRINITY_MODE: String = "extra_trinity_mode"
        private const val EXTRA_START_GEN: String = "extra_start_gen"

        private const val REQUEST_CODE_OPEN = 100
        private const val REQUEST_CODE_STOP = 101
        private const val REQUEST_CODE_SNAPSHOT = 102

        private val startGeneration = AtomicLong(0L)
        private val stoppedThroughGeneration = AtomicLong(0L)
        private val inFlightStartCount = AtomicInteger(0)
        private val isForegroundActive = AtomicBoolean(false)

        fun start(context: Context, vmId: String, vmName: String, trinityMode: String) {
            val gen = startGeneration.incrementAndGet()
            inFlightStartCount.incrementAndGet()
            val intent = Intent(context, ConcordeVmService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_VM_ID, vmId)
                putExtra(EXTRA_VM_NAME, vmName)
                putExtra(EXTRA_TRINITY_MODE, trinityMode)
                putExtra(EXTRA_START_GEN, gen)
            }
            try {
                context.startForegroundService(intent)
            } catch (t: Throwable) {
                inFlightStartCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
                throw t
            }
        }

        fun stop(context: Context) {
            stoppedThroughGeneration.set(startGeneration.get())
            // Never call stopService() while a startForegroundService() launch is still queued;
            // onStartCommand() will promote synchronously and then stop itself cleanly.
            if (inFlightStartCount.get() <= 0 && isForegroundActive.get()) {
                context.stopService(Intent(context, ConcordeVmService::class.java))
            }
        }
    }
}
