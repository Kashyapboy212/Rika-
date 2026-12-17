package app.shilex.android.agent

import app.shilex.android.control.ControlRules
import org.json.JSONObject

/**
 * Explicit computer-use AI agent lifecycle stages shown live in the Screen Control UI.
 */
enum class AgentStage(val label: String, val stepNumber: Int) {
    Idle("Idle", 0),
    See("SEE", 1),
    Think("THINK", 2),
    Plan("PLAN", 3),
    Confirm("CONFIRM", 4),
    Act("ACT", 5),
    Verify("VERIFY", 6),
    Completed("Done", 6),
    Failed("Needs attention", 0),
    Stopped("Emergency stopped", 0),
}

enum class AgentActionType {
    OPEN_APP,
    TAP,
    TAP_BY_SIGHT,
    TYPE_TEXT,
    SCROLL_DOWN,
    SCROLL_UP,
    PRESS_BACK,
    PRESS_HOME,
    ANALYZE_SCREEN,
    HAND_TO_USER,
    ANSWER_ONLY,
    ;

    companion object {
        fun fromRaw(raw: String): AgentActionType = when (raw.trim().uppercase()) {
            "OPEN_APP", "LAUNCH_APP", "OPEN" -> OPEN_APP
            "TAP", "CLICK", "TAP_ELEMENT" -> TAP
            "TAP_BY_SIGHT", "TAP_SEEN", "CLICK_VISION" -> TAP_BY_SIGHT
            "TYPE_TEXT", "TYPE", "INPUT" -> TYPE_TEXT
            "SCROLL_DOWN" -> SCROLL_DOWN
            "SCROLL_UP" -> SCROLL_UP
            "PRESS_BACK", "BACK" -> PRESS_BACK
            "PRESS_HOME", "HOME" -> PRESS_HOME
            "ANALYZE_SCREEN", "READ_SCREEN", "SEE_SCREEN" -> ANALYZE_SCREEN
            "HAND_TO_USER", "USER_ACTION", "HANDOVER" -> HAND_TO_USER
            else -> ANSWER_ONLY
        }
    }
}

enum class StepStatus {
    Pending,
    WaitingConfirmation,
    Running,
    Completed,
    Failed,
    Skipped,
    Blocked,
}

data class PlannedStep(
    val id: String,
    val title: String,
    val actionType: AgentActionType,
    val target: String = "",
    val textValue: String = "",
    val risk: ControlRules.Risk = ControlRules.Risk.Safe,
    val requiresConfirmation: Boolean = false,
    val status: StepStatus = StepStatus.Pending,
    val resultNote: String = "",
)

data class PendingConfirmation(
    val stepId: String,
    val title: String,
    val reason: String,
    val risk: ControlRules.Risk,
)

data class AgentExecutionState(
    val stage: AgentStage = AgentStage.Idle,
    val goal: String = "",
    val currentAppName: String = "",
    val currentAppPackage: String = "",
    val statusMessage: String = "Ready — tap Start or enter a task goal",
    val currentAction: String = "",
    val steps: List<PlannedStep> = emptyList(),
    val activeStepIndex: Int = -1,
    val pendingConfirmation: PendingConfirmation? = null,
    val finalAnswer: String = "",
    val errorMessage: String? = null,
    val emergencyStopped: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    val isBusy: Boolean
        get() = stage in setOf(
            AgentStage.See,
            AgentStage.Think,
            AgentStage.Plan,
            AgentStage.Confirm,
            AgentStage.Act,
            AgentStage.Verify,
        )

    val progressFraction: Float
        get() = when {
            steps.isNotEmpty() -> {
                val finished = steps.count { it.status == StepStatus.Completed || it.status == StepStatus.Skipped }
                (finished.toFloat() / steps.size.toFloat()).coerceIn(0f, 1f)
            }
            stage == AgentStage.See -> 0.16f
            stage == AgentStage.Think -> 0.33f
            stage == AgentStage.Plan -> 0.50f
            stage == AgentStage.Confirm -> 0.66f
            stage == AgentStage.Act -> 0.83f
            stage == AgentStage.Verify -> 0.92f
            stage == AgentStage.Completed -> 1f
            else -> 0f
        }
}

