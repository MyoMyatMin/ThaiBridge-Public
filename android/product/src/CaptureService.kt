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
    @Volatile private var quickActive = false
    @Volatile private var quickCommand = "continue"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "start", "recover" -> if (runner == null && !quickActive && !product.status.busy) startSession(intent)
            "pause" -> microphone?.pause()
            "resume" -> microphone?.resume()
            "cancel_processing" -> {
                runner?.cancelProcessing()
                product.update { if (it.busy) it.copy(state = "Stopping") else it }
            }
            "stop" -> {
                if (quickActive) {
                    quickCommand = "stop"
                    product.quickConversation.beginProcessing()
                } else {
                    runner?.stop()
                    product.update { if (it.busy) it.copy(state = "Stopping") else it }
                }
            }
            "quick_start" -> if (runner == null && !quickActive && !product.status.busy) startQuickConversation(intent)
            "quick_stop" -> if (quickActive) {
                quickCommand = "stop"
                product.quickConversation.beginProcessing()
            }
            "quick_cancel" -> if (quickActive) {
                quickCommand = "cancel"
                product.quickConversation.beginProcessing()
            }
        }
        if (runner == null && !quickActive) stopSelf(startId)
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
                intent.getStringExtra("title").orEmpty(), intent.getBooleanExtra("recovery_consent", false), previous,
                keywords = if (lease.model.id == EDGE.id && product.hasKeywordVerifiers()) product.store.activeKeywordList() else "",
                vadMode = if (recovering) VadMode.OFF else product.store.vadMode()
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

    private fun startQuickConversation(intent: Intent) {
        val lookaheadMs = intent.getIntExtra("lookahead_ms", 960)
        val quiet = product.store.vadMode() == VadMode.QUIET
        try {
            check(QuickConversationRunner.isAvailable()) { "Streaming engine is unavailable in this build." }
            check(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                "Microphone permission denied."
            }
            val pack = product.directory(STREAMING)
            ModelFiles.verify(pack, STREAMING)
            val notice = notification("Quick Conversation · Loading")
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(1, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(1, notice)
            }
            quickActive = true
            quickCommand = "continue"
            product.quickConversation.beginLoading(lookaheadMs)
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ThaiBridge:quick")
                .apply { setReferenceCounted(false); acquire() }

            Thread({
                val error = runCatching {
                    QuickConversationRunner.run(
                        product = product,
                        pack = pack,
                        lookaheadMs = lookaheadMs,
                        quiet = quiet,
                        command = { quickCommand },
                        onEvent = { event -> handleQuickEvent(event) },
                        onLevel = { level, signal -> product.quickConversation.onLevel(level, signal) }
                    )
                }.exceptionOrNull()
                mainExecutor.execute {
                    releaseWakeLock()
                    quickActive = false
                    when (error) {
                        null, is java.util.concurrent.CancellationException ->
                            product.quickConversation.onStopped()
                        else ->
                            product.quickConversation.onError(error.message ?: "Quick Conversation interrupted.")
                    }
                    if (!destroyed) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }, "thaibridge-quick-conversation").start()
        } catch (error: Exception) {
            quickActive = false
            releaseWakeLock()
            product.quickConversation.onError(error.message ?: "Could not start Quick Conversation.")
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    private fun handleQuickEvent(event: org.json.JSONObject) {
        val quick = product.quickConversation
        when (event.optString("type")) {
            "ready" -> {
                val ms = event.optJSONObject("provenance")?.optInt("lookahead_ms", 960) ?: 960
                quick.onReady(ms)
                mainExecutor.execute {
                    if (!destroyed && quickActive) {
                        runCatching {
                            getSystemService(NotificationManager::class.java)
                                .notify(1, notification("Quick Conversation · Listening"))
                        }
                    }
                }
            }
            "utterance" -> {
                val id = event.optLong("id", -1L)
                if (id < 0) return
                when (event.optString("kind")) {
                    "partial" -> quick.onPartial(id, event.optString("text", ""))
                    "final" -> quick.onFinal(
                        id = id,
                        text = event.optString("text", ""),
                        startSample = event.optLong("start_sample", 0L),
                        endSample = event.optLong("end_sample", 0L),
                        reason = event.optString("reason", "").ifBlank { null }
                    )
                    "cancelled" -> quick.onCancelled(id)
                }
            }
            "gap" -> quick.onGap(event.optLong("start_sample", 0L), event.optLong("end_sample", 0L))
            "barrier" -> quick.onBarrier()
            "terminal" -> {
                val reason = event.optString("reason", "")
                if (reason != "stopped" && reason.isNotEmpty()) {
                    val detail = event.optString("detail", "").ifBlank { reason }
                    quick.onError("Streaming ended: $detail")
                }
            }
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
        if (quickActive) {
            quickCommand = "cancel"
            product.quickConversation.onError("Quick Conversation service interrupted.")
        }
        runner?.let {
            it.interrupt("Recording service interrupted.")
            product.update { s -> s.copy(state = "Draining", message = "Recording service interrupted.") }
        }
        super.onDestroy()
    }
}
