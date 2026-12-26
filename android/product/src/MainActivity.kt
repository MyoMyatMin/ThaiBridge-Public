package org.thaibridge.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.view.View
import android.view.WindowInsets
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Toast

class MainActivity : Activity() {
    internal val product get() = application as Product
    private val handler = Handler(Looper.getMainLooper())
    internal var screen = "home"
    internal var currentTab = MainTab.HOME
    private var transcriptOriginTab = MainTab.HISTORY
    internal var session: String? = null
    private var modelAction: Model? = null
    private var exporting: Pair<String, Boolean>? = null
    internal var preparing = false
    private var waitingForStart = false
    private var seenBusy = false
    internal var seenChunks = -1L
    internal var lastRecordingDockMode = ""
    internal var titleDraft = ""
    internal var consentDraft = false
    internal var overrideDraft: String? = null
    internal var draftSnapshot: (() -> Unit)? = null

    internal var vocabKeywords = mutableListOf<VocabEntry>()
    internal var vocabEditingIndex: Int? = null
    internal var vocabEnabled = false
    internal var pendingVocabExport: String? = null

    internal var historyQuery = ""
    internal var historyFilter = "all"
    internal var transcriptQuery = ""
    internal var transcriptEditMode = false
    internal val selectedSequences = linkedSetOf<Long>()
    internal val mergeOrdered = mutableListOf<String>()
    internal var mergeTitleDraft = ""
    internal var mergeContinuous = true
    internal var mergePending = false
    internal var aiScope = "auto"
    internal var aiDestination = AiTargetApp.CHATGPT
    internal var aiRememberDestination = false
    internal var aiPreviewExpanded = false
    internal var aiTask = AiTask.TRANSLATION
    internal var aiLanguage = AiLanguage.ENGLISH
    internal var aiCustomPrompt = ""
    private var promptReturnTo = "settings"

    private var lastCleanup = 0L
    private var topInsetPx = 0
    private var bottomInsetPx = 0
    private var rootLayout: LinearLayout? = null
    private var recordingRefs: RecordingViewRefs? = null
    private var quickRefs: QuickConversationRefs? = null
    internal var homeHeroTimer: android.widget.TextView? = null
    private var activePalette: Palette = UiTheme.Light
    private var historyFilterRunnable: Runnable? = null

    internal val modelStatus = mutableMapOf<String, String>()
    private val localDocumentProviders = setOf(
        "com.android.externalstorage.documents",
        "com.android.providers.downloads.documents"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        val initialPalette = UiTheme.resolve(this, product.store.themeMode())
        setTheme(if (initialPalette.isDark) R.style.Theme_ThaiBridge_Dark else R.style.Theme_ThaiBridge_Light)
        super.onCreate(savedInstanceState)
        aiTask = AiTask.fromKey(product.store.defaultAiTask())
        aiLanguage = AiLanguage.fromLabel(product.store.defaultAiLanguage())

        if (savedInstanceState != null) {
            modelAction = listOf(EDGE, BASE, STREAMING).firstOrNull { it.id == savedInstanceState.getString("model") }
            savedInstanceState.getString("export")?.let { exporting = it to savedInstanceState.getBoolean("markdown") }
            session = savedInstanceState.getString("session")
            screen = savedInstanceState.getString("screen") ?: "home"
            currentTab = MainTab.entries.firstOrNull { it.id == savedInstanceState.getString("currentTab") } ?: MainTab.HOME
            transcriptOriginTab = MainTab.entries.firstOrNull { it.id == savedInstanceState.getString("transcriptOriginTab") } ?: MainTab.HISTORY
            titleDraft = savedInstanceState.getString("titleDraft").orEmpty()
            consentDraft = savedInstanceState.getBoolean("consentDraft", false)
            overrideDraft = savedInstanceState.getString("overrideDraft")
            historyQuery = savedInstanceState.getString("historyQuery").orEmpty()
            historyFilter = savedInstanceState.getString("historyFilter") ?: "all"
            transcriptQuery = savedInstanceState.getString("transcriptQuery").orEmpty()
            transcriptEditMode = savedInstanceState.getBoolean("transcriptEditMode", false)
            savedInstanceState.getLongArray("selectedSequences")?.let { arr ->
                selectedSequences.clear()
                arr.forEach { selectedSequences.add(it) }
            }
            aiDestination = AiTargetApp.entries.firstOrNull { it.id == savedInstanceState.getString("aiDestination") }
                ?: AiTargetApp.CHATGPT
            aiRememberDestination = savedInstanceState.getBoolean("aiRememberDestination")
            aiPreviewExpanded = savedInstanceState.getBoolean("aiPreviewExpanded")
            aiScope = savedInstanceState.getString("aiScope") ?: "auto"
            aiTask = AiTask.fromKey(savedInstanceState.getString("aiTask") ?: aiTask.key)
            aiLanguage = AiLanguage.fromLabel(savedInstanceState.getString("aiLanguage") ?: aiLanguage.label)
            aiCustomPrompt = savedInstanceState.getString("aiCustomPrompt").orEmpty()
            promptReturnTo = savedInstanceState.getString("promptReturnTo") ?: "settings"
            vocabEnabled = savedInstanceState.getBoolean("vocabEnabled", false)
            vocabKeywords = parseVocabList(savedInstanceState.getString("vocabList").orEmpty()).toMutableList()
            vocabEditingIndex = savedInstanceState.getInt("vocabEditingIndex", -1).takeIf { it >= 0 }
            pendingVocabExport = savedInstanceState.getString("pendingVocabExport")
        }

        if (product.status.busy) {
            screen = "recording"
        }
        rerender()
        refreshModels()
    }

