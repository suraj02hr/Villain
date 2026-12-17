package com.example.messaging

/**
 * Ultra-fast (<1ms) deterministic message style converter and offline fallback.
 * Preserves numbers, names, and locations while converting common Hindi/Hinglish/English
 * expressions into natural everyday conversational phrasing.
 */
object LocalMessageStyleConverter {

    private val toEnglishPhrases = linkedMapOf(
        // Hinglish -> English
        "kal raat ko m bahar jayunga" to "I will go out tomorrow night",
        "kal raat ko main bahar jaunga" to "I will go out tomorrow night",
        "kal raat ko main bahar jayunga" to "I will go out tomorrow night",
        "kal main nahi aa paunga" to "I won't be able to come tomorrow",
        "kal main nhi aa paunga" to "I won't be able to come tomorrow",
        "aaj main nahi aa paunga" to "I won't be able to come today",
        "main ghar aa raha hoon" to "I am coming home",
        "main ghar aa rha hu" to "I am coming home",
        "ghar aa raha hoon" to "I am coming home",
        "main aa raha hoon" to "I am coming",
        "bas aa raha hoon" to "I am on my way",
        "main raste mein hoon" to "I am on the way",
        "raste mein hoon" to "I am on the way",
        "main late ho jaunga" to "I will be late",
        "main late aaunga" to "I will come late",
        "mujhe der ho jayegi" to "I will be late",
        "kahan ho" to "Where are you?",
        "aap kahan hain" to "Where are you?",
        "tu kahan hai" to "Where are you?",
        "kaise ho" to "How are you?",
        "aap kaise hain" to "How are you?",
        "baad mein baat karta hoon" to "I will talk later",
        "baad mein call karta hoon" to "I will call you later",
        "mujhe call karo" to "Call me",
        "mujhe phone karo" to "Call me",
        "abhi busy hoon" to "I am busy right now",
        "main meeting mein hoon" to "I am in a meeting",
        "khana kha liya" to "Have you eaten?",
        "safe pahunch gaya hoon" to "Reached safely",
        "theek hai" to "Okay",
        "paanch minute mein" to "in 5 minutes",
        "das minute mein" to "in 10 minutes",
        // Hindi Devanagari -> English
        "मैं घर आ रहा हूँ" to "I am coming home",
        "मैं घर आ रहा हूं" to "I am coming home",
        "आप कहाँ हैं" to "Where are you?",
        "तू कहाँ है" to "Where are you?",
        "कहाँ हो" to "Where are you?",
        "कैसे हो" to "How are you?",
        "आप कैसे हैं" to "How are you?",
        "मुझे कॉल करो" to "Call me",
        "मुझे फोन करो" to "Call me",
        "कल मैं नहीं आ पाऊँगा" to "I won't be able to come tomorrow",
        "कल मैं नहीं आ पाऊंगा" to "I won't be able to come tomorrow",
        "मैं देर से आऊँगा" to "I will come late",
        "मुझे थोड़ी देर हो जाएगी" to "I will be a little late",
        "मैं रास्ते में हूँ" to "I am on the way",
        "मैं मीटिंग में हूँ" to "I am in a meeting",
        "अभी व्यस्त हूँ" to "I am busy right now",
        "बाद में बात करता हूँ" to "I will talk later",
        "ठीक है" to "Okay"
    )

