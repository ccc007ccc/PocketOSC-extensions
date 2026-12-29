package io.pocketosc.extension.vosk

import org.json.JSONObject

/** Vosk may end a sentence before the host ends the audio stream. Keep every completed sentence. */
internal class Transcript(private val chinese: Boolean) {
    private var stable = ""
    private var previous = ""

    fun accept(json: String, endpoint: Boolean): String? {
        val result = parse(json, if (endpoint) "text" else "partial")
        if (endpoint) stable = result
        if (result == previous) return null
        previous = result
        return result
    }

    fun finish(json: String) = parse(json, "text")

    private fun parse(json: String, field: String): String {
        val text = JSONObject(json).getString(field).trim()
        val result = if (stable.isEmpty()) text else if (text.isEmpty()) stable else "$stable $text"
        return if (chinese) result.replace(HAN_SPACE, "") else result
    }

    private companion object {
        val HAN_SPACE = Regex("(?<=[一-鿿]) +(?=[一-鿿])")
    }
}
