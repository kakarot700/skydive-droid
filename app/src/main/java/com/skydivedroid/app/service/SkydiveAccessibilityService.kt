package com.skydivedroid.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.skydivedroid.app.data.AgentMode
import com.skydivedroid.app.data.ConfigStore
import com.skydivedroid.app.data.MemoryStore
import com.skydivedroid.app.data.TaskCheckpoint
import com.skydivedroid.app.data.VisionMode
import com.skydivedroid.app.network.UniversalModelClient
import com.skydivedroid.app.overlay.OverlayController
import com.skydivedroid.app.overlay.OverlayShape
import com.skydivedroid.app.safety.SafetyFirewall
import com.skydivedroid.app.safety.SafetyResult
import com.skydivedroid.app.safety.SafetyVerdict
import com.skydivedroid.app.safety.UiNodeInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

class SkydiveAccessibilityService : AccessibilityService() {

    companion object {
        val instance = AtomicReference<SkydiveAccessibilityService?>(null)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val client = UniversalModelClient()
    private val firewall = SafetyFirewall()

    private var overlay: OverlayController? = null
    private var voice: VoiceController? = null
    private var activeJob: Job? = null
    private var lastVolDownMs = 0L
    private var activeMode: AgentMode = AgentMode.ACT

    private val isPaused = AtomicBoolean(false)
    private val isAgentDispatching = AtomicBoolean(false)
    private val taskStartMs = AtomicLong(0L)
    private val lastAgentGestureEndMs = AtomicLong(0L)
    private val lastScreenChangeMs = AtomicLong(SystemClock.uptimeMillis())
    private val liveSteerNote = AtomicReference("")
    private val uiChangeSignal = AtomicReference<CompletableDeferred<Unit>?>(null)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance.set(this)
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        voice = VoiceController(this)
        activeMode = ConfigStore.load(this).agentMode
        overlay = OverlayController(
            context = this,
            windowManager = wm,
            onVoiceClicked = { triggerVoiceCommand() },
            onTextSubmitted = { cmd -> handleUserCommandOrSteer(cmd) },
            onCycleMode = {
                activeMode = when (activeMode) {
                    AgentMode.ACT -> AgentMode.GUIDE
                    AgentMode.GUIDE -> AgentMode.GAME
                    AgentMode.GAME -> AgentMode.ACT
                }
                val cfg = ConfigStore.load(this).copy(agentMode = activeMode)
                ConfigStore.save(this, cfg)
                overlay?.updateStatus(
                    when (activeMode) {
                        AgentMode.ACT -> "ACT Mode (Full Control)"
                        AgentMode.GUIDE -> "GUIDE Mode (Teach Only)"
                        AgentMode.GAME -> "GAME Mode (0..1000 Grid)"
                    }
                )
                activeMode
            },
            onPauseResumeClicked = { togglePauseOrResume() },
            onStopClicked = { emergencyStop("Stopped by user", clearCheckpoint = true) },
            onOutsideUserTouch = { handleOutsideUserTouch() }
        )
    }

    fun showOverlay() {
        val cfg = ConfigStore.load(this)
        activeMode = cfg.agentMode
        overlay?.show(activeMode)
        val hasCp = MemoryStore.loadCheckpoint(this) != null
        overlay?.setPauseState(visible = hasCp || activeJob?.isActive == true, isPaused = activeJob?.isActive != true && hasCp)
        scope.launch { client.prewarmConnection(cfg.baseUrl, cfg.apiKey) }
    }

    fun hideOverlay() {
        emergencyStop("Overlay closed", clearCheckpoint = false)
        overlay?.hide()
    }

    private fun handleOutsideUserTouch() {
        if (activeJob?.isActive != true) return
        if (activeMode == AgentMode.GUIDE) return // In GUIDE mode the user is supposed to tap!
        if (isAgentDispatching.get()) return
        val now = SystemClock.uptimeMillis()
        if (now - taskStartMs.get() < 1500L) return
        if (now - lastAgentGestureEndMs.get() < 450L) return
        if (rootInActiveWindow?.packageName?.toString() == packageName) return
        if (!ConfigStore.load(this).yieldOnUserTouch) return

        // Skydive User-Input Priority: pause cleanly & keep checkpoint so user can tap RESUME anytime
        pauseTask("Yielded to you · tap RESUME")
    }