    private val toHinglishPhrases = linkedMapOf(
        // English -> Hinglish
        "i am coming home" to "Main ghar aa raha hoon",
        "coming home" to "Ghar aa raha hoon",
        "i am coming" to "Main aa raha hoon",
        "where are you" to "Tu kahan hai?",
        "how are you" to "Kaise ho?",
        "i will be late" to "Main late ho jaunga",
        "i will be a little late" to "Mujhe thodi der ho jayegi",
        "i will come late" to "Main late aaunga",
        "i will go out tomorrow night" to "Kal raat ko main bahar jaunga",
        "i will talk later" to "Baad mein baat karta hoon",
        "i will call you later" to "Baad mein call karta hoon",
        "call me" to "Mujhe call karo",
        "call me back" to "Mujhe wapas call karo",
        "i won't be able to come tomorrow" to "Kal main nahi aa paunga",
        "i will not be able to come tomorrow" to "Kal main nahi aa paunga",
        "on my way" to "Bas aa raha hoon",
        "i am on my way" to "Main raste mein hoon",
        "i am on the way" to "Main raste mein hoon",
        "i am busy right now" to "Abhi busy hoon",
        "i am in a meeting" to "Main meeting mein hoon",
        "reached safely" to "Safe pahunch gaya hoon",
        "good morning" to "Good morning",
        "good night" to "Good night",
        "thank you" to "Shukriya",
        "okay" to "Theek hai",
        "ok" to "Theek hai",
        // Hindi Devanagari -> Hinglish
        "मैं घर आ रहा हूँ" to "Main ghar aa raha hoon",
        "मैं घर आ रहा हूं" to "Main ghar aa raha hoon",
        "आप कहाँ हैं" to "Aap kahan hain?",
        "तू कहाँ है" to "Tu kahan hai?",
        "कहाँ हो" to "Kahan ho?",
        "कैसे हो" to "Kaise ho?",
        "मुझे कॉल करो" to "Mujhe call karo",
        "कल मैं नहीं आ पाऊँगा" to "Kal main nahi aa paunga",
        "कल मैं नहीं आ पाऊंगा" to "Kal main nahi aa paunga",
        "मैं रास्ते में हूँ" to "Main raste mein hoon",
        "बाद में बात करता हूँ" to "Baad mein baat karta hoon",
        "ठीक है" to "Theek hai"
    )

    private val toHindiDevanagariPhrases = linkedMapOf(
        // English & Hinglish -> Hindi Devanagari
        "i am coming home" to "मैं घर आ रहा हूँ।",
        "coming home" to "घर आ रहा हूँ।",
        "main ghar aa raha hoon" to "मैं घर आ रहा हूँ।",
        "main ghar aa rha hu" to "मैं घर आ रहा हूँ।",
        "i am coming" to "मैं आ रहा हूँ।",
        "main aa raha hoon" to "मैं आ रहा हूँ।",
        "where are you" to "आप कहाँ हैं?",
        "aap kahan hain" to "आप कहाँ हैं?",
        "tu kahan hai" to "तू कहाँ है?",
        "kahan ho" to "कहाँ हो?",
        "how are you" to "कैसे हो?",
        "kaise ho" to "कैसे हो?",
        "i will be late" to "मुझे थोड़ी देर हो जाएगी।",
        "main late ho jaunga" to "मुझे देर हो जाएगी।",
        "main late aaunga" to "मैं देर से आऊँगा।",
        "kal raat ko m bahar jayunga" to "कल रात को मैं बाहर जाऊँगा।",
        "kal raat ko main bahar jaunga" to "कल रात को मैं बाहर जाऊँगा।",
        "kal main nahi aa paunga" to "कल मैं नहीं आ पाऊँगा।",
        "i won't be able to come tomorrow" to "कल मैं नहीं आ पाऊँगा।",
        "i will talk later" to "बाद में बात करता हूँ।",
        "baad mein baat karta hoon" to "बाद में बात करता हूँ।",
        "call me" to "मुझे कॉल करो।",
        "mujhe call karo" to "मुझे कॉल करो।",
        "on my way" to "मैं रास्ते में हूँ।",
        "i am on the way" to "मैं रास्ते में हूँ।",
        "main raste mein hoon" to "मैं रास्ते में हूँ।",
        "i am in a meeting" to "मैं मीटिंग में हूँ।",
        "main meeting mein hoon" to "मैं मीटिंग में हूँ।",
        "reached safely" to "सुरक्षित पहुँच गया हूँ।",
        "safe pahunch gaya hoon" to "सुरक्षित पहुँच गया हूँ।",
        "good morning" to "सुप्रभात।",
        "good night" to "शुभ रात्रि।",
        "thank you" to "धन्यवाद।",
        "theek hai" to "ठीक है।",
        "ok" to "ठीक है।"
    )

    private val devanagariRegex = Regex("[\\u0900-\\u097F]")
    private val hinglishTokenSet = setOf(
        "main", "mein", "hoon", "hu", "raha", "rha", "kal", "aaj", "ghar",
        "nahi", "nhi", "kahan", "kaise", "paunga", "jayunga", "jaunga",
        "pahunchunga", "aaunga", "ko", "ki", "ka", "hai", "bhai", "tu", "aap",
        "theek", "raste", "baad"
    )

