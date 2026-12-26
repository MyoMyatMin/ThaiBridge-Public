package org.thaibridge.app

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import java.util.concurrent.Executors

internal class AndroidDatabase(database: SQLiteDatabase) : Database {
    private val db = database.apply { setForeignKeyConstraintsEnabled(true) }
    override fun exec(sql: String, vararg args: Any) = db.execSQL(sql, args)
    override fun rows(sql: String, vararg args: String): List<List<String?>> =
        db.rawQuery(sql, args).use { cursor ->
            buildList { while (cursor.moveToNext()) add(List(cursor.columnCount) { cursor.getString(it) }) }
        }
    override fun transaction(operation: () -> Unit) {
        db.beginTransaction()
        try { operation(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }
}

class Product : Application() {
    internal val store by lazy {
        SessionStore(AndroidDatabase(SQLiteDatabase.openOrCreateDatabase(noBackupFilesDir.resolve("sessions.db"), null)))
    }
    internal val io = Executors.newSingleThreadExecutor()
    internal val spool by lazy { PendingAudio(noBackupFilesDir.resolve("pending-audio")) }
    internal fun directory(model: Model) = noBackupFilesDir.resolve("models").resolve(model.id).resolve(model.version)
    internal val models by lazy {
        val adapters = mapOf(
            EDGE to { EdgeAdapter.open(directory(EDGE)) },
            BASE to { WhisperAdapter.open(directory(BASE).resolve(BASE_FILENAME)) }
        )
        ModelManager(store, adapters) { model ->
            val dir = directory(model)
            check(!dir.exists() || dir.deleteRecursively()) { "Model removal incomplete." }
        }
    }

    internal data class Status(
        val state: String = "Ready",
        val busy: Boolean = false,
        val frames: Long = 0,
        val chunks: Long = 0,
        val pending: Int = 0,
        val acceptedFrames: Long = 0,
        val finalizedFrames: Long = 0,
        val pendingFrames: Long = 0,
        val capturedUnknown: Boolean = false,
        val micLevel: Float = 0f,
        val micSignal: Boolean = false,
        val message: String = "",
        val id: String? = null,
        val model: Model? = null,
        val title: String = ""
    )
    @Volatile internal var status = Status()
        private set
    @Synchronized internal fun update(change: (Status) -> Status) { status = change(status) }
}
