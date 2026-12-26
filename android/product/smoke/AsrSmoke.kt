package org.thaibridge.app

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Debug-only fixture run. No recording service, permissions prompt, or user transcript. */
class AsrSmoke : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val timeline = JSONArray()
        val results = Bundle()
        try {
            val product = targetContext.applicationContext as Product
            val fixtures = File(product.noBackupFilesDir, "b3-smoke")
            val prepared = listOf("speech", "tail", "silence").associateWith { fixturePcm(fixtures.resolve("$it.pcm")) }
            fun mark(step: String, fields: JSONObject = JSONObject()) {
                val memory = Debug.MemoryInfo()
                Debug.getMemoryInfo(memory)
                timeline.put(fields.put("step", step).put("pss_kib", memory.totalPss))
            }
            mark("before")
            for (model in listOf(EDGE, BASE, EDGE)) {
                val lease = product.models.reserve(model.id)
                lease.use {
                    val loadStart = SystemClock.elapsedRealtimeNanos()
                    it.open()
                    mark("loaded", JSONObject().put("model_id", it.model.id).put("weights", it.model.version)
                        .put("engine", it.model.engine).put("profile", it.model.profile)
                        .put("ms", (SystemClock.elapsedRealtimeNanos() - loadStart) / 1e6))
                    for ((name, pcm) in prepared) {
                        if (model == EDGE && name != "speech") continue
                        val start = SystemClock.elapsedRealtimeNanos()
                        val output = it.decode(pcm).trim()
                        val ms = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
                        val hash = MessageDigest.getInstance("SHA-256").digest(output.toByteArray(Charsets.UTF_8))
                            .joinToString("") { byte -> "%02x".format(byte) }
                        mark("decoded", JSONObject().put("fixture", name).put("frames", pcm.size).put("ms", ms)
                            .put("rtf", ms / (pcm.size * 1000.0 / RATE)).put("empty", output.isEmpty())
                            .put("text_sha256", hash))
                        if (name == "speech") check(output.isNotEmpty()) { "Speech fixture returned empty text." }
                    }
                }
                mark("closed", JSONObject().put("model_id", model.id))
            }
            results.putString("timeline", timeline.toString())
            results.putString("status", "PASS")
            finish(Activity.RESULT_OK, results)
        } catch (error: Exception) {
            results.putString("timeline", timeline.toString())
            results.putString("status", "FAIL: ${error.message}")
            finish(Activity.RESULT_CANCELED, results)
        } catch (_: LinkageError) {
            results.putString("timeline", timeline.toString())
            results.putString("status", "FAIL: native library unavailable")
            finish(Activity.RESULT_CANCELED, results)
        }
    }
}