    fun needsConversion(rawText: String, targetStyle: MessageOutputStyle): Boolean {
        val clean = rawText.trim()
        if (clean.isEmpty()) return false
        val hasDevanagari = devanagariRegex.containsMatchIn(clean)
        val lower = clean.lowercase()
        val tokens = lower.replace(Regex("[^a-z0-9\\s]"), " ").split(Regex("\\s+")).toSet()
        val looksHinglish = tokens.any { it in hinglishTokenSet }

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
        val lower = clean.lowercase().trimEnd('.', '!', '?', '।')

        var converted = when (targetStyle) {
            MessageOutputStyle.ENGLISH -> convertToEnglishOffline(lower, clean)
            MessageOutputStyle.HINGLISH -> convertToHinglishOffline(lower, clean)
            MessageOutputStyle.HINDI -> convertToHindiOffline(lower, clean)
        }

        if (makeShorter) {
            converted = shortenLocally(converted)
        }
        return polishSentence(converted)
    }

    private fun convertToEnglishOffline(lower: String, original: String): String {
        toEnglishPhrases[lower]?.let { return it }

        Regex("^(?:main\\s+)?(\\d+)\\s+(?:min|mins|minute|minutes)\\s+(?:mein|me)\\s+(?:pahunchunga|pahunch\\s+jaunga|aa\\s+raha\\s+hoon|aaunga)$")
            .find(lower)?.let {
                return "I will reach in ${it.groupValues[1]} minutes"
            }
        Regex("^(?:मैं\\s+)?(\\d+)\\s+मिनट\\s+में\\s+(?:पहुँचूँगा|पहुंचूंगा|आ\\s+रहा\\s+हूँ|आऊँगा)$")
            .find(lower)?.let {
                return "I will reach in ${it.groupValues[1]} minutes"
            }
        Regex("^(?:main\\s+)?(\\d+)\\s+baje\\s+(?:aaunga|pahunchunga|milunga)$")
            .find(lower)?.let {
                return "I will arrive at ${it.groupValues[1]}"
            }
        return original
    }

    private fun convertToHinglishOffline(lower: String, original: String): String {
        toHinglishPhrases[lower]?.let { return it }

        Regex("^(?:i\\s+will\\s+(?:reach|arrive|come)|reaching|coming)\\s+in\\s+(\\d+)\\s+(?:min|mins|minute|minutes)$")
            .find(lower)?.let {
                return "Main ${it.groupValues[1]} minute mein pahunchunga"
            }
        Regex("^(?:मैं\\s+)?(\\d+)\\s+मिनट\\s+में\\s+(?:पहुँचूँगा|पहुंचूंगा|आ\\s+रहा\\s+हूँ|आऊँगा)$")
            .find(lower)?.let {
                return "Main ${it.groupValues[1]} minute mein pahunchunga"
            }
        Regex("^(?:please\\s+)?wait\\s+(?:for\\s+)?(\\d+)\\s+(?:min|mins|minute|minutes)$")
            .find(lower)?.let {
                return "${it.groupValues[1]} minute ruko"
            }
        return original
    }

    private fun convertToHindiOffline(lower: String, original: String): String {
        toHindiDevanagariPhrases[lower]?.let { return it }

        Regex("^(?:i\\s+will\\s+(?:reach|arrive|come)|reaching|coming)\\s+in\\s+(\\d+)\\s+(?:min|mins|minute|minutes)$")
            .find(lower)?.let {
                return "मैं ${it.groupValues[1]} मिनट में पहुँचूँगा।"
            }
        Regex("^(?:main\\s+)?(\\d+)\\s+(?:min|mins|minute|minutes)\\s+(?:mein|me)\\s+(?:pahunchunga|pahunch\\s+jaunga|aa\\s+raha\\s+hoon|aaunga)$")
            .find(lower)?.let {
                return "मैं ${it.groupValues[1]} मिनट में पहुँचूँगा।"
            }
        Regex("^(?:please\\s+)?wait\\s+(?:for\\s+)?(\\d+)\\s+(?:min|mins|minute|minutes)$")
            .find(lower)?.let {
                return "कृपया ${it.groupValues[1]} मिनट रुकिए।"
            }
        return original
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
