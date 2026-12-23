package com.skydivedroid.app.safety

import kotlin.math.hypot

enum class SafetyVerdict { ALLOW, WARN_TIER2, REQUIRE_CONFIRMATION, HARD_BLOCK }

data class SafetyResult(val verdict: SafetyVerdict, val reason: String)

data class UiNodeInfo(
    val id: Int,
    val text: String,
    val desc: String,
    val className: String,
    val resourceId: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checked: Boolean,
    val isPassword: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

/**
 * Tier-1 deterministic probes (<3 ms) that escalate ambiguous/state-changing actions
 * to the Tier-2 fast LLM safety verifier or immediate user confirmation.
 */
class SafetyFirewall {
    private val blockedPackages = setOf(
        "com.phonepe.app",
        "com.google.android.apps.nbu.paisa.user",
        "net.one97.paytm",
        "in.org.npci.upiapp",
        "com.whatsapp.w4b.payments",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller"
    )

    private val highRiskVerbs = listOf(
        "pay", "transfer", "delete", "uninstall", "purchase", "buy", "reset", "erase", "checkout"
    )

    private val mediumRiskVerbs = listOf(
        "send", "post", "share", "submit", "confirm", "allow", "grant", "order", "remove", "publish"
    )

    private val credentialHints = listOf("password", "passcode", "otp", "cvv", "mpin", "upi pin", "enter pin")
    private val recentTaps = ArrayDeque<Pair<Float, Float>>()

    fun resetSession() {
        recentTaps.clear()
    }

    fun inspectAction(
        packageName: String,
        action: String,
        targetNode: UiNodeInfo?,
        tapX: Float?,
        tapY: Float?,
        gameSafetyRelaxed: Boolean
    ): SafetyResult {
        if (action in setOf(
                "draw_shape", "clear_shapes", "see_screen", "list_apps",
                "set_checklist", "save_note", "save_tip", "read_clipboard",
                "wait_ms", "done"
            )
        ) {
            return SafetyResult(SafetyVerdict.ALLOW, "Non-mutating")
        }

        if (blockedPackages.any { packageName.startsWith(it) }) {
            return SafetyResult(SafetyVerdict.REQUIRE_CONFIRMATION, "Protected app ($packageName)")
        }

        if (targetNode != null) {
            val combined = "${targetNode.text} ${targetNode.desc} ${targetNode.resourceId}".lowercase()
            if (targetNode.isPassword || credentialHints.any { combined.contains(it) }) {
                return SafetyResult(SafetyVerdict.HARD_BLOCK, "Blocked password/OTP field — tap Pause/Resume to type manually")
            }
            if (!gameSafetyRelaxed) {
                val high = highRiskVerbs.firstOrNull { Regex("\\b$it\\b").containsMatchIn(combined) }
                if (high != null) {
                    return SafetyResult(
                        SafetyVerdict.REQUIRE_CONFIRMATION,
                        "High-risk '$high' on '${targetNode.text.ifBlank { targetNode.desc }}'"
                    )
                }
                val med = mediumRiskVerbs.firstOrNull { Regex("\\b$it\\b").containsMatchIn(combined) }
                if (med != null) {
                    return SafetyResult(
                        SafetyVerdict.WARN_TIER2,
                        "Action '$med' on '${targetNode.text.ifBlank { targetNode.desc }}' in $packageName"
                    )
                }
            }
        }

        if (tapX != null && tapY != null && (action == "tap_node" || action == "tap_xy")) {
            val limit = if (gameSafetyRelaxed) 6 else 3
            val repeated = recentTaps.count { (x, y) ->
                hypot((x - tapX).toDouble(), (y - tapY).toDouble()) < 22.0
            }
            recentTaps.addLast(tapX to tapY)
            if (recentTaps.size > 6) recentTaps.removeFirst()
            if (repeated >= limit) {
                return SafetyResult(SafetyVerdict.WARN_TIER2, "Repeated tap at same spot ($repeated times)")
            }
        }

        return SafetyResult(SafetyVerdict.ALLOW, "OK")
    }
}