data class AgentPlanResponse(
    val thinking: String,
    val answer: String,
    val steps: List<PlannedStep>,
)

/**
 * Pure parser and safety classifier for AI-generated agent plans.
 * Ensures sensitive actions (send, call, delete, book, pay, transfer) are ALWAYS flagged
 * for explicit user confirmation or user-only handover, even if the LLM omits `requiresConfirmation`.
 */
object AgentPlanParser {

    fun classifyRisk(type: AgentActionType, title: String, target: String, textValue: String = ""): ControlRules.Risk {
        if (type == AgentActionType.OPEN_APP ||
            type == AgentActionType.SCROLL_DOWN ||
            type == AgentActionType.SCROLL_UP ||
            type == AgentActionType.PRESS_BACK ||
            type == AgentActionType.PRESS_HOME ||
            type == AgentActionType.ANALYZE_SCREEN ||
            type == AgentActionType.ANSWER_ONLY
        ) {
            return ControlRules.Risk.Safe
        }
        return ControlRules.clickRisk("$title $target", "")
    }

    fun parsePlan(rawJson: String, fallbackGoal: String): AgentPlanResponse {
        val cleaned = stripCodeFence(rawJson).trim()
        val obj = runCatching { JSONObject(cleaned) }.getOrElse {
            val s = cleaned.indexOf('{')
            val e = cleaned.lastIndexOf('}')
            if (s in 0 until e) runCatching { JSONObject(cleaned.substring(s, e + 1)) }.getOrNull() else null
        } ?: return AgentPlanResponse(
            thinking = "",
            answer = cleaned.ifBlank { "I couldn't build a step plan for \"$fallbackGoal\"." },
            steps = emptyList(),
        )

        val thinking = obj.optString("thinking").trim()
        val answer = obj.optString("answer").trim()
        val arr = obj.optJSONArray("steps")
        val steps = if (arr != null) {
            (0 until minOf(arr.length(), 8)).mapNotNull { idx ->
                val item = arr.optJSONObject(idx) ?: return@mapNotNull null
                val title = item.optString("title").trim().ifBlank { item.optString("action").trim() }
                val actionType = AgentActionType.fromRaw(item.optString("actionType").ifBlank { item.optString("type") })
                val target = item.optString("target").trim()
                val textValue = item.optString("textValue").ifBlank { item.optString("text") }
                if (title.isBlank() && actionType == AgentActionType.ANSWER_ONLY) return@mapNotNull null

                val computedRisk = classifyRisk(actionType, title, target, textValue)
                val modelFlagged = item.optBoolean("requiresConfirmation", false) || item.optBoolean("sensitive", false)
                val mustConfirm = modelFlagged || computedRisk != ControlRules.Risk.Safe
                val normalizedType = if (computedRisk == ControlRules.Risk.Money) {
                    AgentActionType.HAND_TO_USER
                } else {
                    actionType
                }
                PlannedStep(
                    id = "step_${idx + 1}",
                    title = title.ifBlank { normalizedType.name.lowercase().replace('_', ' ') },
                    actionType = normalizedType,
                    target = target,
                    textValue = textValue,
                    risk = computedRisk,
                    requiresConfirmation = mustConfirm,
                )
            }
        } else {
            emptyList()
        }

        return AgentPlanResponse(
            thinking = thinking,
            answer = answer,
            steps = steps,
        )
    }

    private fun stripCodeFence(text: String): String {
        val t = text.trim()
        if (!t.startsWith("```")) return t
        val firstNewline = t.indexOf('\n')
        val lastFence = t.lastIndexOf("```")
        return if (firstNewline > 0 && lastFence > firstNewline) {
            t.substring(firstNewline + 1, lastFence).trim()
        } else {
            t.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        }
    }
}
