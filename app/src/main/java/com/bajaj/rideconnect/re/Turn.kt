package com.bajaj.rideconnect.re

import kotlin.math.roundToInt

internal data class Turn(
    val glyph: Char,
    val stepMeters: Int,
    val remainingMeters: Int,
    val arrivalMinutes: Int,
    val street: String,
    val exit: Int = 0
)

/** English, metric Maps notifications. Incomplete directions clear the previous arrow. */
internal object MapsDirections {
    private val distance = Regex("""\b(\d+(?:\.\d+)?)\s*(km|m)\b""", RegexOption.IGNORE_CASE)
    private val time = Regex("""\b(\d{1,2}):([0-5]\d)\s*([ap]m)?\b""", RegexOption.IGNORE_CASE)
    private val exitNumber = Regex("""\b([1-7])(?:st|nd|rd|th) exit\b""")
    private val road = Regex("""\b(?:onto|toward[s]?|on)\s+(.+)""", RegexOption.IGNORE_CASE)
    private val instructions = listOf(
        "sharp left" to 'E', "sharp right" to 'F', "slight left" to 'C', "slight right" to 'D',
        "keep left" to 'Z', "keep right" to 'X', "turn left" to 'I', "turn right" to 'J',
        "continue straight" to 'G', "head straight" to 'G', "merge" to 'V',
        "u-turn on the left" to 'O', "u-turn on the right" to 'P',
        "ramp on the left" to 'K', "ramp on the right" to 'L'
    ).map { (phrase, glyph) -> Regex("""\b$phrase\b""") to glyph }

    fun parse(instruction: String, summary: String): Turn? {
        val step = meters(instruction) ?: return null
        val total = meters(summary) ?: return null
        val match = time.find(summary) ?: return null
        val (_, h, m, period) = match.groupValues
        val hour = h.toInt()
        val hour24 = when {
            period.isBlank() && hour <= 23 -> hour
            hour !in 1..12 -> return null
            period.equals("pm", true) -> hour % 12 + 12
            period.equals("am", true) -> hour % 12
            else -> return null
        }

        val cue = instruction.lowercase().substringBefore(" then ").substringBefore(" onto ")
        val exit = exitNumber.find(cue)?.groupValues?.get(1)?.toInt() ?: 0
        val glyph = if ("roundabout" in cue && exit > 0) {
            'N'
        } else {
            instructions.firstOrNull { it.first.containsMatchIn(cue) }?.second ?: return null
        }
        val street = road.find(instruction)?.groupValues?.get(1).orEmpty().substringBefore(" then ")
            .filter { it in ' '..'~' }.trim()
        return Turn(glyph, step, total, hour24 * 60 + m.toInt(), street, exit)
    }

    private fun meters(text: String): Int? {
        val match = distance.find(text) ?: return null
        val value = match.groupValues[1].toDoubleOrNull() ?: return null
        val scale = if (match.groupValues[2].equals("km", true)) 1000 else 1
        return (value * scale).roundToInt().takeIf { it in 0..65_535_999 }
    }
}
