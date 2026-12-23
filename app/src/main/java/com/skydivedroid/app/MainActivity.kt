package com.skydivedroid.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skydivedroid.app.data.AgentMode
import com.skydivedroid.app.data.ConfigStore
import com.skydivedroid.app.data.CursorSpeed
import com.skydivedroid.app.data.MemoryStore
import com.skydivedroid.app.data.VisionMode
import com.skydivedroid.app.network.UniversalModelClient
import com.skydivedroid.app.service.ScreenCaptureService
import com.skydivedroid.app.service.SkydiveAccessibilityService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF3B82F6),
                    onPrimary = Color.White,
                    background = Color(0xFF0B1120),
                    onBackground = Color.White,
                    surface = Color(0xFF1E293B),
                    onSurface = Color.White
                )
            ) {
                SkydiveHomeScreen()
            }
        }
    }
}

@Composable
fun SkydiveHomeScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val modelClient = remember { UniversalModelClient() }

    var cfg by remember { mutableStateOf(ConfigStore.load(context)) }
    var fetchedModels by remember { mutableStateOf(cfg.cachedModels) }
    var macros by remember { mutableStateOf(MemoryStore.loadMacros(context)) }
    var savedCheckpoint by remember { mutableStateOf(MemoryStore.loadCheckpoint(context)) }
    var modelSearch by remember { mutableStateOf("") }
    var isFetching by remember { mutableStateOf(false) }
    var showModelList by remember { mutableStateOf(false) }
    var testGoal by remember { mutableStateOf("") }
    val tipsCount = remember(cfg) { MemoryStore.getAllTipsCount(context) }
    var statusMsg by remember { mutableStateOf("v6 Skydive Master · ACT/GUIDE/GAME + 200-Step Big-Task Engine · $tipsCount Tips") }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> statusMsg = if (granted) "Mic permission granted" else "Mic permission denied" }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    val captureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            val svcIntent = Intent(context, ScreenCaptureService::class.java).apply {
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, res.resultCode)
                putExtra(ScreenCaptureService.EXTRA_DATA, res.data)
            }
            context.startForegroundService(svcIntent)
            statusMsg = "Transient Set-of-Mark & Game Grid Vision Active"
        } else statusMsg = "Screen capture cancelled"
    }

    fun doFetchModels() {
        if (cfg.baseUrl.isBlank()) { statusMsg = "Paste a Base URL first"; return }
        isFetching = true
        statusMsg = "Fetching all models..."
        scope.launch {
            try {
                val (resolvedUrl, models) = modelClient.fetchModels(cfg.baseUrl, cfg.apiKey)
                fetchedModels = models
                val preferred = models.firstOrNull {
                    it.contains("deepseek-flash", true) || it.contains("v4.1-flash", true)
                } ?: cfg.modelId.takeIf { it in models } ?: models.first()
                cfg = cfg.copy(baseUrl = resolvedUrl, modelId = preferred, cachedModels = models)
                ConfigStore.save(context, cfg)
                showModelList = true
                statusMsg = "Loaded ${models.size} models from $resolvedUrl"
            } catch (e: Exception) {
                statusMsg = "Fetch failed: ${e.message?.take(90)}"
            } finally { isFetching = false }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1120))
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(64.dp))
        Text("SkydiveDroid v6", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(statusMsg, fontSize = 13.sp, color = Color(0xFF60A5FA))

        savedCheckpoint?.let { cp ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF1E3A5F))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Paused Big Task (Step ${cp.stepIndex})", color = Color(0xFFFDE68A), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(cp.goal, color = Color.White, fontSize = 12.5.sp, maxLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val svc = SkydiveAccessibilityService.instance.get()
                            if (svc != null) {
                                ConfigStore.save(context, cfg)
                                svc.resumeFromCheckpoint()
                                statusMsg = "Resuming from step ${cp.stepIndex}..."
                            } else statusMsg = "Enable Accessibility first"
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A), contentColor = Color.White),
                        modifier = Modifier.weight(1f)
                    ) { Text("Resume Task", fontSize = 12.sp) }

                    OutlinedButton(
                        onClick = {
                            MemoryStore.clearCheckpoint(context)
                            savedCheckpoint = null
                            statusMsg = "Cleared saved checkpoint"
                        }
                    ) { Text("Discard", fontSize = 12.sp) }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { cfg = cfg.copy(baseUrl = "https://api.deepseek.com/v1", modelId = "deepseek-flash") },
                modifier = Modifier.weight(1f)
            ) { Text("DeepSeek", fontSize = 11.5.sp) }

            OutlinedButton(
                onClick = { cfg = cfg.copy(baseUrl = "https://openrouter.ai/api/v1", modelId = "deepseek/deepseek-v4.1-flash-1214") },
                modifier = Modifier.weight(1f)
            ) { Text("OpenRouter", fontSize = 11.5.sp) }

            OutlinedButton(
                onClick = { cfg = cfg.copy(baseUrl = "https://api.groq.com/openai/v1") },
                modifier = Modifier.weight(1f)
            ) { Text("Groq", fontSize = 11.5.sp) }
        }

        OutlinedTextField(
            value = cfg.baseUrl,
            onValueChange = { cfg = cfg.copy(baseUrl = it) },
            label = { Text("Custom Base URL (any OpenAI-compatible API)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = cfg.apiKey,
            onValueChange = { cfg = cfg.copy(apiKey = it) },
            label = { Text("API Key") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { doFetchModels() },
                enabled = !isFetching,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D4ED8), contentColor = Color.White),
                modifier = Modifier.weight(1f)
            ) { Text(if (isFetching) "Fetching..." else "Auto-Fetch Models") }

            OutlinedButton(
                onClick = { showModelList = !showModelList },
                enabled = fetchedModels.isNotEmpty()
            ) { Text(if (showModelList) "Hide (${fetchedModels.size})" else "Pick (${fetchedModels.size})") }
        }

        OutlinedTextField(
            value = cfg.modelId,
            onValueChange = { cfg = cfg.copy(modelId = it) },
            label = { Text("Selected Model ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (showModelList && fetchedModels.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF1E293B)).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = modelSearch,
                    onValueChange = { modelSearch = it },
                    label = { Text("Filter ${fetchedModels.size} models...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                val filtered = remember(fetchedModels, modelSearch) {
                    if (modelSearch.isBlank()) fetchedModels.take(40)
                    else fetchedModels.filter { it.contains(modelSearch, ignoreCase = true) }.take(40)
                }
                Column(modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    filtered.forEach { id ->
                        val selected = id == cfg.modelId
                        Text(
                            text = if (selected) "✓ $id" else id,
                            color = if (selected) Color(0xFF60A5FA) else Color.White,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth().clickable {
                                cfg = cfg.copy(modelId = id)
                                ConfigStore.save(context, cfg)
                                showModelList = false
                                statusMsg = "Selected: $id"
                            }.padding(vertical = 8.dp, horizontal = 6.dp)
                        )
                        HorizontalDivider(color = Color(0xFF334155))
                    }
                }
            }
        }

        Text("Skydive Mode (Also Switchable Live on Pill)", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            val modeLabels = mapOf(
                AgentMode.ACT to "ACT (Control)",
                AgentMode.GUIDE to "GUIDE (Teach)",
                AgentMode.GAME to "GAME (Grid)"
            )
            AgentMode.values().forEach { mode ->
                val active = cfg.agentMode == mode
                Button(
                    onClick = { cfg = cfg.copy(agentMode = mode) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when {
                            active && mode == AgentMode.GAME -> Color(0xFF7C3AED)
                            active && mode == AgentMode.GUIDE -> Color(0xFF0284C7)
                            active -> Color(0xFF0F766E)
                            else -> Color(0xFF1E293B)
                        },
                        contentColor = Color.White
                    ),
                    modifier = Modifier.weight(1f)
                ) { Text(modeLabels[mode] ?: "", fontSize = 11.sp) }
            }
        }

        Text("Big-Task Step Budget", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(50, 120, 200).forEach { steps ->
                val active = cfg.maxSteps == steps
                Button(
                    onClick = { cfg = cfg.copy(maxSteps = steps) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (active) Color(0xFF1D4ED8) else Color(0xFF1E293B),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.weight(1f)
                ) { Text("$steps steps", fontSize = 12.sp) }
            }
        }

        Text("Virtual Cursor Speed", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            CursorSpeed.values().forEach { speed ->
                val active = cfg.cursorSpeed == speed
                Button(
                    onClick = { cfg = cfg.copy(cursorSpeed = speed) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (active) Color(0xFF1D4ED8) else Color(0xFF1E293B),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.weight(1f)
                ) { Text(speed.name.lowercase().replaceFirstChar { it.uppercase() }, fontSize = 12.sp) }
            }
        }

        Text("Vision Mode", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            val labels = mapOf(
                VisionMode.ADAPTIVE to "Fast SoM",
                VisionMode.GAME_GRID to "Game Grid",
                VisionMode.ALWAYS to "Browser+",
                VisionMode.OFF to "Tree Only"
            )
            VisionMode.values().forEach { mode ->
                val active = cfg.visionMode == mode
                Button(
                    onClick = { cfg = cfg.copy(visionMode = mode) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (active) Color(0xFF0F766E) else Color(0xFF1E293B),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.weight(1f)
                ) { Text(labels[mode] ?: "", fontSize = 11.sp) }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Touch-Anywhere Instant Yield", color = Color.White, fontSize = 14.sp)
                Text("Touching screen pauses cleanly with Resume checkpoint", color = Color(0xFF94A3B8), fontSize = 12.sp)
            }
            Switch(checked = cfg.yieldOnUserTouch, onCheckedChange = { cfg = cfg.copy(yieldOnUserTouch = it) })
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("2-Tier Safety Monitor", color = Color.White, fontSize = 14.sp)
                Text("Local probes + fast LLM verifier before risky taps", color = Color(0xFF94A3B8), fontSize = 12.sp)
            }
            Switch(checked = cfg.enableTier2Safety, onCheckedChange = { cfg = cfg.copy(enableTier2Safety = it) })
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Hands-Free Follow-Up Voice", color = Color.White, fontSize = 14.sp)
                Text("Auto-listens for next command after finishing", color = Color(0xFF94A3B8), fontSize = 12.sp)
            }
            Switch(checked = cfg.handsFreeVoice, onCheckedChange = { cfg = cfg.copy(handsFreeVoice = it) })
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Set-of-Mark [id] Vision Badges", color = Color.White, fontSize = 14.sp)
            Switch(checked = cfg.enableSetOfMark, onCheckedChange = { cfg = cfg.copy(enableSetOfMark = it) })
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Relaxed Game Mode (UPI/OTP still blocked)", color = Color.White, fontSize = 14.sp)
            Switch(checked = cfg.gameSafetyRelaxed, onCheckedChange = { cfg = cfg.copy(gameSafetyRelaxed = it) })
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Thinking Mode (deep reasoning)", color = Color.White, fontSize = 14.sp)
            Switch(checked = cfg.thinkingMode, onCheckedChange = { cfg = cfg.copy(thinkingMode = it) })
        }

        Button(
            onClick = { ConfigStore.save(context, cfg); statusMsg = "Saved v6 Master settings!" },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Save Settings") }

        Spacer(Modifier.height(2.dp))
        Text("Permissions & Vivo Whitelist", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                modifier = Modifier.weight(1f)
            ) { Text("1. Accessibility", fontSize = 12.sp) }

            OutlinedButton(
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    captureLauncher.launch(mgr.createScreenCaptureIntent())
                },
                modifier = Modifier.weight(1f)
            ) { Text("2. Screen Vision", fontSize = 12.sp) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                modifier = Modifier.weight(1f)
            ) { Text("3. Microphone", fontSize = 12.sp) }

            OutlinedButton(
                onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } },
                modifier = Modifier.weight(1f)
            ) { Text("4. Battery Unlimit", fontSize = 12.sp) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    ConfigStore.save(context, cfg)
                    val svc = SkydiveAccessibilityService.instance.get()
                    if (svc == null) statusMsg = "Enable SkydiveDroid in Accessibility Settings first"
                    else { svc.showOverlay(); statusMsg = "Skydive v6 Pill Active! Touch anywhere to pause & yield" }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F766E), contentColor = Color.White),
                modifier = Modifier.weight(1f)
            ) { Text("Launch Skydive Pill") }

            OutlinedButton(
                onClick = { SkydiveAccessibilityService.instance.get()?.hideOverlay(); statusMsg = "Overlay hidden" },
                modifier = Modifier.weight(1f)
            ) { Text("Hide") }
        }

        Spacer(Modifier.height(4.dp))
        Text("One-Tap Quick Macros", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        macros.forEach { (title, goal) ->
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF1E293B)).clickable {
                        val svc = SkydiveAccessibilityService.instance.get()
                        if (svc != null) { ConfigStore.save(context, cfg); svc.runGoal(goal) }
                        else statusMsg = "Enable Accessibility first"
                    }.padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                    Text(goal, color = Color(0xFF94A3B8), fontSize = 12.sp, maxLines = 1)
                }
                Text("RUN", color = Color(0xFF60A5FA), fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }

        OutlinedTextField(
            value = testGoal,
            onValueChange = { testGoal = it },
            label = { Text("Type any big multi-app, browser, teaching, or game task...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    val svc = SkydiveAccessibilityService.instance.get()
                    if (svc != null && testGoal.isNotBlank()) { ConfigStore.save(context, cfg); svc.runGoal(testGoal) }
                    else statusMsg = "Enable Accessibility & enter a task"
                },
                modifier = Modifier.weight(1f)
            ) { Text("Run Now") }

            OutlinedButton(
                onClick = {
                    if (testGoal.isNotBlank()) {
                        val label = testGoal.take(22)
                        MemoryStore.saveMacro(context, label, testGoal)
                        macros = MemoryStore.loadMacros(context)
                        statusMsg = "Saved macro '$label'"
                    }
                }
            ) { Text("Save Macro") }
        }
    }
}
