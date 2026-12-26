package org.thaibridge.app

import org.json.JSONObject
import java.io.File

/**
 * Decouples CaptureService from the optional dev streaming bridge so non-streaming
 * 0.4 builds compile cleanly without packaging libthaibridge_capture_dev.so.
 */
internal object QuickConversationRunner {
    private const val SESSION_CLASS = "org.thaibridge.app.AndroidStreamingSession"

    fun isAvailable(): Boolean = runCatching {
        Class.forName(SESSION_CLASS)
        true
    }.getOrDefault(false)

    fun run(
        product: Product,
        pack: File,
        lookaheadMs: Int,
        quiet: Boolean,
        command: () -> String,
        onEvent: (JSONObject) -> Unit,
        onLevel: (Float, Boolean) -> Unit
    ): Long {
        val cls = Class.forName(SESSION_CLASS)
        val instance = cls.getField("INSTANCE").get(null)
        val cmdEnum = Class.forName("$SESSION_CLASS\$Command")
        val cmdContinue = java.lang.Enum.valueOf(cmdEnum.asSubclass(Enum::class.java), "Continue")
        val cmdStop = java.lang.Enum.valueOf(cmdEnum.asSubclass(Enum::class.java), "Stop")
        val cmdCancel = java.lang.Enum.valueOf(cmdEnum.asSubclass(Enum::class.java), "Cancel")
        val commandProvider: () -> Any = {
            when (command()) {
                "stop" -> cmdStop
                "cancel" -> cmdCancel
                else -> cmdContinue
            }
        }
        val method = cls.getMethod(
            "run",
            Product::class.java,
            File::class.java,
            Function0::class.java,
            Function1::class.java,
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Function2::class.java
        )
        return try {
            method.invoke(instance, product, pack, commandProvider, onEvent, lookaheadMs, quiet, onLevel) as Long
        } catch (error: java.lang.reflect.InvocationTargetException) {
            throw error.targetException
        }
    }
}