    private fun togglePauseOrResume() {
        if (activeJob?.isActive == true) {
            pauseTask("Paused · tap RESUME")
        } else {
            resumeFromCheckpoint()
        }
    }

    fun pauseTask(reason: String) {
        isPaused.set(true)
        activeJob?.cancel()
        activeJob = null
        isAgentDispatching.set(false)
        voice?.stopSpeaking()
        overlay?.setPauseState(visible = true, isPaused = true)
        overlay?.updateStatus(reason)
    }

    fun resumeFromCheckpoint(): Boolean {
        val cp = MemoryStore.loadCheckpoint(this) ?: return false
        runGoalInternal(cp.goal, checkpoint = cp)
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        lastScreenChangeMs.set(SystemClock.uptimeMillis())
        uiChangeSignal.getAndSet(null)?.complete(Unit)
    }

    override fun onInterrupt() {
        pauseTask("Interrupted · tap RESUME")
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.action == KeyEvent.ACTION_DOWN) {
            val now = SystemClock.uptimeMillis()
            if (now - lastVolDownMs < 600L) {
                emergencyStop("Volume-Down Kill Switch!", clearCheckpoint = false)
                lastVolDownMs = 0L
                return true
            }
            lastVolDownMs = now
        }
        return super.onKeyEvent(event)
    }

    private fun triggerVoiceCommand() {
        overlay?.updateStatus("Listening...")
        voice?.listenOnce(
            onPartial = { partial -> overlay?.updateStatus("...${partial.take(24)}") },
            onResult = { spoken -> handleUserCommandOrSteer(spoken) },
            onError = { err -> overlay?.updateStatus(err) }
        )
    }

    private fun handleUserCommandOrSteer(input: String) {
        if (activeJob?.isActive == true) {
            liveSteerNote.set(input)
            overlay?.updateStatus("Steer: ${input.take(22)}")
        } else {
            runGoal(input)
        }
    }

    fun runGoal(goal: String) {
        MemoryStore.clearCheckpoint(this)
        runGoalInternal(goal, checkpoint = null)
    }

    private fun runGoalInternal(goal: String, checkpoint: TaskCheckpoint?) {
        val cfg = ConfigStore.load(this)
        if (cfg.baseUrl.isBlank() || cfg.modelId.isBlank()) {
            overlay?.updateStatus("Set URL + Model in SkydiveDroid!")
            return
        }
        activeJob?.cancel()
        firewall.resetSession()
        isPaused.set(false)
        taskStartMs.set(SystemClock.uptimeMillis())
        liveSteerNote.set("")
        activeMode = cfg.agentMode
        overlay?.show(activeMode)
        overlay?.setPauseState(visible = true, isPaused = false)
        overlay?.clearGraphics()

        activeJob = scope.launch {
            val history = checkpoint?.recentHistory?.toMutableList() ?: mutableListOf()
            var checklist = checkpoint?.checklist ?: emptyList()
            var currentMilestone = checkpoint?.currentMilestone ?: 0
            var scratchpad = checkpoint?.scratchpad ?: ""
            var compactedSummary = checkpoint?.compactedSummary ?: ""
            val startStep = checkpoint?.stepIndex ?: 1

            var forceVisionNext = false
            var lastUiHash = 0
            var sameScreenCount = 0

            fun updateMilestoneHud() {
                if (checklist.isNotEmpty()) {
                    val idx = currentMilestone.coerceIn(0, checklist.lastIndex)
                    overlay?.updateMilestone("[${idx + 1}/${checklist.size}] ${checklist[idx]}")
                } else {
                    overlay?.updateMilestone(null)
                }
            }
            updateMilestoneHud()

            try {
                for (step in startStep..cfg.maxSteps) {
                    val isGame = activeMode == AgentMode.GAME || cfg.visionMode == VisionMode.GAME_GRID
                    val isGuide = activeMode == AgentMode.GUIDE

                    val (pkg, nodes, nodeRefs) = if (isGame) {
                        Triple(rootInActiveWindow?.packageName?.toString() ?: "game", emptyList(), emptyMap())
                    } else dumpUiTreeMultiWindow()
                    val compactTree = if (isGame) "(GAME_GRID mode: aim using 0..1000 grid)" else buildCompactTree(nodes)

                    val uiHash = (pkg + compactTree).hashCode()
                    if (!isGame && !isGuide && step > startStep && uiHash == lastUiHash) sameScreenCount++ else sameScreenCount = 0
                    lastUiHash = uiHash

                    var reflectionHint = ""
                    if (sameScreenCount >= 2) {
                        reflectionHint = if (sameScreenCount >= 4) {
                            "[SELF-REFLECTION: Screen frozen for $sameScreenCount steps! Try scroll_screen, press_key(\"back\"), or open_app to recover.]"
                        } else {
                            "[SELF-REFLECTION: Screen unchanged for $sameScreenCount steps! Previous action had no effect. Use Set-of-Mark image, scroll_screen, tap_xy, or back.]"
                        }
                        forceVisionNext = true
                    }

                    val needVision = isGame || isGuide || when (cfg.visionMode) {
                        VisionMode.ALWAYS, VisionMode.GAME_GRID -> true
                        VisionMode.OFF -> false
                        VisionMode.ADAPTIVE -> forceVisionNext || nodes.size < 4
                    }
                    forceVisionNext = false

                    val screenshot = if (needVision) {
                        ScreenCaptureService.instance.get()?.captureBase64Jpeg(
                            quality = 56,
                            drawCoordGrid = isGame,
                            somNodes = if (!isGame && cfg.enableSetOfMark) nodes else emptyList()
                        )
                    } else null

                    val badge = when {
                        isGame -> "[GAME]"
                        isGuide -> "[GUIDE]"
                        screenshot != null && cfg.enableSetOfMark -> "[SoM]"
                        screenshot != null -> "[IMG]"
                        else -> "[A11y]"
                    }
                    overlay?.updateStatus("S$step $badge...")

                    // Compact older history automatically so big tasks stay fast even at step 100+
                    if (history.size > 14) {
                        val dropped = history.take(6).joinToString(" -> ")
                        compactedSummary = "$compactedSummary; $dropped".trim(';', ' ').takeLast(1400)
                        repeat(6) { history.removeAt(0) }
                    }

                    // Persist checkpoint before each model step so pause/crash is always resumable
                    MemoryStore.saveCheckpoint(
                        this@SkydiveAccessibilityService,
                        TaskCheckpoint(
                            goal = goal,
                            stepIndex = step,
                            checklist = checklist,
                            currentMilestone = currentMilestone,
                            scratchpad = scratchpad,
                            compactedSummary = compactedSummary,
                            recentHistory = history.toList(),
                            updatedAtMs = System.currentTimeMillis()
                        )
                    )

                    val checklistPrompt = if (checklist.isEmpty()) "" else {
                        checklist.mapIndexed { idx, s ->
                            val mark = when {
                                idx < currentMilestone -> "[x]"
                                idx == currentMilestone -> "[>]"
                                else -> "[ ]"
                            }
                            "$mark ${idx + 1}. $s"
                        }.joinToString("\n")
                    }

                    val appTips = MemoryStore.getTipsForPackage(this@SkydiveAccessibilityService, pkg)
                    val steer = liveSteerNote.getAndSet("")
                    val screenAgeMs = (SystemClock.uptimeMillis() - lastScreenChangeMs.get()).coerceAtLeast(0L)

                    val res = client.nextStep(
                        config = cfg,
                        activeMode = activeMode,
                        userGoal = goal,
                        steerNote = steer,
                        savedAppTips = appTips,
                        checklistText = checklistPrompt,
                        scratchpad = scratchpad,
                        compactedSummary = compactedSummary,
                        reflectionHint = reflectionHint,
                        msSinceScreenChange = screenAgeMs,
                        stepNumber = step,
                        maxSteps = cfg.maxSteps,
                        stepHistory = history,
                        packageName = pkg,
                        compactUiTree = compactTree,
                        screenshotBase64 = screenshot
                    )
                    overlay?.updateStatus("S$step · ${res.latencyMs}ms")

                    if (res.toolCalls.isEmpty()) {
                        val reply = res.assistantText.ifBlank { "Done." }
                        overlay?.updateStatus("${res.latencyMs}ms: $reply")
                        if (cfg.speakReplies) voice?.speak(reply)
                        MemoryStore.clearCheckpoint(this@SkydiveAccessibilityService)
                        overlay?.setPauseState(visible = false, isPaused = false)
                        break
                    }

                    val (screenW, screenH) = getPhysicalScreenSize()
                    var finished = false
                    var drewTeachingShapeThisTurn = false

                    for (call in res.toolCalls) {
                        val nodeId = when {
                            call.args.has("id") -> call.args.optInt("id", -1)
                            call.args.has("node_id") -> call.args.optInt("node_id", -1)
                            else -> -1
                        }
                        val targetNode = nodes.firstOrNull { it.id == nodeId }
                        val tapX = when (call.name) {
                            "tap_node" -> targetNode?.centerX
                            "tap_xy", "double_tap", "long_press" -> call.args.optInt("x", 500) / 1000f * screenW
                            else -> null
                        }
                        val tapY = when (call.name) {
                            "tap_node" -> targetNode?.centerY
                            "tap_xy", "double_tap", "long_press" -> call.args.optInt("y", 500) / 1000f * screenH
                            else -> null
                        }

                        // Enforce GUIDE mode strictly: block mutating touch/type actions so it only teaches!
                        if (isGuide && call.name in setOf("tap_node", "tap_xy", "double_tap", "long_press", "drag_hold", "pinch_zoom", "tap_sequence", "type_text", "scroll_screen")) {
                            if (tapX != null && tapY != null) {
                                overlay?.addShape(OverlayShape("circle", tapX, tapY, label = targetNode?.text?.ifBlank { "Tap here" } ?: "Tap here"), clearPrevious = true)
                                drewTeachingShapeThisTurn = true
                            }
                            continue
                        }

                        // 2-Tier Safety Monitor (Tier-1 local probe -> Tier-2 LLM verifier -> User Pause)
                        var verdict = firewall.inspectAction(
                            pkg, call.name, targetNode, tapX, tapY,
                            gameSafetyRelaxed = isGame || cfg.gameSafetyRelaxed
                        )
                        if (verdict.verdict == SafetyVerdict.WARN_TIER2 && cfg.enableTier2Safety) {
                            overlay?.updateStatus("Tier-2 safety check...")
                            val t2 = client.verifyTier2Risk(cfg, goal, "${call.name}: ${verdict.reason}")
                            verdict = if (t2.allow) {
                                SafetyResult(SafetyVerdict.ALLOW, t2.reason)
                            } else {
                                SafetyResult(SafetyVerdict.REQUIRE_CONFIRMATION, t2.reason)
                            }
                        }

                        if (verdict.verdict == SafetyVerdict.HARD_BLOCK) {
                            if (cfg.speakReplies) voice?.speak(verdict.reason)
                            pauseTask("BLOCKED: ${verdict.reason.take(22)}")
                            return@launch
                        }
                        if (verdict.verdict == SafetyVerdict.REQUIRE_CONFIRMATION) {
                            overlay?.updateStatus("Review action")
                            val approved = awaitUserConfirmation(verdict.reason)
                            if (!approved) {
                                pauseTask("Cancelled · tap RESUME")
                                return@launch
                            }
                        }

                        val waiter = CompletableDeferred<Unit>()
                        uiChangeSignal.set(waiter)

                        when (call.name) {
                            "open_app" -> {
                                val q = call.args.optString("query", "")
                                val launched = launchAppByQuery(q)
                                history.add(if (launched) "open_app($q)=OK" else "open_app($q)=NOT_FOUND")
                                delay(650)
                            }
                            "list_apps" -> {
                                scratchpad = "$scratchpad\nINSTALLED_APPS: ${getInstalledAppSummary()}".trim().takeLast(3800)
                                history.add("list_apps")
                            }
                            "open_url" -> {
                                val url = call.args.optString("url", "")
                                openUrlInBrowser(url)
                                history.add("open_url($url)")
                                delay(700)
                            }
                            "see_screen" -> { forceVisionNext = true; history.add("see_screen") }
                            "set_checklist" -> {
                                val arr = call.args.optJSONArray("steps")
                                if (arr != null && arr.length() > 0) {
                                    checklist = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                                }
                                currentMilestone = call.args.optInt("current_index", currentMilestone)
                                updateMilestoneHud()
                                history.add("checklist(${currentMilestone + 1}/${checklist.size})")
                            }
                            "save_note" -> {
                                val note = call.args.optString("note", "")
                                val append = call.args.optBoolean("append", true)
                                scratchpad = if (append && scratchpad.isNotBlank()) "$scratchpad\n$note" else note
                                scratchpad = scratchpad.takeLast(3800)
                                history.add("save_note")
                            }
                            "save_tip" -> {
                                MemoryStore.saveTip(this@SkydiveAccessibilityService, call.args.optString("app", pkg), call.args.optString("tip"))
                                history.add("saved_tip")
                            }
                            "set_clipboard" -> {
                                val txt = call.args.optString("text", "")
                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("skydive_clip", txt))
                                history.add("set_clip")
                            }
                            "read_clipboard" -> {
                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this@SkydiveAccessibilityService)?.toString().orEmpty()
                                if (clip.isNotBlank()) {
                                    scratchpad = "$scratchpad\nCLIPBOARD: ${clip.take(1200)}".trim().takeLast(3800)
                                }
                                history.add("read_clip")
                            }
                            "wait_ms" -> {
                                val ms = call.args.optLong("ms", 1000L).coerceIn(200L, 5000L)
                                delay(ms); history.add("wait(${ms}ms)")
                            }
                            "scroll_screen" -> {
                                val dir = call.args.optString("direction", "down")
                                val (x1, y1, x2, y2) = when (dir) {
                                    "up" -> listOf(screenW * 0.5f, screenH * 0.30f, screenW * 0.5f, screenH * 0.78f)
                                    "left" -> listOf(screenW * 0.80f, screenH * 0.5f, screenW * 0.20f, screenH * 0.5f)
                                    "right" -> listOf(screenW * 0.20f, screenH * 0.5f, screenW * 0.80f, screenH * 0.5f)
                                    else -> listOf(screenW * 0.5f, screenH * 0.78f, screenW * 0.5f, screenH * 0.28f)
                                }
                                overlay?.glideCursorTo(x2, y2, 180L, "Scroll $dir")
                                dispatchSwipe(x1, y1, x2, y2, 240L)
                                delay(270)
                                history.add("scroll($dir)")
                            }
                            "tap_node", "tap_xy" -> {
                                if (tapX != null && tapY != null) {
                                    val lbl = targetNode?.text?.take(12).orEmpty()
                                    if (cfg.cursorSpeed.glideMs > 0L) {
                                        overlay?.glideCursorTo(tapX, tapY, cfg.cursorSpeed.glideMs, lbl)
                                        delay(cfg.cursorSpeed.glideMs)
                                    } else {
                                        overlay?.glideCursorTo(tapX, tapY, 0L, lbl)
                                    }
                                    dispatchTap(tapX, tapY, cfg.cursorSpeed.tapMs)
                                    history.add(if (call.name == "tap_node") "tap($nodeId)" else "xy(${tapX.toInt()},${tapY.toInt()})")
                                }
                            }
                            "double_tap" -> {
                                if (tapX != null && tapY != null) {
                                    overlay?.glideCursorTo(tapX, tapY, cfg.cursorSpeed.glideMs / 2, "2x")
                                    dispatchTap(tapX, tapY, 25L); delay(75); dispatchTap(tapX, tapY, 25L)
                                    history.add("2xtap")
                                }
                            }
                            "long_press" -> {
                                if (tapX != null && tapY != null) {
                                    val ms = call.args.optLong("ms", 700L).coerceIn(200L, 4000L)
                                    overlay?.glideCursorTo(tapX, tapY, cfg.cursorSpeed.glideMs, "Hold")
                                    dispatchTap(tapX, tapY, ms); delay(ms + 40)
                                    history.add("hold(${ms}ms)")
                                }
                            }
                            "drag_hold" -> {
                                val x1 = call.args.optInt("x1", 500) / 1000f * screenW
                                val y1 = call.args.optInt("y1", 800) / 1000f * screenH
                                val x2 = call.args.optInt("x2", 500) / 1000f * screenW
                                val y2 = call.args.optInt("y2", 250) / 1000f * screenH
                                val ms = call.args.optLong("ms", 180L).coerceIn(80L, 3000L)
                                overlay?.glideCursorTo(x2, y2, ms, "Drag")
                                dispatchSwipe(x1, y1, x2, y2, ms); delay(ms + 30)
                                history.add("drag")
                            }
                            "pinch_zoom" -> {
                                val cx = call.args.optInt("cx", 500) / 1000f * screenW
                                val cy = call.args.optInt("cy", 500) / 1000f * screenH
                                val zoomIn = call.args.optBoolean("zoom_in", true)
                                dispatchPinch(cx, cy, zoomIn, screenW); delay(320)
                                history.add(if (zoomIn) "zoom_in" else "zoom_out")
                            }
                            "tap_sequence" -> {
                                val pts = call.args.optJSONArray("points")
                                if (pts != null) {
                                    for (i in 0 until pts.length().coerceAtMost(12)) {
                                        val pt = pts.getJSONObject(i)
                                        val px = pt.optInt("x", 500) / 1000f * screenW
                                        val py = pt.optInt("y", 500) / 1000f * screenH
                                        val d = pt.optLong("delay_ms", 85L).coerceIn(30L, 1500L)
                                        overlay?.glideCursorTo(px, py, 0L, "#${i + 1}")
                                        dispatchTap(px, py, 22L); delay(d)
                                    }
                                    history.add("tap_seq(${pts.length()})")
                                }
                            }
                            "type_text" -> {
                                val text = call.args.optString("text", "")
                                val submit = call.args.optBoolean("submit", false)
                                val ref = nodeRefs[nodeId]
                                if (ref != null) {
                                    typeIntoNodeWithWebViewFallback(ref, text, submit)
                                    history.add("type($nodeId)")
                                }
                            }
                            "press_key" -> {
                                when (call.args.optString("key")) {
                                    "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                                    "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                                    "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                                    "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                                    "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                                }
                                history.add("key(${call.args.optString("key")})")
                            }
                            "draw_shape" -> {
                                val shapeType = call.args.optString("shape", "circle")
                                val ax = call.args.optInt("x", 500) / 1000f * screenW
                                val ay = call.args.optInt("y", 500) / 1000f * screenH
                                val ax2 = if (call.args.has("x2")) call.args.optInt("x2") / 1000f * screenW else 0f
                                val ay2 = if (call.args.has("y2")) call.args.optInt("y2") / 1000f * screenH else 0f
                                val lbl = call.args.optString("label", "")
                                val clearPrev = call.args.optBoolean("clear_previous", false)
                                val bg = runCatching { Color.parseColor(call.args.optString("bg_color", "#EB0B1120")) }.getOrDefault(Color.parseColor("#EB0B1120"))
                                val tc = runCatching { Color.parseColor(call.args.optString("text_color", "#FFFFFF")) }.getOrDefault(Color.WHITE)
                                overlay?.addShape(OverlayShape(shapeType, ax, ay, ax2, ay2, lbl, bg, tc), clearPrevious = clearPrev)
                                if (lbl.isNotBlank()) {
                                    overlay?.updateStatus(lbl)
                                    if (cfg.speakReplies) voice?.speak(lbl)
                                }
                                drewTeachingShapeThisTurn = true
                                history.add("draw($shapeType)")
                            }
                            "clear_shapes" -> {
                                overlay?.clearShapesOnly()
                                history.add("clear_shapes")
                            }
                            "done" -> {
                                val summary = call.args.optString("summary", "Done")
                                overlay?.clearGraphics()
                                overlay?.updateMilestone(null)
                                overlay?.updateStatus("${res.latencyMs}ms · $summary")
                                overlay?.setPauseState(visible = false, isPaused = false)
                                MemoryStore.clearCheckpoint(this@SkydiveAccessibilityService)
                                if (cfg.speakReplies) voice?.speak(summary)
                                finished = true
                            }
                        }

                        if (!finished && call.name !in setOf(
                                "see_screen", "set_checklist", "save_note", "save_tip",
                                "list_apps", "wait_ms", "open_app", "open_url",
                                "draw_shape", "clear_shapes", "set_clipboard", "read_clipboard"
                            )
                        ) {
                            val capMs = if (isGame) 120L else 240L
                            withTimeoutOrNull(capMs) { waiter.await() }
                            delay(if (isGame) 35L else 55L)
                        }
                    }

                    // In GUIDE mode (or when drawing teaching overlays), wait for the user to follow the step!
                    if (!finished && drewTeachingShapeThisTurn) {
                        if (isGuide) {
                            overlay?.updateStatus("Your turn! Watching...")
                            val userWaiter = CompletableDeferred<Unit>()
                            uiChangeSignal.set(userWaiter)
                            withTimeoutOrNull(25_000L) { userWaiter.await() }
                            delay(500L)
                            overlay?.clearShapesOnly()
                        } else {
                            // Single-shot "where is X" in ACT mode
                            MemoryStore.clearCheckpoint(this@SkydiveAccessibilityService)
                            overlay?.setPauseState(visible = false, isPaused = false)
                            finished = true
                        }
                    }

                    if (finished) {
                        if (cfg.handsFreeVoice) {
                            delay(800)
                            triggerVoiceCommand()
                        }
                        break
                    }
                }
            } catch (_: CancellationException) {
                // Clean pause or stop
            } catch (e: Exception) {
                overlay?.setPauseState(visible = true, isPaused = true)
                overlay?.updateStatus("Err (tap RESUME): ${e.message?.take(22)}")
            }
        }
    }

    private fun typeIntoNodeWithWebViewFallback(node: AccessibilityNodeInfo, text: String, submit: Boolean) {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val bundle = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)
        if (!ok) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("skydive_input", text))
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
        if (submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
    }

    private fun launchAppByQuery(query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isBlank()) return false
        val pm = packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val match = apps.firstOrNull { it.activityInfo.packageName.lowercase() == q }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == q }
            ?: apps.firstOrNull {
                it.loadLabel(pm).toString().lowercase().contains(q) ||
                    it.activityInfo.packageName.lowercase().contains(q)
            } ?: return false
        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        return true
    }

    private fun getInstalledAppSummary(): String {
        val pm = packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(pm).toString().trim() }
            .distinct().sorted().take(60).joinToString(", ")
    }

    private fun openUrlInBrowser(rawUrl: String) {
        val url = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) rawUrl else "https://$rawUrl"
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun dispatchPinch(cx: Float, cy: Float, zoomIn: Boolean, screenW: Float) {
        val near = screenW * 0.08f
        val far = screenW * 0.28f
        val p1 = Path().apply {
            if (zoomIn) { moveTo(cx - near, cy); lineTo(cx - far, cy) } else { moveTo(cx - far, cy); lineTo(cx - near, cy) }
        }
        val p2 = Path().apply {
            if (zoomIn) { moveTo(cx + near, cy); lineTo(cx + far, cy) } else { moveTo(cx + far, cy); lineTo(cx + near, cy) }
        }
        dispatchGestureSafe(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p1, 0L, 260L))
                .addStroke(GestureDescription.StrokeDescription(p2, 0L, 260L))
                .build()
        )
    }

    private fun dispatchTap(x: Float, y: Float, durMs: Long) {
        val path = Path().apply { moveTo(x, y) }
        dispatchGestureSafe(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, durMs)).build())
    }

    private fun dispatchSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durMs: Long) {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        dispatchGestureSafe(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, durMs)).build())
    }

    private fun dispatchGestureSafe(gesture: GestureDescription) {
        isAgentDispatching.set(true)
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                lastAgentGestureEndMs.set(SystemClock.uptimeMillis())
                isAgentDispatching.set(false)
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                lastAgentGestureEndMs.set(SystemClock.uptimeMillis())
                isAgentDispatching.set(false)
            }
        }, null)
        if (!ok) {
            lastAgentGestureEndMs.set(SystemClock.uptimeMillis())
            isAgentDispatching.set(false)
        }
    }

    private fun buildCompactTree(nodes: List<UiNodeInfo>): String {
        if (nodes.isEmpty()) return "(empty-call see_screen)"
        val sb = StringBuilder(nodes.size * 40)
        for (n in nodes) {
            val type = n.className.substringAfterLast('.').take(10)
            val label = n.text.ifBlank { n.desc }.ifBlank { n.resourceId.substringAfterLast('/') }
                .replace("\n", " ").take(34)
            val flags = buildString {
                if (n.clickable) append('C')
                if (n.editable) append('E')
                if (n.scrollable) append('S')
                if (n.checked) append('X')
            }
            sb.append(n.id).append('|').append(type).append('|')
                .append('"').append(label).append('"').append('|')
                .append(flags).append('|')
                .append(n.centerX.toInt()).append(',').append(n.centerY.toInt()).append('\n')
        }
        return sb.toString()
    }

    private suspend fun awaitUserConfirmation(reason: String): Boolean =
        suspendCancellableCoroutine { cont ->
            overlay?.requestConfirmation(reason) { approved ->
                if (cont.isActive) cont.resume(approved)
            }
        }

    fun emergencyStop(reason: String, clearCheckpoint: Boolean = false) {
        activeJob?.cancel()
        activeJob = null
        isPaused.set(false)
        liveSteerNote.set("")
        isAgentDispatching.set(false)
        voice?.stopSpeaking()
        overlay?.clearGraphics()
        overlay?.updateMilestone(null)
        if (clearCheckpoint) {
            MemoryStore.clearCheckpoint(this)
            overlay?.setPauseState(visible = false, isPaused = false)
        } else {
            val hasCp = MemoryStore.loadCheckpoint(this) != null
            overlay?.setPauseState(visible = hasCp, isPaused = hasCp)
        }
        overlay?.updateStatus(reason)
    }

    private fun getPhysicalScreenSize(): Pair<Float, Float> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width().toFloat() to b.height().toFloat()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels.toFloat() to dm.heightPixels.toFloat()
        }
    }

    private fun dumpUiTreeMultiWindow(): Triple<String, List<UiNodeInfo>, Map<Int, AccessibilityNodeInfo>> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            windows?.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                ?.sortedByDescending { it.layer }
                ?.forEach { w -> w.root?.let { roots.add(it) } }
        }
        if (roots.isEmpty()) {
            rootInActiveWindow?.let { roots.add(it) }
        }
        if (roots.isEmpty()) return Triple("unknown", emptyList(), emptyMap())

        val pkg = roots.firstOrNull()?.packageName?.toString() ?: "unknown"
        val out = mutableListOf<UiNodeInfo>()
        val refs = mutableMapOf<Int, AccessibilityNodeInfo>()
        var nextId = 1

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || out.size >= 115) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val txt = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val resId = node.viewIdResourceName.orEmpty()
            val useful = node.isClickable || node.isEditable || node.isScrollable || txt.isNotEmpty() || desc.isNotEmpty()
            if (useful && rect.width() > 4 && rect.height() > 4) {
                val id = nextId++
                out.add(
                    UiNodeInfo(
                        id = id, text = txt.take(40), desc = desc.take(40),
                        className = node.className?.toString().orEmpty(), resourceId = resId,
                        clickable = node.isClickable, editable = node.isEditable,
                        scrollable = node.isScrollable, checked = node.isChecked,
                        isPassword = node.isPassword,
                        left = rect.left, top = rect.top, right = rect.right, bottom = rect.bottom
                    )
                )
                refs[id] = node
            }
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }

        for (r in roots) walk(r)
        return Triple(pkg, out, refs)
    }

    override fun onDestroy() {
        hideOverlay()
        voice?.shutdown()
        instance.set(null)
        super.onDestroy()
    }
}
