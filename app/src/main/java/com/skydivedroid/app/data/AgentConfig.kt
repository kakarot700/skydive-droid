package com.skydivedroid.app.data

import android.content.Context

enum class VisionMode { ADAPTIVE, GAME_GRID, ALWAYS, OFF }

enum class AgentMode { ACT, GUIDE, GAME }

enum class CursorSpeed(val glideMs: Long, val tapMs: Long) {
    SLOW(320L, 65L),
    NORMAL(140L, 40L),
    FASTEST(0L, 22L)
}

data class AgentConfig(
    val apiKey: String = "",
    val baseUrl: String = "https://api.deepseek.com/v1",
    val modelId: String = "deepseek-flash",
    val visionMode: VisionMode = VisionMode.ADAPTIVE,
    val agentMode: AgentMode = AgentMode.ACT,
    val cursorSpeed: CursorSpeed = CursorSpeed.NORMAL,
    val enableSetOfMark: Boolean = true,
    val enableTier2Safety: Boolean = true,
    val yieldOnUserTouch: Boolean = false,
    val handsFreeVoice: Boolean = false,
    val gameSafetyRelaxed: Boolean = false,
    val thinkingMode: Boolean = false,
    val speakReplies: Boolean = true,
    val maxSteps: Int = 120,
    val cachedModels: List<String> = emptyList()
)

object ConfigStore {
    private const val PREFS = "skydive_droid_v6_prefs"

    fun normalizeBaseUrl(raw: String): String {
        var u = raw.trim().trimEnd('/')
        if (u.isEmpty()) return ""
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
        for (s in listOf("/chat/completions", "/completions", "/models")) {
            if (u.endsWith(s, ignoreCase = true)) u = u.removeSuffix(s).trimEnd('/')
        }
        return u
    }

    fun load(context: Context): AgentConfig {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val vMode = runCatching {
            VisionMode.valueOf(p.getString("vision_mode", VisionMode.ADAPTIVE.name) ?: VisionMode.ADAPTIVE.name)
        }.getOrDefault(VisionMode.ADAPTIVE)
        val aMode = runCatching {
            AgentMode.valueOf(p.getString("agent_mode", AgentMode.ACT.name) ?: AgentMode.ACT.name)
        }.getOrDefault(AgentMode.ACT)
        val cSpeed = runCatching {
            CursorSpeed.valueOf(p.getString("cursor_speed", CursorSpeed.NORMAL.name) ?: CursorSpeed.NORMAL.name)
        }.getOrDefault(CursorSpeed.NORMAL)
        val cached = p.getString("cached_models", "")?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()

        return AgentConfig(
            apiKey = p.getString("api_key", "") ?: "",
            baseUrl = p.getString("base_url", "https://api.deepseek.com/v1") ?: "https://api.deepseek.com/v1",
            modelId = p.getString("model_id", "deepseek-flash") ?: "deepseek-flash",
            visionMode = vMode,
            agentMode = aMode,
            cursorSpeed = cSpeed,
            enableSetOfMark = p.getBoolean("enable_som", true),
            enableTier2Safety = p.getBoolean("enable_tier2", true),
            yieldOnUserTouch = p.getBoolean("yield_on_touch", false),
            handsFreeVoice = p.getBoolean("hands_free_voice", false),
            gameSafetyRelaxed = p.getBoolean("game_safety_relaxed", false),
            thinkingMode = p.getBoolean("thinking_mode", false),
            speakReplies = p.getBoolean("speak_replies", true),
            maxSteps = p.getInt("max_steps", 120).coerceIn(10, 200),
            cachedModels = cached
        )
    }

    fun save(context: Context, cfg: AgentConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("api_key", cfg.apiKey.trim())
            .putString("base_url", normalizeBaseUrl(cfg.baseUrl))
            .putString("model_id", cfg.modelId.trim())
            .putString("vision_mode", cfg.visionMode.name)
            .putString("agent_mode", cfg.agentMode.name)
            .putString("cursor_speed", cfg.cursorSpeed.name)
            .putBoolean("enable_som", cfg.enableSetOfMark)
            .putBoolean("enable_tier2", cfg.enableTier2Safety)
            .putBoolean("yield_on_touch", cfg.yieldOnUserTouch)
            .putBoolean("hands_free_voice", cfg.handsFreeVoice)
            .putBoolean("game_safety_relaxed", cfg.gameSafetyRelaxed)
            .putBoolean("thinking_mode", cfg.thinkingMode)
            .putBoolean("speak_replies", cfg.speakReplies)
            .putInt("max_steps", cfg.maxSteps.coerceIn(10, 200))
            .putString("cached_models", cfg.cachedModels.joinToString("\n"))
            .apply()
    }
}
