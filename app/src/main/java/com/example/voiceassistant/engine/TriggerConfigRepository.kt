package com.example.voiceassistant.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Persisted user wake phrases, sensitivity, and action assignments. */
class TriggerConfigRepository(context: Context) {
    private val appContext = context.applicationContext
    private val configFile = File(appContext.filesDir, "kws_triggers.json")

    enum class ActionType { OPEN_ASSISTANT, OFFLINE_DEVICE_ACTION, LAUNCH_APP, CAPTURE_OFFLINE_COMMAND, CONFIRM_OR_STOP }
    enum class DeviceAction { FLASHLIGHT_TOGGLE, FLASHLIGHT_ON, FLASHLIGHT_OFF, OPEN_CAMERA, OPEN_SETTINGS, MEDIA_PLAY_PAUSE }
    enum class Sensitivity(val boost: Float, val thresholdOffset: Float) {
        NORMAL(1.5f, 0f), HIGH(2f, -0.05f), STRICT(1.25f, 0.05f)
    }

    data class AssignedAction(val type: ActionType, val deviceAction: DeviceAction? = null, val packageName: String? = null)
    data class Trigger(
        val id: String,
        val phrase: String,
        val label: String,
        val boost: Float,
        val thresholdOffset: Float,
        val action: AssignedAction,
        val sensitivity: Sensitivity = Sensitivity.NORMAL,
    )

    fun all(): List<Trigger> = readConfig()

    @Synchronized fun save(trigger: Trigger, modelDirectory: File): Trigger {
        val encoded = BpeKeywordEncoder(File(modelDirectory, "tokens.txt")).encode(trigger.phrase)
        require(encoded.isValid) { encoded.error ?: "Phrase cannot be encoded" }
        val list = readConfig().toMutableList()
        require(list.none { it.id != trigger.id && it.label == trigger.label }) { "Duplicate trigger label" }
        val updated = trigger.copy(phrase = trigger.phrase.trim().replace(Regex("\\s+"), " "))
        val index = list.indexOfFirst { it.id == trigger.id }
        if (index >= 0) list[index] = updated else list += updated
        persistAndWrite(list, modelDirectory)
        return updated
    }

    @Synchronized fun delete(id: String, modelDirectory: File) {
        val current = readConfig()
        val updated = current.filterNot { it.id == id }
        require(updated.size != current.size) { "Trigger not found" }
        require(updated.isNotEmpty()) { "At least one wake trigger must remain" }
        persistAndWrite(updated, modelDirectory)
    }

    @Synchronized fun writeKeywords(modelDirectory: File, globalThreshold: Float): File {
        val target = File(modelDirectory, "keywords.txt")
        val lines = readConfig().map { trigger ->
            val encoded = BpeKeywordEncoder(File(modelDirectory, "tokens.txt")).encode(trigger.phrase)
            require(encoded.isValid) { "${trigger.phrase}: ${encoded.error}" }
            val threshold = (globalThreshold + trigger.thresholdOffset).coerceIn(0.10f, 0.60f)
            "${encoded.tokens.joinToString(" ")} :${trigger.boost} #$threshold @${trigger.label}"
        }
        atomicWrite(target, lines.joinToString("\n", postfix = "\n"))
        return target
    }

    @Synchronized private fun persistAndWrite(list: List<Trigger>, modelDirectory: File) {
        val array = JSONArray()
        list.forEach { trigger ->
            array.put(JSONObject().put("id", trigger.id).put("phrase", trigger.phrase).put("label", trigger.label)
                .put("boost", trigger.boost).put("thresholdOffset", trigger.thresholdOffset)
                .put("sensitivity", trigger.sensitivity.name)
                .put("action", JSONObject().put("type", trigger.action.type.name)
                    .put("deviceAction", trigger.action.deviceAction?.name)
                    .put("packageName", trigger.action.packageName)))
        }
        atomicWrite(configFile, JSONObject().put("version", 1).put("triggers", array).toString(2))
        writeKeywords(modelDirectory, EngineSettings(appContext).read().threshold)
    }

    private fun readConfig(): List<Trigger> {
        if (!configFile.isFile) return seedDefaults().also { defaults ->
            val array = JSONArray()
            defaults.forEach { array.put(toJson(it)) }
            atomicWrite(configFile, JSONObject().put("version", 1).put("triggers", array).toString(2))
        }
        return try {
            val array = JSONObject(configFile.readText()).getJSONArray("triggers")
            (0 until array.length()).map { i ->
                val obj = array.getJSONObject(i)
                val action = obj.getJSONObject("action")
                Trigger(
                    obj.getString("id"), obj.getString("phrase"), obj.getString("label"),
                    obj.optDouble("boost", 1.5).toFloat(), obj.optDouble("thresholdOffset", 0.0).toFloat(),
                    AssignedAction(ActionType.valueOf(action.getString("type")),
                        action.optString("deviceAction").takeIf(String::isNotBlank)?.let(DeviceAction::valueOf),
                        action.optString("packageName").takeIf(String::isNotBlank)),
                    runCatching { Sensitivity.valueOf(obj.optString("sensitivity", "NORMAL")) }.getOrDefault(Sensitivity.NORMAL),
                )
            }
        } catch (_: Exception) { seedDefaults() }
    }

    private fun seedDefaults() = listOf(
        seed("BRUV", "Bruv", 2.4f, -0.11f, ActionType.OPEN_ASSISTANT),
        seed("ARE_YOU_THERE", "Are you there", 1.6f, -0.05f, ActionType.OPEN_ASSISTANT),
        seed("JARVIS", "Jarvis", 2.3f, -0.10f, ActionType.CAPTURE_OFFLINE_COMMAND),
        seed("UNDERSTAND", "Understand", 1.8f, -0.07f, ActionType.CONFIRM_OR_STOP),
    )

    private fun seed(label: String, phrase: String, boost: Float, offset: Float, type: ActionType) =
        Trigger(label.lowercase(), phrase, label, boost, offset, AssignedAction(type))

    private fun toJson(t: Trigger) = JSONObject().put("id", t.id).put("phrase", t.phrase).put("label", t.label)
        .put("boost", t.boost).put("thresholdOffset", t.thresholdOffset)
        .put("sensitivity", t.sensitivity.name).put("action", JSONObject().put("type", t.action.type.name))

    private fun atomicWrite(destination: File, text: String) {
        val parent = requireNotNull(destination.parentFile)
        parent.mkdirs()
        val temp = File(parent, ".${destination.name}.tmp")
        temp.writeText(text)
        if (!temp.renameTo(destination)) {
            if (destination.exists()) check(destination.delete()) { "Could not replace ${destination.absolutePath}" }
            temp.copyTo(destination, overwrite = true)
            temp.delete()
        }
    }

    companion object { fun newId() = UUID.randomUUID().toString() }
}