    override fun onSaveInstanceState(state: Bundle) {
        rememberDraft()
        state.putString("screen", screen)
        state.putString("currentTab", currentTab.id)
        state.putString("transcriptOriginTab", transcriptOriginTab.id)
        state.putString("session", session)
        state.putString("model", modelAction?.id)
        state.putString("export", exporting?.first)
        state.putBoolean("markdown", exporting?.second == true)
        state.putString("titleDraft", titleDraft)
        state.putBoolean("consentDraft", consentDraft)
        state.putString("overrideDraft", overrideDraft)
        state.putString("historyQuery", historyQuery)
        state.putString("historyFilter", historyFilter)
        state.putString("transcriptQuery", transcriptQuery)
        state.putBoolean("transcriptEditMode", transcriptEditMode)
        state.putLongArray("selectedSequences", selectedSequences.toLongArray())
        state.putString("aiDestination", aiDestination.id)
        state.putBoolean("aiRememberDestination", aiRememberDestination)
        state.putBoolean("aiPreviewExpanded", aiPreviewExpanded)
        state.putString("aiScope", aiScope)
        state.putString("aiTask", aiTask.key)
        state.putString("aiLanguage", aiLanguage.label)
        state.putString("aiCustomPrompt", aiCustomPrompt)
        state.putString("promptReturnTo", promptReturnTo)
        state.putBoolean("vocabEnabled", vocabEnabled)
        state.putString("vocabList", serializeVocabList(vocabKeywords))
        state.putInt("vocabEditingIndex", vocabEditingIndex ?: -1)
        state.putString("pendingVocabExport", pendingVocabExport)
        super.onSaveInstanceState(state)
    }

    override fun onStart() {
        super.onStart()
        lastCleanup = 0L
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        historyFilterRunnable?.let(handler::removeCallbacks)
        super.onStop()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when (screen) {
            "recording" -> openTab(MainTab.HOME)
            "conversation" -> openTab(MainTab.HOME)
            "new" -> openTab(MainTab.HOME)
            "transcript" -> openTab(transcriptOriginTab)
            "merge" -> openTab(MainTab.HISTORY)
            "handoff" -> openTranscript(session.orEmpty(), transcriptOriginTab)
            "prompts" -> if (promptReturnTo == "handoff" && session != null) openAiHandoff(session!!) else openTab(MainTab.SETTINGS)
            "vocab" -> openTab(MainTab.SETTINGS)
            "history", "settings" -> openTab(MainTab.HOME)
            else -> super.onBackPressed()
        }
    }

