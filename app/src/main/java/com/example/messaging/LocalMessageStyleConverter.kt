package com.example.messaging

/**
 * Ultra-fast (<1ms) deterministic message style converter and offline fallback.
 * Preserves numbers, names, and locations while converting common Hindi/Hinglish/English
 * expressions into natural everyday conversational phrasing.
 */
object LocalMessageStyleConverter {

    private val hinglishToEnglishPhrases = linkedMapOf(
        "kal raat ko m bahar jayunga" to "I will go out tomorrow night",
        "kal raat ko main bahar jaunga" to "I will go out tomorrow night",
        "kal main nahi aa paunga" to "I won't be able to come tomorrow",
        "main ghar aa raha hoon" to "I am coming home",
        "main ghar aa rha hu" to "I am coming home",
        "main late ho jaunga" to "I will be late",
        "main late aaunga" to "I will come late",
        "kahan ho" to "Where are you?",
        "tu kahan hai" to "Where are you?",
        "kaise ho" to "How are you?",
        "baad mein baat karta hoon" to "I will talk later",
        "mujhe call karo" to "Call me",
        "paanch minute mein" to "in 5 minutes",
        "das minute mein" to "in 10 minutes"
    )

    private val englishToHinglishPhrases = linkedMapOf(
        "i am coming home" to "Main ghar aa raha hoon",
        "where are you" to "Tu kahan hai?",
        "how are you" to "Kaise ho?",
        "i will be late" to "Main late ho jaunga",
        "i will talk later" to "Baad mein baat karta hoon",
        "call me" to "Mujhe call karo",
        "i won't be able to come tomorrow" to "Kal main nahi aa paunga",
        "on my way" to "Bas aa raha hoon",
        "reached safely" to "Safe pahunch gaya hoon"
    )

    private val toHindiDevanagariPhrases = linkedMapOf(
        "i am coming home" to "मैं घर आ रहा हूँ।",
        "main ghar aa raha hoon" to "मैं घर आ रहा हूँ।",
        "where are you" to "आप कहाँ हैं?",
        "tu kahan hai" to "तू कहाँ है?",
        "i will be late" to "मुझे थोड़ी देर हो जाएगी।",
        "main late aaunga" to "मैं देर से आऊँगा।",
        "kal main nahi aa paunga" to "कल मैं नहीं आ पाऊँगा।",
        "call me" to "मुझे कॉल करो।",
        "ok" to "ठीक है।"
    )

    fun needsConversion(rawText: String, targetStyle: MessageOutputStyle): Boolean {
        val clean = rawText.trim()
        if (clean.isEmpty()) return false
        val hasDevanagari = Regex("[\\u0900-\\u097F]").containsMatchIn(clean)
        val lower = clean.lowercase()
        val hinglishTokens = setOf(
            "main", "mein", "hoon", "hu", "raha", "rha", "kal", "aaj", "ghar",
            "nahi", "nhi", "kahan", "kaise", "paunga", "jayunga", "jaunga",
            "pahunchunga", "aaunga", "ko", "ki", "ka", "hai", "bhai", "tu"
        )
        val tokens = lower.replace(Regex("[^a-z0-9\\s]"), " ").split(Regex("\\s+")).toSet()
        val looksHinglish = tokens.any { it in hinglishTokens }

        return when (targetStyle) {
            MessageOutputStyle.ENGLISH -> hasDevanagari || looksHinglish
            MessageOutputStyle.HINGLISH -> hasDevanagari || !looksHinglish
            MessageOutputStyle.HINDI -> !hasDevanagari
        }
    }

    fun convertOffline(
        rawMessage: String,
        targetStyle: MessageOutputStyle,
        makeShorter: Boolean = false
    ): String {
        val clean = rawMessage.trim()
        if (clean.isEmpty()) return ""
        val lower = clean.lowercase().trimEnd('.', '!', '?')

        var converted = when (targetStyle) {
            MessageOutputStyle.ENGLISH -> {
                hinglishToEnglishPhrases[lower]
                    ?: Regex("^main (\\d+) minute mein pahunchunga$").find(lower)?.let {
                        "I will reach in ${it.groupValues[1]} minutes"
                    }
                    ?: Regex("^(\\d+) minute mein pahunchunga$").find(lower)?.let {
                        "I will reach in ${it.groupValues[1]} minutes"
                    }
                    ?: clean
            }
            MessageOutputStyle.HINGLISH -> {
                englishToHinglishPhrases[lower] ?: clean
            }
            MessageOutputStyle.HINDI -> {
                toHindiDevanagariPhrases[lower] ?: clean
            }
        }

        if (makeShorter) {
            converted = shortenLocally(converted)
        }
        return polishSentence(converted)
    }

    fun shortenLocally(text: String): String {
        val cleaned = text.trim()
            .replace(Regex("\\b(please|kindly|actually|basically|really|very)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (cleaned.length <= 72) cleaned else cleaned.take(69).trimEnd() + "..."
    }

    private fun polishSentence(text: String): String {
        val t = text.trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return t
        val capped = t.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        return if (capped.last() in setOf('.', '!', '?', '।')) capped else "$capped."
    }
}
