package org.thaibridge.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import java.util.UUID

class CaptureService : Service() {
    private val product get() = application as Product
    private var microphone: Microphone? = null
    private var runner: MeetingWorker? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var destroyed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "start", "recover" -> if (runner == null && !product.status.busy) startSession(intent)
            "pause" -> microphone?.pause()
            "resume" -> microphone?.resume()
            "cancel_processing" -> {
                runner?.cancelProcessing()
                product.update { if (it.busy) it.copy(state = "Stopping") else it }
            }
            "stop" -> {
                runner?.stop()
                product.update { if (it.busy) it.copy(state = "Stopping") else it }
            }
        }
        if (runner == null) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun startSession(intent: Intent) {
        var lease: ModelManager.Lease? = null
        try {
            val recovering = intent.action == "recover"
            val notice = notification(if (recovering) "Recovering pending transcript" else "Loading local model")
            if (Build.VERSION.SDK_INT >= 30) {
                val type = if (recovering) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    else ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                startForeground(1, notice, type)
            } else {
                startForeground(1, notice)
            }
            if (!recovering) {
                check(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    "Microphone permission denied."
                }
            }
            val previous = if (recovering) checkNotNull(product.store.find(intent.getStringExtra("session").orEmpty())) else null
            val id = previous?.id ?: UUID.randomUUID().toString()
            val sessionTitle = previous?.label() ?: intent.getStringExtra("title").orEmpty().trim().ifBlank { "Untitled recording" }
            lease = product.models.reserve(previous?.model?.id ?: intent.getStringExtra("model_override"))
            val mic = if (recovering) null else Microphone(noBackupFilesDir, ::captureState, { segment ->
                product.store.segment(id, segment)
            }) { frames, level, signal ->
                product.update { it.copy(frames = frames, micLevel = level, micSignal = signal) }
            }
            val work = MeetingWorker(lease, product.store, product.spool, id, mic,
                intent.getStringExtra("title").orEmpty(), intent.getBooleanExtra("recovery_consent", false), previous
            ) { wp ->
                product.update {
                    it.copy(
                        chunks = wp.chunks,
                        pending = wp.pendingChunks,
                        acceptedFrames = wp.acceptedFrames,
                        finalizedFrames = wp.finalizedFrames,
                        pendingFrames = wp.pendingFrames
                    )
                }
            }
            microphone = mic
            runner = work
            wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ThaiBridge:session")
                .apply { setReferenceCounted(false); acquire() }
            val initialPendingFrames = if (recovering && previous != null) {
                product.spool.pendingFrames(id, previous.chunks)
            } else 0L
            val initialFinalized = previous?.finalized ?: 0L
            val initialTotal = previous?.captured ?: initialFinalized
            product.update {
                Product.Status(
                    state = if (recovering) "Recovering" else "Loading",
                    busy = true,
                    frames = initialTotal,
                    chunks = previous?.chunks ?: 0L,
                    acceptedFrames = initialFinalized + initialPendingFrames,
                    finalizedFrames = initialFinalized,
                    pendingFrames = initialPendingFrames,
                    capturedUnknown = recovering && previous?.captured == null,
                    micLevel = 0f,
                    micSignal = false,
                    id = id,
                    model = lease.model,
                    title = sessionTitle
                )
            }
            Thread({
                val error = work.run()
                mainExecutor.execute {
                    releaseWakeLock()
                    product.update {
                        it.copy(
                            state = if (error == null) "Finished" else "Interrupted",
                            busy = false,
                            pending = 0,
                            pendingFrames = 0,
                            micLevel = 0f,
                            micSignal = false,
                            message = error.orEmpty()
                        )
                    }
                    if (!destroyed) {
                        runner = null
                        microphone = null
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }, "thaibridge-decoder").start()
        } catch (error: Exception) {
            runner = null
            microphone = null
            releaseWakeLock()
            lease?.close()
            product.update { Product.Status("Error", message = error.message ?: "Session start failed.") }
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun captureState(state: String) {
        // A posted, stale recording notification must never outlive this service.
        mainExecutor.execute {
            if (!destroyed && runner != null) {
                product.update { it.copy(state = state) }
                try {
                    getSystemService(NotificationManager::class.java).notify(1, notification(state))
                } catch (_: SecurityException) {
                    runner?.interrupt("Recording notification permission lost.")
                }
            }
        }
    }

    private fun notification(text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("capture", "Recording", NotificationManager.IMPORTANCE_LOW))
        val ui = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, CaptureService::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE)
        val processing = text in setOf("Draining", "Recovering pending transcript")
        val builder = Notification.Builder(this, "capture")
            .setContentTitle(if (processing) "ThaiBridge transcription" else "ThaiBridge microphone")
            .setContentText(if (text == "Draining") "Transcribing queued audio" else text)
            .setContentIntent(ui).setSmallIcon(R.drawable.ic_stat_thaibridge).setOngoing(true)
        if (!processing) builder.addAction(Notification.Action.Builder(null, "Stop", stop).build())
        return builder.build()
    }

    override fun onDestroy() {
        destroyed = true
        runner?.let {
            it.interrupt("Recording service interrupted.")
            product.update { s -> s.copy(state = "Draining", message = "Recording service interrupted.") }
        }
        super.onDestroy()
    }
}
