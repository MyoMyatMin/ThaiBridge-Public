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
            EDGE to { EdgeAdapter.open(directory(EDGE), ::keywordVerifiers) },
            BASE to { WhisperAdapter.open(directory(BASE).resolve(BASE_FILENAME)) }
        )
        ModelManager(store, adapters) { model ->
            val dir = directory(model)
            check(!dir.exists() || dir.deleteRecursively()) { "Model removal incomplete." }
        }
    }

    internal fun localVerifierDirectory() = noBackupFilesDir.resolve("models").resolve("edge-keywords")

    private fun hasBundledKeywordVerifiers(): Boolean =
        assets.list("edge-keywords")?.toSet() == setOf("kws_verifier.json", "kws_verifier_stage1.json")

    internal fun keywordVerifierSource(): String = when {
        ModelFiles.hasVerifiedKeywordVerifiers(directory(EDGE)) -> "local_edge"
        ModelFiles.hasVerifiedKeywordVerifiers(localVerifierDirectory()) -> "local_standalone"
        hasBundledKeywordVerifiers() -> "bundled"
        else -> "none"
    }

    internal fun hasKeywordVerifiers(): Boolean = keywordVerifierSource() != "none"

    private fun keywordVerifiers(): java.io.File {
        val edgeDir = directory(EDGE)
        if (ModelFiles.hasVerifiedKeywordVerifiers(edgeDir)) return edgeDir
        val localDir = localVerifierDirectory()
        if (ModelFiles.hasVerifiedKeywordVerifiers(localDir)) return localDir
        check(hasBundledKeywordVerifiers()) {
            "Keyword boosting verifiers are not installed locally. Import verified kws_verifier*.json in Custom vocabulary."
        }
        val destination = cacheDir.resolve("edge-keywords")
        check(destination.isDirectory || destination.mkdirs()) { "Could not stage Edge acoustic verifiers." }
        for (name in listOf("kws_verifier.json", "kws_verifier_stage1.json")) {
            assets.open("edge-keywords/$name").use { source ->
                destination.resolve(name).outputStream().use { source.copyTo(it) }
            }
        }
        return destination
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

    internal val quickConversation = QuickConversationState()
}
