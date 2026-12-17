package app.shilex.android.agent

import app.shilex.android.control.ControlRules
import app.shilex.android.local.LocalCommand
import app.shilex.android.local.LocalRouter
import app.shilex.android.local.ScreenCommandRouter
import app.shilex.android.local.ScreenVoiceIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentWorkflowTest {

    @Test
    fun parsesAgentPlanAndEnforcesSensitiveConfirmationAndPaymentHandover() {
        val raw = """
            ```json
            {
              "thinking": "Need to open WhatsApp, type a reply, confirm send, and avoid auto-pay.",
              "answer": "Ready to assist.",
              "steps": [
                {"title": "Open WhatsApp", "actionType": "OPEN_APP", "target": "WhatsApp", "requiresConfirmation": false},
                {"title": "Scroll down messages", "actionType": "SCROLL_DOWN", "requiresConfirmation": false},
                {"title": "Tap Send button", "actionType": "TAP", "target": "Send", "requiresConfirmation": false},
                {"title": "Tap Pay Now", "actionType": "TAP", "target": "Pay Now", "requiresConfirmation": false}
              ]
            }
            ```
        """.trimIndent()

        val plan = AgentPlanParser.parsePlan(raw, "Send message and check payment")
        assertEquals(4, plan.steps.size)

        // Safe navigation steps do not require blocking confirmation
        assertEquals(AgentActionType.OPEN_APP, plan.steps[0].actionType)
        assertFalse(plan.steps[0].requiresConfirmation)
        assertEquals(AgentActionType.SCROLL_DOWN, plan.steps[1].actionType)
        assertFalse(plan.steps[1].requiresConfirmation)

        // Sensitive SEND tap MUST require confirmation even if LLM returned requiresConfirmation=false
        assertEquals(ControlRules.Risk.Outgoing, plan.steps[2].risk)
        assertTrue(plan.steps[2].requiresConfirmation)

        // Payment action MUST escalate to Risk.Money + HAND_TO_USER
        assertEquals(ControlRules.Risk.Money, plan.steps[3].risk)
        assertEquals(AgentActionType.HAND_TO_USER, plan.steps[3].actionType)
        assertTrue(plan.steps[3].requiresConfirmation)
    }

    @Test
    fun tracksWorkflowStageProgressAndEmergencyStop() {
        val idle = AgentExecutionState()
        assertEquals(AgentStage.Idle, idle.stage)
        assertEquals(0f, idle.progressFraction)

        val steps = listOf(
            PlannedStep("1", "Open YouTube", AgentActionType.OPEN_APP, "YouTube", status = StepStatus.Completed),
            PlannedStep("2", "Scroll down", AgentActionType.SCROLL_DOWN, status = StepStatus.Running),
        )
        val acting = AgentExecutionState(stage = AgentStage.Act, steps = steps, activeStepIndex = 1)
        assertTrue(acting.isBusy)
        assertEquals(0.5f, acting.progressFraction, 0.01f)

        val stopped = acting.copy(stage = AgentStage.Stopped, emergencyStopped = true)
        assertFalse(stopped.isBusy)
        assertTrue(stopped.emergencyStopped)
    }

    @Test
    fun routesHindiHinglishAndEnglishScreenAndPhoneVoiceCommands() {
        assertEquals(ScreenVoiceIntent.DescribeScreen, ScreenCommandRouter.match("Hey RIKA, screen par kya hai?"))
        assertEquals(ScreenVoiceIntent.SummarizeScreen, ScreenCommandRouter.match("Is page ka summary batao."))
        assertEquals(ScreenVoiceIntent.ExplainScreen, ScreenCommandRouter.match("Is text ko samjhao."))
        assertEquals(ScreenVoiceIntent.StopScreenAssist, ScreenCommandRouter.match("Stop screen understanding"))

        assertEquals(LocalCommand.OpenApp("youtube"), LocalRouter.match("RIKA, YouTube kholo."))
        assertEquals(LocalCommand.Scroll(down = true), LocalRouter.match("Neeche scroll karo."))
        assertEquals(LocalCommand.OpenApp("settings"), LocalRouter.match("Settings kholo."))
    }
}
