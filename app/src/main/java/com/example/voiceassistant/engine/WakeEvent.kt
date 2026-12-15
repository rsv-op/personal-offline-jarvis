package com.example.voiceassistant.engine

/** The complete allow-list. There is intentionally no legacy/Heretic trigger. */
enum class WakeTrigger(val label: String, val keywordName: String) {
    BRUV("Bruv", "BRUV"),
    ARE_YOU_THERE("Are you there", "ARE_YOU_THERE"),
    JARVIS("Jarvis", "JARVIS"),
    UNDERSTAND("Understand", "UNDERSTAND");

    companion object {
        fun fromKeyword(raw: String): WakeTrigger? {
            val normalized = raw.substringAfterLast('@').trim()
                .uppercase()
                .replace(' ', '_')
                .replace('-', '_')
            return entries.firstOrNull { it.keywordName == normalized }
        }
    }
}

data class WakeEvent(
    val trigger: WakeTrigger,
    val rawKeyword: String,
    val detectedAtMs: Long = System.currentTimeMillis(),
    val triggerId: String = trigger.keywordName,
)