    internal fun currentDefault() = listOf(EDGE, BASE).firstOrNull { it.id == product.store.defaultId() }
    internal fun isModelInstalled(model: Model) = modelStatus[model.id] == "Installed · verified"
    internal fun availability(model: Model) = modelStatus[model.id] ?: "Checking files…"

    internal fun openTab(tab: MainTab) {
        rememberDraft()
        currentTab = tab
        screen = tab.id
        rerender()
    }

    internal fun openNewRecording() {
        if (product.status.busy) {
            openRecording()
            return
        }
        if (product.quickConversation.snapshot().phase.isActive) {
            message("Stop Quick Conversation before starting a meeting recording.")
            return
        }
        screen = "new"
        rerender()
    }

    internal fun openQuickConversation() {
        rememberDraft()
        screen = "conversation"
        rerender()
    }

    internal fun startQuickConversation() {
        if (product.status.busy) {
            message("Finish the active meeting recording first.")
            return
        }
        if (product.quickConversation.snapshot().phase.isActive) return
        val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 4)
            return
        }
        try {
            val lookaheadMs = product.store.quickLookaheadMs()
            startForegroundService(
                Intent(this, CaptureService::class.java)
                    .setAction("quick_start")
                    .putExtra("lookahead_ms", lookaheadMs)
            )
            rerender()
        } catch (_: Exception) {
            product.quickConversation.onError("Android rejected the Quick Conversation foreground service.")
            rerender()
        }
    }

    internal fun stopQuickConversation() {
        runCatching {
            startService(Intent(this, CaptureService::class.java).setAction("quick_stop"))
        }
        rerender()
    }

    internal fun openRecording() {
        rememberDraft()
        screen = "recording"
        rerender()
    }

    internal fun openTranscript(id: String, fromTab: MainTab = currentTab) {
        if (id != session) {
            selectedSequences.clear()
            transcriptQuery = ""
            transcriptEditMode = false
            aiScope = "auto"
        }
        session = id
        transcriptOriginTab = fromTab
        screen = "transcript"
        rerender()
    }

    internal fun openMerge() {
        screen = "merge"
        rerender()
    }

    internal fun openAiHandoff(id: String) {
        if (screen != "prompts") {
            val preferred = product.store.preferredAiApp()
            aiDestination = if (preferred == AiTargetApp.GEMINI.id) AiTargetApp.GEMINI else AiTargetApp.CHATGPT
            aiRememberDestination = preferred != "ask"
            aiPreviewExpanded = false
        }
        session = id
        screen = "handoff"
        rerender()
    }

    internal fun openPromptLibrary(returnTo: String) {
        promptReturnTo = returnTo
        screen = "prompts"
        rerender()
    }

    internal fun scheduleHistoryFilter(runnable: () -> Unit) {
        historyFilterRunnable?.let(handler::removeCallbacks)
        val task = Runnable { runnable() }
        historyFilterRunnable = task
        handler.postDelayed(task, 160L)
    }

    internal fun rememberDraft() {
        draftSnapshot?.invoke()
    }

    internal fun rerender() {
        draftSnapshot = null
        recordingRefs = null
        quickRefs = null
        homeHeroTimer = null
        val palette = UiTheme.resolve(this, product.store.themeMode())
        activePalette = palette
        setTheme(if (palette.isDark) R.style.Theme_ThaiBridge_Dark else R.style.Theme_ThaiBridge_Light)

        val isTopTab = screen in setOf("home", "history", "settings")
        val hasDock = screen in setOf("new", "recording", "conversation", "transcript", "handoff", "prompts", "merge")
        UiTheme.applySystemBars(window, palette, bottomBarSurface = isTopTab || hasDock)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.paper)
        }
        rootLayout = root

        val topBar = when (screen) {
            "home", "history", "settings" -> Ui.appBarTop(this, palette, "ThaiBridge", brandMark = true)
            "new" -> Ui.appBarTop(this, palette, "New recording", onBack = { openTab(MainTab.HOME) })
            "recording" -> Ui.appBarTop(this, palette, "Recording workspace", onBack = { openTab(MainTab.HOME) })
            "conversation" -> Ui.appBarTop(
                this,
                palette,
                "Quick Conversation",
                onBack = { openTab(MainTab.HOME) },
                rightAction = quickTopBarRightAction(palette)
            )
            "transcript" -> Ui.appBarTop(
                this,
                palette,
                "Transcript",
                onBack = { openTab(transcriptOriginTab) },
                rightAction = Ui.iconButton(this, palette, UiIcon.MORE, "Transcript options") {
                    session?.let(::showTranscriptOverflowMenu)
                }
            )
            "merge" -> Ui.appBarTop(this, palette, "Merge transcripts", onBack = { openTab(MainTab.HISTORY) })
            "handoff" -> Ui.appBarTop(this, palette, "Use with AI", onBack = {
                session?.let { openTranscript(it, transcriptOriginTab) } ?: openTab(MainTab.HISTORY)
            })
            "prompts" -> Ui.appBarTop(this, palette, "Prompt library", onBack = {
                if (promptReturnTo == "handoff" && session != null) openAiHandoff(session!!) else openTab(MainTab.SETTINGS)
            })
            "vocab" -> Ui.appBarTop(
                this,
                palette,
                "Custom vocabulary",
                onBack = { openTab(MainTab.SETTINGS) },
                rightAction = Ui.iconButton(this, palette, UiIcon.MORE, "Import or export vocabulary") {
                    showVocabTools(palette)
                }
            )
            else -> Ui.appBarTop(this, palette, "ThaiBridge", brandMark = true)
        }
        topBar.setPadding(topBar.paddingLeft, topBar.paddingTop + topInsetPx, topBar.paddingRight, topBar.paddingBottom)
        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(palette.paper)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@MainActivity, 18), Ui.dp(this@MainActivity, 4), Ui.dp(this@MainActivity, 18), Ui.dp(this@MainActivity, 20))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val dockWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.surface)
        }
        val dockContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 10) + bottomInsetPx)
        }
        if (hasDock) {
            dockWrapper.addView(Ui.divider(this, palette))
            dockWrapper.addView(dockContent)
        }

        when (screen) {
            "home" -> { currentTab = MainTab.HOME; renderHome(content, palette) }
            "history" -> { currentTab = MainTab.HISTORY; renderHistory(content, palette) }
            "settings" -> { currentTab = MainTab.SETTINGS; renderSettings(content, palette) }
            "new" -> renderNewRecording(content, dockContent, palette)
            "recording" -> recordingRefs = renderRecording(content, dockContent, scroll, palette)
            "conversation" -> quickRefs = renderQuickConversation(content, dockContent, scroll, palette)
            "transcript" -> {
                val id = session
                if (id != null) renderTranscript(content, dockContent, palette, id)
                else { currentTab = MainTab.HISTORY; screen = "history"; renderHistory(content, palette) }
            }
            "merge" -> renderMerge(content, dockContent, palette)
            "handoff" -> {
                val id = session
                if (id != null) renderAiHandoff(content, dockContent, palette, id)
                else { currentTab = MainTab.HISTORY; screen = "history"; renderHistory(content, palette) }
            }
            "prompts" -> renderPromptLibrary(content, dockContent, palette, promptReturnTo)
            "vocab" -> renderVocabulary(content, palette)
            else -> { currentTab = MainTab.HOME; screen = "home"; renderHome(content, palette) }
        }

        if (isTopTab) {
            root.addView(Ui.bottomNav(this, palette, currentTab, bottomInsetPx) { tab -> openTab(tab) })
        } else if (hasDock && dockContent.childCount > 0) {
            root.addView(dockWrapper, LinearLayout.LayoutParams(-1, -2))
        }

        root.setOnApplyWindowInsetsListener { _, insets ->
            val (top, bottom) = extractInsets(insets)
            if (top != topInsetPx || bottom != bottomInsetPx) {
                topInsetPx = top
                bottomInsetPx = bottom
                topBar.setPadding(topBar.paddingLeft, Ui.dp(this@MainActivity, 6) + topInsetPx, topBar.paddingRight, topBar.paddingBottom)
                if (isTopTab && root.childCount > 2) {
                    val nav = root.getChildAt(root.childCount - 1) as? LinearLayout
                    val bar = nav?.getChildAt(1)
                    bar?.setPadding(Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 6) + bottomInsetPx)
                } else if (hasDock) {
                    dockContent.setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 10) + bottomInsetPx)
                }
            }
            insets
        }
        setContentView(root)
        root.requestApplyInsets()
    }

    @Suppress("DEPRECATION")
    private fun extractInsets(insets: WindowInsets): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            sys.top to sys.bottom
        } else {
            insets.systemWindowInsetTop to insets.systemWindowInsetBottom
        }
    }

    internal fun startCaptureIntent(intent: Intent, microphone: Boolean) {
        if (product.status.busy || waitingForStart) return
        if (product.quickConversation.snapshot().phase.isActive) {
            message("Stop Quick Conversation before starting a meeting recording.")
            return
        }
        val permissions = mutableListOf<String>()
        if (microphone) permissions.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 1)
            return
        }
        try {
            waitingForStart = true
            seenBusy = false
            product.update { Product.Status("Starting") }
            startForegroundService(intent)
            if (microphone) {
                titleDraft = ""
                consentDraft = false
                overrideDraft = null
            }
            openRecording()
        } catch (_: Exception) {
            waitingForStart = false
            product.update { Product.Status("Error") }
            message("Android rejected the foreground service start.")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grants)
        if (requestCode == 1) {
            message(
                if (grants.isNotEmpty() && grants.all { it == PackageManager.PERMISSION_GRANTED })
                    "Permissions granted. Tap Start again."
                else "Microphone or notification permission was denied."
            )
        } else if (requestCode == 4) {
            if (grants.isNotEmpty() && grants.all { it == PackageManager.PERMISSION_GRANTED }) {
                message("Permissions granted. Tap the microphone to start.")
            } else {
                product.quickConversation.onError("Microphone or notification permission was denied.")
                if (screen == "conversation") rerender()
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (lastCleanup == 0L || now - lastCleanup >= 60_000L) {
                lastCleanup = now
                product.io.execute { runCatching { product.spool.prune(product.store) } }
            }
            var delayMs = 400L
            if (screen == "recording") {
                val s = product.status
                if (s.busy) {
                    seenBusy = true
                    waitingForStart = false
                }
                if (!s.busy && (seenBusy || s.state in setOf("Error", "Interrupted", "Finished"))) {
                    waitingForStart = false
                    val ended = s.id?.let { product.store.find(it) }
                    if (ended != null) {
                        openTranscript(ended.id, MainTab.HOME)
                    } else {
                        openTab(MainTab.HOME)
                        if (s.message.isNotBlank()) message(s.message)
                    }
                    handler.postDelayed(this, 400L)
                    return
                } else {
                    recordingRefs?.let { updateRecordingView(it, activePalette) }
                    delayMs = if (s.busy && s.state == "Recording") 100L else 250L
                }
            } else if (screen == "conversation") {
                quickRefs?.let(::updateQuickConversationView)
                delayMs = if (product.quickConversation.snapshot().phase.isActive) 120L else 350L
            } else if (screen == "home" && product.status.busy) {
                val s = product.status
                val timerText = if (s.capturedUnknown) "${duration(s.finalizedFrames)} finalized" else duration(s.frames)
                homeHeroTimer?.text = "${s.model?.displayName().orEmpty()} · $timerText"
                delayMs = 500L
            } else if (screen == "home" && homeHeroTimer != null && !product.status.busy) {
                rerender()
            }
            handler.postDelayed(this, delayMs)
        }
    }

    @Suppress("DEPRECATION")
    internal fun startExport(meeting: Meeting, markdown: Boolean) {
        exporting = meeting.id to markdown
        val suffix = if (markdown) "md" else "txt"
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(if (markdown) "text/markdown" else "text/plain")
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .putExtra(Intent.EXTRA_TITLE, "ThaiBridge-${meeting.id.take(8)}.$suffix"),
            3
        )
    }

    @Suppress("DEPRECATION")
    internal fun pickModel(model: Model) {
        modelAction = model
        val intent = if (model == EDGE || model == STREAMING) Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        else Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        startActivityForResult(intent.putExtra(Intent.EXTRA_LOCAL_ONLY, true), 2)
    }

    @Suppress("DEPRECATION")
    internal fun pickKeywordVerifiers() {
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(Intent.EXTRA_LOCAL_ONLY, true),
            6
        )
    }

    internal fun removeLocalKeywordVerifiers() {
        confirm("Remove local keyword verifiers?", "Keyword boosting will be disabled until verifiers are imported again. Your keyword list stays saved.") {
            val dir = product.localVerifierDirectory()
            check(!dir.exists() || dir.deleteRecursively()) { "Could not remove local keyword verifiers." }
            rerender()
        }
    }

    @Deprecated("Uses the platform document picker without external dependencies.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == 3) {
            val target = exporting
            exporting = null
            if (resultCode != RESULT_OK || uri == null || target == null) return
            if (uri.authority !in localDocumentProviders) {
                message("Choose a local folder on this device.")
                return
            }
            background("Transcript exported.") {
                val meeting = checkNotNull(product.store.find(target.first))
                val output = exportTimestampedTranscript(meeting, product.store.segments(meeting.id), target.second)
                checkNotNull(contentResolver.openOutputStream(uri, "wt")).use {
                    it.write(output.toByteArray(Charsets.UTF_8))
                }
            }
        } else if (requestCode == 2) {
            val model = modelAction
            modelAction = null
            if (resultCode != RESULT_OK || uri == null || model == null) return
            if (uri.authority !in localDocumentProviders) {
                message("Choose model files stored on this device.")
                return
            }
            preparing = true
            rerender()
            background("Model installed.") {
                val destination = product.directory(model)
                val edgeFiles = if (model == EDGE || model == STREAMING) {
                    val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                    val names = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    checkNotNull(contentResolver.query(children, names, null, null, null)).use { cursor ->
                        buildMap {
                            while (cursor.moveToNext()) put(
                                cursor.getString(1),
                                DocumentsContract.buildDocumentUriUsingTree(uri, cursor.getString(0))
                            )
                        }
                    }
                } else emptyMap()
                val verifierNames = ModelFiles.KEYWORD_VERIFIERS.map { it.name }
                val presentVerifiers = if (model == EDGE) verifierNames.filter { it in edgeFiles } else emptyList()
                if (presentVerifiers.isNotEmpty()) {
                    check(presentVerifiers.size == verifierNames.size) {
                        "Incomplete keyword verifiers: both kws_verifier.json and kws_verifier_stage1.json are required."
                    }
                }
                val extra = if (presentVerifiers.size == verifierNames.size) ModelFiles.KEYWORD_VERIFIERS else emptyList()
                val staged = ModelFiles.prepare(checkNotNull(destination.parentFile), model, extra) { asset ->
                    val file = if (model == BASE) uri else checkNotNull(edgeFiles[asset.name]) { "Missing ${asset.name}" }
                    checkNotNull(contentResolver.openInputStream(file)) { "Cannot read ${asset.name}" }
                }
                try {
                    if (model == STREAMING) {
                        product.models.publishStreamingInstall { ModelFiles.publish(staged, destination) }
                    } else {
                        product.models.publishInstall(model.id) { ModelFiles.publish(staged, destination) }
                    }
                } finally {
                    staged.deleteRecursively()
                }
            }
        } else if (requestCode == 4) {
            if (resultCode != RESULT_OK || uri == null) return
            if (uri.authority !in localDocumentProviders) {
                message("Choose a local .txt file on this device.")
                return
            }
            product.io.execute {
                val result = runCatching {
                    checkNotNull(contentResolver.openInputStream(uri)).use { it.bufferedReader(Charsets.UTF_8).readText() }
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    val text = result.getOrElse { err ->
                        message(err.message ?: "Could not read vocabulary file.")
                        return@runOnUiThread
                    }
                    val lines = text.lineSequence().filter { it.isNotBlank() }.map { it.trim() }.toList()
                    if (lines.isEmpty()) {
                        message("The file contains no keyword entries.")
                        return@runOnUiThread
                    }
                    previewAndConfirmVocabImport(lines)
                }
            }
        } else if (requestCode == 5) {
            val target = pendingVocabExport
            pendingVocabExport = null
            if (resultCode != RESULT_OK || uri == null || target == null) return
            if (uri.authority !in localDocumentProviders) {
                message("Choose a local folder on this device.")
                return
            }
            background("Vocabulary exported.") {
                checkNotNull(contentResolver.openOutputStream(uri, "wt")).use {
                    it.write(target.toByteArray(Charsets.UTF_8))
                }
            }
        } else if (requestCode == 6) {
            if (resultCode != RESULT_OK || uri == null) return
            if (uri.authority !in localDocumentProviders) {
                message("Choose a local folder on this device.")
                return
            }
            background("Keyword verifiers verified and installed.") {
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                val names = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val files = checkNotNull(contentResolver.query(children, names, null, null, null)).use { cursor ->
                    buildMap {
                        while (cursor.moveToNext()) put(
                            cursor.getString(1),
                            DocumentsContract.buildDocumentUriUsingTree(uri, cursor.getString(0))
                        )
                    }
                }
                val destination = product.localVerifierDirectory()
                val staged = ModelFiles.prepareKeywordVerifiers(checkNotNull(destination.parentFile)) { asset ->
                    val file = checkNotNull(files[asset.name]) { "Missing ${asset.name}" }
                    checkNotNull(contentResolver.openInputStream(file)) { "Cannot read ${asset.name}" }
                }
                try {
                    ModelFiles.publishReplace(staged, destination)
                } finally {
                    staged.deleteRecursively()
                }
            }
        }
    }

    internal fun refreshModelsPublic() = refreshModels()

    private fun refreshModels() {
        product.io.execute {
            val result = listOf(EDGE, BASE, STREAMING).associate { model ->
                val directory = product.directory(model)
                directory.parentFile?.listFiles()?.filter { it.name.startsWith(".import-") }
                    ?.forEach { it.deleteRecursively() }
                model.id to if (!directory.exists()) "Not installed" else {
                    if (runCatching { ModelFiles.verify(directory, model) }.isSuccess) "Installed · verified" else "Corrupt or incomplete"
                }
            }
            runCatching { product.spool.prune(product.store) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                modelStatus.putAll(result)
                if (screen in setOf("home", "settings", "new", "conversation")) rerender()
            }
        }
    }

    internal fun background(success: String, job: () -> Unit) {
        product.io.execute {
            val error = runCatching(job).exceptionOrNull()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                preparing = false
                message(error?.message ?: success)
                if (screen in setOf("settings", "conversation")) refreshModels()
            }
        }
    }

    internal fun safely(job: () -> Unit) {
        runCatching(job).exceptionOrNull()?.let { message(it.message ?: "Operation failed.") }
    }

    internal fun widgetContext() = UiTheme.widgetContext(this, activePalette)

    internal fun dialog() = AlertDialog.Builder(widgetContext())

    internal fun confirm(title: String, detail: String, job: () -> Unit) {
        dialog()
            .setTitle(title)
            .setMessage(detail)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Confirm") { _, _ -> safely(job) }
            .show()
    }

    internal fun message(value: String) {
        Toast.makeText(this, value, Toast.LENGTH_LONG).show()
    }
}
