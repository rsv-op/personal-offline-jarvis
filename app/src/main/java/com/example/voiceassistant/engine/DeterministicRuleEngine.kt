package com.example.voiceassistant.engine

import android.content.Context
import com.example.voiceassistant.execution.ExecutionCoordinator
import com.example.voiceassistant.nlp.AppIntent
import com.example.voiceassistant.nlp.IntentRouter

/** Default offline response path: deterministic routing only, never generative actions. */
class DeterministicRuleEngine(
    private val intentRouter: IntentRouter,
    private val executionCoordinator: ExecutionCoordinator,
) : ResponseEngine {
    override val id = "rules"
    override val displayName = "Deterministic offline rules"

    override suspend fun respond(commandText: String, context: Context): EngineResult {
        val normalized = FlashlightPhraseNormalizer.normalize(commandText)
        val evaluation = intentRouter.route(normalized)
        return when (val intent = evaluation.intent) {
            is AppIntent.ToggleFlashlight -> {
                val action = "turn the flashlight ${if (intent.isOn) "on" else "off"}"
                executionCoordinator.onIntentParsed(intent, needsConfirmation = true)
                EngineResult(
                    text = "Pending: $action. Say UNDERSTAND to confirm.",
                    requiresConfirmation = true,
                    engineId = id,
                )
            }
            AppIntent.UnknownIntent -> EngineResult(
                text = "No deterministic action matched. Try ‘flashlight on’ or ‘torch off’.",
                handled = false,
                engineId = id,
            )
            else -> {
                val needsConfirmation = when (intent) {
                    is AppIntent.SetAlarm, is AppIntent.SetTimer, is AppIntent.DeleteFile -> true
                    else -> false
                }
                executionCoordinator.onIntentParsed(intent, needsConfirmation)
                EngineResult(
                    text = if (needsConfirmation) "Action parsed. Say UNDERSTAND to confirm." else "Request routed locally.",
                    requiresConfirmation = needsConfirmation,
                    engineId = id,
                )
            }
        }
    }
}
