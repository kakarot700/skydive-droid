package com.skydivedroid.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class TaskCheckpoint(
    val goal: String,
    val stepIndex: Int,
    val checklist: List<String>,
    val currentMilestone: Int,
    val scratchpad: String,
    val compactedSummary: String,
    val recentHistory: List<String>,
    val updatedAtMs: Long
)

object MemoryStore {
    private const val TIPS_PREFS = "skydive_app_tips"
    private const val MACROS_PREFS = "skydive_quick_macros"
    private const val CHECKPOINT_PREFS = "skydive_task_checkpoint"

    fun saveTip(context: Context, appKey: String, tip: String) {
        val key = appKey.trim().lowercase().take(60)
        if (key.isBlank() || tip.isBlank()) return
        val prefs = context.getSharedPreferences(TIPS_PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(key, "").orEmpty().split("\n").filter { it.isNotBlank() }.toMutableList()
        val cleanTip = tip.trim().take(180)
        if (!existing.contains(cleanTip)) {
            existing.add(cleanTip)
            prefs.edit().putString(key, existing.takeLast(6).joinToString("\n")).apply()
        }
    }

    fun getTipsForPackage(context: Context, packageName: String): String {
        val prefs = context.getSharedPreferences(TIPS_PREFS, Context.MODE_PRIVATE)
        val lower = packageName.lowercase()
        val matches = mutableListOf<String>()
        for ((k, v) in prefs.all) {
            if (lower.contains(k) || k.contains(lower.substringAfterLast('.'))) {
                (v as? String)?.let { if (it.isNotBlank()) matches.add(it) }
            }
        }
        return matches.joinToString(" | ").take(360)
    }

    fun getAllTipsCount(context: Context): Int =
        context.getSharedPreferences(TIPS_PREFS, Context.MODE_PRIVATE).all.size

    fun saveMacro(context: Context, title: String, goal: String) {
        val t = title.trim().take(36)
        val g = goal.trim().take(300)
        if (t.isBlank() || g.isBlank()) return
        context.getSharedPreferences(MACROS_PREFS, Context.MODE_PRIVATE).edit().putString(t, g).apply()
    }

    fun loadMacros(context: Context): List<Pair<String, String>> {
        val prefs = context.getSharedPreferences(MACROS_PREFS, Context.MODE_PRIVATE)
        val all = prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.sortedBy { it.first }
        if (all.isNotEmpty()) return all
        return listOf(
            "YouTube Lofi" to "Open YouTube, search lofi hip hop beats, and play the first video",
            "Research & Note" to "Open Chrome, search top 3 AI breakthroughs today, collect key points in scratchpad, and open Keep/Notes to write a clean summary",
            "Guide Me" to "Show me step by step using overlay arrows how to check battery usage in Settings"
        )
    }

    fun saveCheckpoint(context: Context, cp: TaskCheckpoint) {
        val json = JSONObject()
            .put("goal", cp.goal)
            .put("stepIndex", cp.stepIndex)
            .put("checklist", JSONArray(cp.checklist))
            .put("currentMilestone", cp.currentMilestone)
            .put("scratchpad", cp.scratchpad.take(4000))
            .put("compactedSummary", cp.compactedSummary.take(1500))
            .put("recentHistory", JSONArray(cp.recentHistory.takeLast(12)))
            .put("updatedAtMs", cp.updatedAtMs)
        context.getSharedPreferences(CHECKPOINT_PREFS, Context.MODE_PRIVATE)
            .edit().putString("active_checkpoint", json.toString()).apply()
    }

    fun loadCheckpoint(context: Context): TaskCheckpoint? {
        val raw = context.getSharedPreferences(CHECKPOINT_PREFS, Context.MODE_PRIVATE)
            .getString("active_checkpoint", null) ?: return null
        return runCatching {
            val j = JSONObject(raw)
            val cl = mutableListOf<String>()
            val clArr = j.optJSONArray("checklist") ?: JSONArray()
            for (i in 0 until clArr.length()) cl.add(clArr.optString(i))
            val hist = mutableListOf<String>()
            val hArr = j.optJSONArray("recentHistory") ?: JSONArray()
            for (i in 0 until hArr.length()) hist.add(hArr.optString(i))
            val goal = j.optString("goal", "")
            if (goal.isBlank()) return null
            TaskCheckpoint(
                goal = goal,
                stepIndex = j.optInt("stepIndex", 1),
                checklist = cl,
                currentMilestone = j.optInt("currentMilestone", 0),
                scratchpad = j.optString("scratchpad", ""),
                compactedSummary = j.optString("compactedSummary", ""),
                recentHistory = hist,
                updatedAtMs = j.optLong("updatedAtMs", 0L)
            )
        }.getOrNull()
    }

    fun clearCheckpoint(context: Context) {
        context.getSharedPreferences(CHECKPOINT_PREFS, Context.MODE_PRIVATE)
            .edit().remove("active_checkpoint").apply()
    }
}
