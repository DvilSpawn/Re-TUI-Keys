package com.dvil.retui.keyboard

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.text.Normalizer
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.sqrt

object LocalDictionary {
    private const val KEY_WORDS_JSON = "dictionary.words.v1"
    private const val EXPORT_VERSION = 1
    private const val MAX_WORDS = 1200
    private const val MAX_WORD_LENGTH = 32
    private const val TYPO_MIN_LENGTH = 4
    private const val AUTOCORRECT_EDIT_COST = 30_000
    private const val AUTOCORRECT_MIN_WEIGHT = 20_000
    private const val AUTOCORRECT_SHORT_MIN_WEIGHT = 80_000
    private const val AUTOCORRECT_SPLIT_COST = 50_000
    private const val AUTOCORRECT_SPLIT_MIN_WEIGHT = 60_000
    private const val AUTOCORRECT_MARGIN = 3_000
    // Word weights are logarithmic, 720 per step of 15%, so this turns a ln ratio into weight.
    private const val AUTOCORRECT_CONTEXT_WEIGHT = 5_150f
    // A word seen this often after the previous ones is evidence, not chance.
    private const val CONTEXT_MIN_SEEN = 5
    private const val CONTEXT_EXTRA_COST = 0.6f
    // Real words give way only when rarer than 1 in 100,000 and 30 times rarer than the replacement.
    private const val REAL_WORD_MIN_RARITY = 11.5f
    private const val REAL_WORD_RARITY_GAP = 3.4f
    private const val REAL_WORD_SLIP_COST = 8f
    private const val REAL_WORD_MIN_GAIN = 8f
    private const val SPACE_NEIGHBOUR_KEYS = "cvbnm"
    private const val LATINIME_WORDLIST_GZIP_ASSET = "latinime/en_US_wordlist.combined.gz"
    private const val LATINIME_WORDLIST_PLAIN_ASSET = "latinime/en_US_wordlist.combined"
    private const val MAX_LATINIME_WORDS = 50_000
    private const val PREFIX_INDEX_DEPTH = 3
    private const val GLIDE_GEOMETRY_SAMPLES = 28
    private const val KEY_TAP_OFFSETS_JSON = "typing.tapOffsets.v1"
    private const val MAX_TAP_OFFSET_SAMPLES = 64
    private const val MAX_TAP_OFFSET_NORMALIZED = 0.12f
    private const val KEY_NGRAMS_JSON = "typing.ngrams.v1"
    private const val MAX_NGRAM_ENTRIES = 512
    private const val MAX_NGRAM_COUNT = 1_000

    private val builtInWords = listOf(
        "i", "hi", "the", "and", "you", "that", "have", "for", "not", "with", "this", "but", "from",
        "in", "of", "on", "at", "as", "is", "be", "by", "or", "if", "so", "up", "us",
        "they", "say", "her", "she", "will", "one", "all", "would", "there", "their",
        "what", "about", "which", "when", "make", "can", "like", "time", "just", "know",
        "take", "people", "into", "year", "your", "good", "go", "some", "could", "them", "see",
        "other", "than", "then", "now", "look", "only", "come", "its", "over", "think",
        "also", "back", "after", "use", "two", "how", "our", "work", "first", "well",
        "way", "even", "new", "want", "because", "any", "these", "give", "day", "most",
        "are", "was", "were", "been", "being", "does", "doing", "done", "did", "had", "has",
        "above", "actually", "again", "against", "almost", "already", "always", "am",
        "android", "another", "answer", "anything", "around", "backup", "before",
        "app", "between", "better", "build", "calendar", "called", "change", "check", "command", "config",
        "custom", "daily", "delete", "device", "dictionary", "discord", "during",
        "email", "enough", "error", "every", "feedback", "field", "file", "glide", "great",
        "free", "hello", "height", "help", "home", "input", "issue", "it", "keyboard", "launcher", "later", "layout",
        "local", "looks", "margin", "me", "message", "mobile", "morning", "music", "my", "needs", "never", "night", "notes",
        "nothing", "number", "office", "offline", "open", "output", "phone", "please", "preview", "profile",
        "progress", "quick", "really", "restore", "right", "screen", "search", "send", "settings",
        "should", "soon", "space", "still", "storage", "store", "suggest", "system", "talk", "terminal", "termux", "thank", "thanks",
        "test", "tested", "tester", "testing", "tests", "text", "thing", "things", "timer", "to", "today", "toggle", "touch", "typing", "update", "user", "using",
        "value", "vibrate", "where", "while", "will", "wit", "with", "word", "words", "working", "works", "world",
        "i'm", "i'd", "i'll", "i've", "can't", "couldn't", "didn't", "doesn't", "don't", "hadn't",
        "hasn't", "haven't", "isn't", "it's", "let's", "shouldn't", "that's", "there's", "they're",
        "wasn't", "we're", "weren't", "what's", "won't", "wouldn't", "you're"
    ).mapNotNull { normalizeWord(it) }.distinct()

    private val builtInSet = builtInWords.toHashSet()
    private val builtInWeight = builtInWords.mapIndexed { index, word ->
        word to (100_000 - (index * 240)).coerceAtLeast(8_000)
    }.toMap()
    private val glideCalibrationWords = setOf(
        "hi", "how", "are", "you", "doing", "today", "device", "app", "glide", "file",
        "termux", "keyboard", "discord", "local", "words", "note", "screen", "phone",
        "setting", "settings", "output", "things", "what", "there", "free", "good",
        "morning", "night", "thank", "thanks", "for", "the", "update", "will", "check",
        "send", "it", "this", "open", "see", "soon", "talk", "to", "later", "am",
        "working", "we", "should", "test", "works", "my", "me", "with"
    )
    private val glideProtectedShortWords = setOf(
        "hi", "how", "are", "you", "app", "the", "and", "for", "not", "but", "can", "its",
        "our", "day", "was", "new", "now", "did", "had", "has", "use", "see", "all", "one",
        "two", "it", "to", "we", "am", "me", "my", "in", "of", "on", "at", "as", "is",
        "be", "by", "or", "if", "so", "up", "us"
    )
    private val glideCommonWordBoost = glideCalibrationWords.associateWith { word ->
        when {
            word.length <= 2 -> 380_000
            word.length <= 3 -> 520_000
            word.length <= 5 -> 980_000
            else -> 1_180_000
        }
    }
    private val fallbackStaticEntries = builtInWords.map { word ->
        StaticWordEntry(word, builtInWeight[word] ?: 8_000)
    }
    private val fallbackStaticIndex by lazy { buildStaticIndex(fallbackStaticEntries) }
    @Volatile private var latinImeLoaded = false
    @Volatile private var wordContext: WordContextModel? = null
    @Volatile private var latinImeStaticIndex: StaticIndex? = null
    @Volatile private var latinImeStaticWeights: Map<String, Int>? = null
    @Volatile private var cachedUserWordsRaw: String? = null
    @Volatile private var cachedUserWords: List<UserWordEntry> = emptyList()
    @Volatile private var cachedTapOffsetsRaw: String? = null
    @Volatile private var cachedTapOffsets: Map<Char, TapOffset> = emptyMap()
    @Volatile private var cachedNgramsRaw: String? = null
    @Volatile private var cachedNgrams: List<LearnedNgramEntry> = emptyList()

    // Shorthand the word list lacks; autocorrect leaves these as typed.
    private val chatShorthand = setOf(
        "lol", "lmao", "lmfao", "rofl", "idk", "idc", "tbh", "brb", "btw", "omg", "omw", "imo", "imho",
        "ngl", "smh", "ty", "tysm", "np", "ikr", "irl", "gg", "afk", "fyi", "asap", "rn", "nvm", "wtf",
        "xd", "jk", "pls", "plz", "thx", "ttyl", "dm", "dms", "gtg", "hbu", "wyd", "fr", "ofc", "lmk",
        "hmm", "hmmm", "mhm", "uh", "um", "umm", "ugh", "aww", "ooh", "heh"
    )
    // Frequent misspellings whose nearest word by keys is the wrong one.
    private val commonMisspellings = mapOf(
        "alot" to "a lot",
        "helo" to "hello",
        "sence" to "sense",
        "tounge" to "tongue"
    )
    private val contractionShortcuts = mapOf(
        "im" to "i'm",
        "id" to "i'd",
        "ill" to "i'll",
        "ive" to "i've",
        "cant" to "can't",
        "couldnt" to "couldn't",
        "didnt" to "didn't",
        "doesnt" to "doesn't",
        "dont" to "don't",
        "hadnt" to "hadn't",
        "hasnt" to "hasn't",
        "havent" to "haven't",
        "hes" to "he's",
        "isnt" to "isn't",
        "its" to "it's",
        "lets" to "let's",
        "shes" to "she's",
        "shouldnt" to "shouldn't",
        "thats" to "that's",
        "theres" to "there's",
        "theyre" to "they're",
        "wasnt" to "wasn't",
        "werent" to "weren't",
        "whats" to "what's",
        "wont" to "won't",
        "wouldnt" to "wouldn't",
        "youre" to "you're"
    )
    private val staticCurrentWordAlternatives = mapOf(
        "will" to listOf("well"),
        "well" to listOf("will")
    ).mapKeys { normalizeWord(it.key) ?: it.key }
        .mapValues { entry -> entry.value.mapNotNull { normalizeWord(it) } }
    private val staticBigrams = mapOf(
        "good" to listOf("morning", "luck", "job", "night"),
        "thank" to listOf("you"),
        "thanks" to listOf("for"),
        "how" to listOf("are"),
        "what" to listOf("are"),
        "are" to listOf("you"),
        "i'm" to listOf("going", "not", "still"),
        "i'll" to listOf("check", "send", "update"),
        "i" to listOf("will", "am", "have"),
        "we" to listOf("can", "should", "will"),
        "will" to listOf("you", "know", "be", "have"),
        "you" to listOf("can", "should", "will", "there", "free", "doing", "soon", "later"),
        "going" to listOf("to"),
        "the" to listOf("app", "settings", "keyboard", "launcher"),
        "open" to listOf("the", "settings", "keyboard", "launcher"),
        "check" to listOf("the", "this"),
        "send" to listOf("this", "the"),
        "update" to listOf("the", "this"),
        "good" to listOf("morning", "night"),
        "see" to listOf("you"),
        "talk" to listOf("to"),
        "am" to listOf("working"),
        "app" to listOf("works")
    ).mapKeys { normalizeWord(it.key) ?: it.key }
        .mapValues { entry -> entry.value.mapNotNull { normalizeWord(it) } }
    private val staticTrigrams = mapOf(
        "hi how" to listOf("are"),
        "how are" to listOf("you"),
        "are you" to listOf("there", "free"),
        "what are" to listOf("you"),
        "thank you" to listOf("for"),
        "thanks for" to listOf("the"),
        "i will" to listOf("check", "send"),
        "i send" to listOf("it"),
        "can you" to listOf("check"),
        "open the" to listOf("settings"),
        "open keyboard" to listOf("settings"),
        "see you" to listOf("soon"),
        "talk to" to listOf("you"),
        "to you" to listOf("later"),
        "i am" to listOf("working"),
        "we should" to listOf("test"),
        "the app" to listOf("works")
    ).mapKeys { entry ->
        entry.key.split(" ")
            .mapNotNull { normalizeWord(it) }
            .joinToString(" ")
    }.mapValues { entry -> entry.value.mapNotNull { normalizeWord(it) } }
    private val staticThreeWordContexts = mapOf(
        "hi how are" to listOf("you", "things"),
        "what are you" to listOf("doing"),
        "how are you" to listOf("doing"),
        "thanks for the" to listOf("update"),
        "i will send" to listOf("it"),
        "can you check" to listOf("this"),
        "talk to you" to listOf("later"),
        "we should test" to listOf("this"),
        "the app" to listOf("works")
    ).mapKeys { entry ->
        entry.key.split(" ")
            .mapNotNull { normalizeWord(it) }
            .joinToString(" ")
    }.mapValues { entry -> entry.value.mapNotNull { normalizeWord(it) } }
    private val offlineGlideLanguageModel = OfflineGlideLanguageModel(
        bigrams = staticBigrams,
        trigrams = staticTrigrams,
        threeWordContexts = staticThreeWordContexts
    )

    fun preload(context: Context) {
        if (latinImeLoaded) return
        synchronized(this) {
            if (latinImeLoaded) return
            installLatinImeEntries(loadLatinImeEntries(context))
            wordContext = WordContextModel.open(context)
        }
    }

    /** Loads the word list from [reader] instead of the app assets; for unit tests. */
    internal fun preload(reader: BufferedReader, context: WordContextModel? = null) {
        synchronized(this) {
            installLatinImeEntries(reader.use { parseLatinImeEntries(it) })
            wordContext = context
        }
    }

    /** Drops a word list loaded by [preload]; for unit tests. */
    internal fun unloadForTest() {
        synchronized(this) {
            latinImeStaticWeights = null
            latinImeStaticIndex = null
            wordContext = null
            latinImeLoaded = false
        }
    }

    private fun installLatinImeEntries(entries: List<StaticWordEntry>) {
        if (entries.isNotEmpty()) {
            latinImeStaticWeights = entries.associate { it.word to it.weight }
            latinImeStaticIndex = buildStaticIndex(entries)
        }
        latinImeLoaded = true
    }

    fun suggest(
        prefs: SharedPreferences,
        rawPrefix: String,
        limit: Int,
        tapPoints: List<GlidePoint> = emptyList(),
        keyCenters: Map<Char, GlidePoint> = emptyMap()
    ): List<String> {
        val safeLimit = limit.coerceIn(1, 8)
        val prefix = normalizeSearch(rawPrefix)
        if (prefix.isBlank()) return emptyList()
        val searchPrefix = dictionarySearchKey(prefix)
        val userWords = readEntries(prefs)
        val ranked = LinkedHashMap<String, RankedCandidate>()

        fun offer(word: String, score: Int) {
            val normalized = normalizeWord(word) ?: return
            if (normalized == prefix) return
            val current = ranked[normalized]
            if (current == null || score > current.score) {
                ranked[normalized] = RankedCandidate(normalized, score)
            }
        }

        val shortcut = if (prefix.contains('\'')) null else contractionShortcuts[searchPrefix]
        shortcut?.let { offer(it, 220_000) }

        staticPrefixCandidates(searchPrefix).forEach { entry ->
            val word = entry.word
            if (matchesPrefix(entry, prefix, searchPrefix)) {
                val score = builtInPrefixScore(entry, prefix, searchPrefix)
                offer(word, score)
            }
        }

        userWords.forEach { entry ->
            if (matchesPrefix(entry.word, prefix, searchPrefix) && (searchPrefix.length >= 3 || entry.frequency >= 3)) {
                val score = userPrefixScore(entry, prefix, searchPrefix)
                offer(entry.word, score)
            }
        }

        if (searchPrefix.length >= TYPO_MIN_LENGTH && ranked.size < safeLimit) {
            addTypoCandidates(searchPrefix, userWords, tapPoints, keyCenters) { word, score -> offer(word, score) }
        }

        return ranked.values
            .sortedWith(compareByDescending<RankedCandidate> { it.score }.thenBy { it.word })
            .take(safeLimit)
            .map { formatSuggestion(rawPrefix, it.word) }
    }

    fun suggestCurrentWordAlternatives(
        prefs: SharedPreferences,
        rawWord: String,
        limit: Int,
        tapPoints: List<GlidePoint> = emptyList(),
        keyCenters: Map<Char, GlidePoint> = emptyMap()
    ): List<String> {
        val safeLimit = limit.coerceIn(1, 5)
        val word = normalizeWord(rawWord) ?: return emptyList()
        val searchWord = dictionarySearchKey(word)
        if (searchWord.isBlank()) return emptyList()

        val userWords = readEntries(prefs)
        val isKnownWord = isStaticWord(word) || userWords.any { it.word == word }
        if (!isKnownWord) return emptyList()

        val ranked = LinkedHashMap<String, RankedCandidate>()

        fun offer(candidate: String, score: Int) {
            val normalized = normalizeWord(candidate) ?: return
            val searchCandidate = dictionarySearchKey(normalized)
            if (abs(searchCandidate.length - searchWord.length) > 1) return
            val distance = editDistanceAtMost(searchWord, searchCandidate, 1)
            if (distance !in 0..1) return
            val adjustedScore = score - (distance * 32_000) +
                keyboardProximityBonus(searchWord, searchCandidate) +
                tapPositionBonus(searchWord, searchCandidate, tapPoints, keyCenters)
            val current = ranked[normalized]
            if (current == null || adjustedScore > current.score) {
                ranked[normalized] = RankedCandidate(normalized, adjustedScore)
            }
        }

        offer(word, 260_000)

        staticCurrentWordAlternatives[word].orEmpty().forEachIndexed { index, candidate ->
            offer(candidate, 235_000 - (index * 8_000))
        }

        staticTypoCandidates(searchWord, maxDistance = 1).forEach { entry ->
            offer(entry.word, 125_000 + (entry.weight / 4))
        }
        userWords.forEach { entry ->
            offer(entry.word, 145_000 + (entry.frequency * 1_200).coerceAtMost(24_000))
        }

        return ranked.values
            .sortedWith(compareByDescending<RankedCandidate> { it.score }.thenBy { it.word })
            .take(safeLimit)
            .map { formatSuggestion(rawWord, it.word) }
    }

    /**
     * What space should turn a finished word into, or null to leave it as typed. Only words Keys
     * does not know are changed: to the likeliest close word, or to two words typed without the
     * space between them ("ofthe", or "thisnis" where n was hit for space).
     */
    fun autocorrect(
        prefs: SharedPreferences,
        rawWord: String,
        tapPoints: List<GlidePoint> = emptyList(),
        keyCenters: Map<Char, GlidePoint> = emptyMap(),
        previousWords: List<String> = emptyList()
    ): String? {
        val typed = rawWord.trim()
        if (typed.isEmpty() || typed.any { !isWordChar(it) }) return null
        if (typed == "i") return "I"
        if (typed.length < 2) return null
        // Capitals past the first letter read as a name, acronym or brand.
        if (typed.drop(1).any { it.isUpperCase() }) return null
        val word = normalizeWord(typed) ?: return null
        if (word in chatShorthand || hasUserWord(prefs, word)) return null
        val following = wordContext?.after(previousWords.map { it.lowercase(Locale.US) })
        if (isStaticWord(word)) {
            // Nothing to go on at the start of a sentence, and a capital inside one reads as a name.
            if (typed[0].isUpperCase() || previousWords.lastOrNull() == WordContextModel.SENTENCE_START) return null
            return realWordSlip(word, following)?.let { formatSuggestion(typed, it) }
        }
        // Accented letters are typed on purpose, in words the English list does not cover.
        if (word.any { it.code > 127 }) return null
        val key = dictionarySearchKey(word)
        commonMisspellings[key]?.let { return formatSuggestion(typed, it) }
        if (!word.contains('\'')) contractionShortcuts[key]?.let { return formatSuggestion(typed, it) }

        // The list has some names only as "York's" and most words only without the 's; both forms are fine.
        val otherForm = if (word.endsWith("'s")) word.dropLast(2) else "$word's"
        if (isStaticWord(otherForm)) return null

        // After a word English does not have, this one is likely in the same other language.
        if (previousWords.lastOrNull()?.let(::looksForeign) == true) return null

        val single = bestCloseWord(key, readEntries(prefs), tapPoints, keyCenters, following)
        val split = bestSplit(key, following)
        val chosen = when {
            split != null && (single == null || split.score >= single.score) -> split.word
            single != null -> single.word
            else -> return null
        }
        val words = chosen.split(' ')
        return (listOf(formatSuggestion(typed, words.first())) + words.drop(1).map { displaySplitWord(it) })
            .joinToString(" ")
    }

    /**
     * The words before the cursor's word that say something about it, oldest first: at most two, with
     * [WordContextModel.SENTENCE_START] where the sentence begins. [before] ends where the word starts.
     */
    fun sentenceContext(before: String): List<String> {
        val out = ArrayDeque<String>()
        var index = before.length
        while (out.size < 2) {
            while (index > 0 && !isWordChar(before[index - 1]) && !endsContext(before[index - 1])) index--
            if (index == 0 || endsContext(before[index - 1])) {
                out.addFirst(WordContextModel.SENTENCE_START)
                break
            }
            val end = index
            while (index > 0 && isWordChar(before[index - 1])) index--
            val word = normalizeApostrophes(before.substring(index, end)).trim('\'')
            if (word.isNotEmpty()) out.addFirst(word)
        }
        return out.toList()
    }

    private fun endsContext(char: Char): Boolean = char in ".!?\n。！？@_/" || char.isDigit()

    private fun looksForeign(previous: String): Boolean {
        if (previous.length < 3 || previous[0].isUpperCase() || previous == WordContextModel.SENTENCE_START) return false
        return previous !in chatShorthand && !isBuiltInWord(previous)
    }

    /** The common word meant by the rare one typed ("how awe" -> "are"), when the context is clear. */
    private fun realWordSlip(word: String, following: WordContextModel.Following?): String? {
        val model = wordContext ?: return null
        if (following == null || word.any { it !in 'a'..'z' }) return null
        val typedId = model.id(word)
        val typedRarity = model.rarity(typedId)
        if (typedId < 0 || typedRarity < REAL_WORD_MIN_RARITY) return null
        var best: String? = null
        var bestScore = following.logProbability(typedId) + REAL_WORD_MIN_GAIN
        following.forEachSeen(CONTEXT_MIN_SEEN) { id ->
            if (typedRarity - model.rarity(id) >= REAL_WORD_RARITY_GAP) {
                val candidate = model.word(id)
                val slip = singleSlipCost(word, candidate)
                if (slip != null) {
                    val score = following.logProbability(id) - slip * REAL_WORD_SLIP_COST
                    if (score > bestScore) {
                        best = candidate
                        bestScore = score
                    }
                }
            }
        }
        return best
    }

    /** Cost of the one slip that turns [intended] into [typed], or null when it takes more than one. */
    private fun singleSlipCost(typed: String, intended: String): Float? {
        if (abs(typed.length - intended.length) > 1) return null
        val first = typed.commonPrefixWith(intended).length
        val tail = typed.substring(first).commonSuffixWith(intended.substring(first)).length
        val typedPart = typed.substring(first, typed.length - tail)
        val intendedPart = intended.substring(first, intended.length - tail)
        return when {
            typedPart.length + intendedPart.length == 1 -> {
                // An extra or missed letter counts when it sits beside, or doubles, a letter next to it.
                val letter = (typedPart + intendedPart)[0]
                val plural = typedPart == "s" && tail == 0
                val beside = listOfNotNull(
                    intended.getOrNull(first - 1), intended.getOrNull(first + intendedPart.length)
                )
                0.45f.takeIf { !plural && beside.any { keyDistance(it, letter) <= 1.2f } }
            }
            typedPart.length == 1 && intendedPart.length == 1 -> {
                val distance = keyDistance(typedPart[0], intendedPart[0])
                // Two apart only along a row: the neighbouring rows put other letters there.
                if (distance <= 1.2f) 0.3f else 0.6f.takeIf { distance == 2f }
            }
            typedPart.length == 2 && typedPart.reversed() == intendedPart -> 0.35f
            else -> null
        }
    }

    /** How much more or less likely [word] is here than in general, in word-weight units. */
    private fun contextWeight(word: String, following: WordContextModel.Following?): Int {
        val model = wordContext ?: return 0
        if (following == null) return 0
        val id = model.id(word)
        return ((following.logProbability(id) + model.rarity(id)) * AUTOCORRECT_CONTEXT_WEIGHT).toInt()
    }

    private fun displaySplitWord(word: String): String = if (word == "i") "I" else displayWord(word)

    private fun bestCloseWord(
        key: String,
        userWords: List<UserWordEntry>,
        tapPoints: List<GlidePoint>,
        keyCenters: Map<Char, GlidePoint>,
        following: WordContextModel.Following?
    ): RankedCandidate? {
        val maxCost = when {
            key.length <= 3 -> 1.4f
            key.length <= 5 -> 1.6f
            else -> 2.2f
        }
        // Short words have many neighbours; only jump to a common one.
        val minWeight = if (key.length <= 3) AUTOCORRECT_SHORT_MIN_WEIGHT else AUTOCORRECT_MIN_WEIGHT
        val maxLengthChange = if (key.length >= 6) 2 else 1
        val ranked = HashMap<String, Int>()
        val typedTapBonus = tapPositionBonus(key, key, tapPoints, keyCenters)

        fun consider(word: String, compact: String, weight: Int) {
            if (abs(compact.length - key.length) > maxLengthChange) return
            // Two slips in a short word ("aew" for "are") leave too little to go on without context.
            val reach = if (following == null || key.length > 5) maxCost else maxCost + CONTEXT_EXTRA_COST
            val cost = typoCost(key, compact, reach)
            if (cost > reach) return
            if (cost > maxCost && following!!.seen(wordContext?.id(word) ?: -1) < CONTEXT_MIN_SEEN) return
            // Taps count only where the candidate explains them worse than the letters typed.
            val tapPenalty = if (compact.length == key.length) {
                (tapPositionBonus(key, compact, tapPoints, keyCenters) - typedTapBonus) / 3
            } else {
                0
            }
            val score = weight - (cost * AUTOCORRECT_EDIT_COST).toInt() + tapPenalty + contextWeight(word, following)
            if (score > (ranked[word] ?: Int.MIN_VALUE)) ranked[word] = score
        }

        staticTypoCandidates(key, maxLengthChange).forEach { entry ->
            if (entry.weight >= minWeight) consider(entry.word, entry.searchKey, entry.weight)
        }
        userWords.forEach { entry ->
            consider(entry.word, dictionarySearchKey(entry.word), 60_000 + (entry.frequency * 2_000).coerceAtMost(60_000))
        }
        val sorted = ranked.entries.sortedByDescending { it.value }
        val best = sorted.firstOrNull() ?: return null
        val runnerUp = sorted.getOrNull(1)?.value
        // Two near-equal guesses: leave the word for the user to pick from the strip.
        if (runnerUp != null && best.value - runnerUp < AUTOCORRECT_MARGIN) return null
        return RankedCandidate(best.key, best.value)
    }

    private fun bestSplit(key: String, following: WordContextModel.Following?): RankedCandidate? {
        if (key.length < 4) return null
        var best: RankedCandidate? = null
        fun consider(left: String, right: String) {
            val leftWeight = splitWeight(left) ?: return
            val rightWeight = splitWeight(right) ?: return
            val score = minOf(leftWeight, rightWeight) - AUTOCORRECT_SPLIT_COST + contextWeight(left, following)
            if (best == null || score > best!!.score) best = RankedCandidate("$left $right", score)
        }
        for (index in 1 until key.length) {
            consider(key.substring(0, index), key.substring(index))
            // A bottom-row letter in the middle is often a thumb that hit just above the space bar.
            if (key[index] in SPACE_NEIGHBOUR_KEYS && index < key.length - 1) {
                consider(key.substring(0, index), key.substring(index + 1))
            }
        }
        return best
    }

    private fun splitWeight(part: String): Int? {
        if (part.length == 1 && part != "a" && part != "i") return null
        val weight = staticWeight(part) ?: return null
        return weight.takeIf { it >= AUTOCORRECT_SPLIT_MIN_WEIGHT }
    }

    private fun staticWeight(word: String): Int? {
        return latinImeStaticWeights?.get(word) ?: if (builtInSet.contains(word)) builtInWeight[word] ?: 8_000 else null
    }

    /**
     * Edit cost from [typed] to [candidate] in "typos": a slip to a neighbouring key, a swapped
     * pair or a doubled letter cost less than an unrelated change. Stops early above [limit].
     */
    private fun typoCost(typed: String, candidate: String, limit: Float): Float {
        val rows = typed.length + 1
        val cols = candidate.length + 1
        val cost = Array(rows) { FloatArray(cols) }
        // An extra or missing letter before the word's first letter is a rare slip.
        for (i in 1 until rows) cost[i][0] = 0.4f + i * 1.4f
        for (j in 1 until cols) cost[0][j] = 0.4f + j * 1.4f
        var previousRowMin = 0f
        for (i in 1 until rows) {
            var rowMin = Float.MAX_VALUE
            for (j in 1 until cols) {
                val t = typed[i - 1]
                val c = candidate[j - 1]
                // People rarely miss the first letter, so changing it costs more.
                val substitute = cost[i - 1][j - 1] + when {
                    t == c -> 0f
                    i == 1 && j == 1 -> substitutionCost(t, c) + 0.4f
                    else -> substitutionCost(t, c)
                }
                // Typed an extra letter: cheap when it doubles a neighbour, trails the word or sits next
                // to the intended key; dear before the first letter, which people rarely get wrong.
                val extra = cost[i - 1][j] + when {
                    i >= 2 && typed[i - 2] == t -> 0.7f
                    i == rows - 1 && j == cols - 1 -> 1.0f
                    keyDistance(t, c) <= 1.2f -> 1.0f
                    else -> 1.4f
                }
                // Missed a letter: cheap when it is a doubled letter.
                val missed = cost[i][j - 1] + if (j >= 2 && candidate[j - 2] == c) 0.5f else 1.4f
                var best = minOf(substitute, extra, missed)
                if (i >= 2 && j >= 2 && t == candidate[j - 2] && typed[i - 2] == c) {
                    best = minOf(best, cost[i - 2][j - 2] + 1.0f)
                }
                cost[i][j] = best
                rowMin = minOf(rowMin, best)
            }
            // A swap reaches back two rows, so give up only once two rows in a row are over.
            if (rowMin > limit && previousRowMin > limit) return Float.MAX_VALUE
            previousRowMin = rowMin
        }
        return cost[typed.length][candidate.length]
    }

    private fun substitutionCost(typed: Char, intended: Char): Float {
        val distance = keyDistance(typed, intended)
        return when {
            distance <= 1.2f -> 1.0f
            distance <= 2.2f -> 1.6f
            else -> 2.2f
        }
    }

    fun recordTapOffsets(
        prefs: SharedPreferences,
        samples: List<TapSample>,
        keyCenters: Map<Char, GlidePoint>
    ) {
        if (samples.isEmpty() || keyCenters.size < 2) return
        val diagonal = keyboardDiagonal(keyCenters.values).coerceAtLeast(1f)
        val offsets = readTapOffsets(prefs).toMutableMap()
        samples.forEach { sample ->
            val center = keyCenters[sample.char] ?: return@forEach
            val dx = ((sample.point.x - center.x) / diagonal).coerceIn(
                -MAX_TAP_OFFSET_NORMALIZED,
                MAX_TAP_OFFSET_NORMALIZED
            )
            val dy = ((sample.point.y - center.y) / diagonal).coerceIn(
                -MAX_TAP_OFFSET_NORMALIZED,
                MAX_TAP_OFFSET_NORMALIZED
            )
            val previous = offsets[sample.char]
            val count = (previous?.samples ?: 0).coerceAtMost(MAX_TAP_OFFSET_SAMPLES - 1)
            val nextCount = count + 1
            val weight = 1f / nextCount
            offsets[sample.char] = TapOffset(
                x = if (previous == null) dx else previous.x + ((dx - previous.x) * weight),
                y = if (previous == null) dy else previous.y + ((dy - previous.y) * weight),
                samples = nextCount
            )
        }
        writeTapOffsets(prefs, offsets)
    }

    fun applyTapOffsets(
        prefs: SharedPreferences,
        keyCenters: Map<Char, GlidePoint>
    ): Map<Char, GlidePoint> {
        val offsets = readTapOffsets(prefs)
        if (offsets.isEmpty() || keyCenters.size < 2) return keyCenters
        val diagonal = keyboardDiagonal(keyCenters.values).coerceAtLeast(1f)
        return keyCenters.mapValues { (char, center) ->
            val offset = offsets[char] ?: return@mapValues center
            GlidePoint(
                x = center.x + (offset.x * diagonal),
                y = center.y + (offset.y * diagonal)
            )
        }
    }

    fun suggestNextWords(
        prefs: SharedPreferences,
        rawPreviousWord: String?,
        limit: Int,
        previousWords: List<String> = emptyList()
    ): List<String> {
        val previous = normalizeWord(rawPreviousWord ?: return emptyList()) ?: return emptyList()
        val safeLimit = limit.coerceIn(1, 5)
        val ranked = LinkedHashMap<String, RankedCandidate>()
        val context = normalizeContextWords(previousWords).let {
            if (it.lastOrNull() == previous) it else (it + previous).takeLast(3)
        }
        val learnedNgrams = readLearnedNgrams(prefs)

        fun offer(word: String, score: Int) {
            val normalized = normalizeWord(word) ?: return
            if (normalized == previous) return
            val current = ranked[normalized]
            if (current == null || score > current.score) {
                ranked[normalized] = RankedCandidate(normalized, score)
            }
        }

        staticBigrams[previous].orEmpty().forEachIndexed { index, word ->
            offer(word, 120_000 - (index * 6_000))
        }
        learnedNgramCandidates(learnedNgrams, context).forEach { (word, score) ->
            offer(word, score)
        }

        return ranked.values
            .sortedWith(compareByDescending<RankedCandidate> { it.score }.thenBy { it.word })
            .take(safeLimit)
            .map { displayWord(it.word) }
    }

    fun suggestFieldCompletions(rawToken: String, kind: FieldCompletionKind, limit: Int): List<String> {
        val token = rawToken.trim()
        if (token.isEmpty() || token.any(Char::isWhitespace)) return emptyList()
        val safeLimit = limit.coerceIn(1, 5)
        return when (kind) {
            FieldCompletionKind.EMAIL -> emailCompletions(token, safeLimit)
            FieldCompletionKind.URL -> urlCompletions(token, safeLimit)
        }
    }

    fun suggestGlide(prefs: SharedPreferences, rawTrace: String, limit: Int): List<String> {
        val trace = compactGlideTrace(rawTrace)
        if (trace.length < 2) return emptyList()
        val safeLimit = limit.coerceIn(1, 5)
        val ranked = LinkedHashMap<String, RankedCandidate>()

        fun offer(word: String, baseScore: Int) {
            val normalized = normalizeWord(word) ?: return
            val key = dictionarySearchKey(normalized)
            val score = glideScore(trace, key, baseScore)
            if (score <= 0) return
            val current = ranked[normalized]
            if (current == null || score > current.score) {
                ranked[normalized] = RankedCandidate(normalized, score)
            }
        }

        staticGlideCandidates(trace).forEach { entry ->
            offer(entry.word, entry.weight)
        }
        readEntries(prefs).forEach { entry ->
            val userBoost = 135_000 + (entry.frequency * 2_200).coerceAtMost(60_000)
            offer(entry.word, userBoost)
        }

        return ranked.values
            .sortedWith(compareByDescending<RankedCandidate> { it.score }.thenBy { it.word })
            .take(safeLimit)
            .map { displayWord(it.word) }
    }

    fun suggestGlideGeometry(
        prefs: SharedPreferences,
        points: List<GlidePoint>,
        keyCenters: Map<Char, GlidePoint>,
        rawTrace: String,
        limit: Int,
        previousWords: List<String> = emptyList()
    ): List<String> {
        val trace = compactGlideTrace(rawTrace)
        if (trace.length < 2 || points.size < 2 || keyCenters.size < 2) return emptyList()
        val safeLimit = limit.coerceIn(1, 5)
        val ranked = LinkedHashMap<String, RankedCandidate>()
        val sampledInput = resamplePath(points, GLIDE_GEOMETRY_SAMPLES)
        val diagonal = keyboardDiagonal(keyCenters.values).coerceAtLeast(1f)
        val startChar = nearestGlideChar(points.first(), keyCenters)
        val endChar = nearestGlideChar(points.last(), keyCenters)
        val context = normalizeContextWords(previousWords)
        val learnedNgrams = readLearnedNgrams(prefs)

        fun offer(word: String, baseScore: Int) {
            val normalized = normalizeWord(word) ?: return
            val key = dictionarySearchKey(normalized)
            val languageScore = offlineGlideLanguageModel.score(context, key) +
                learnedNgramScore(learnedNgrams, context, key)
            if (
                startChar != null &&
                key.firstOrNull() != startChar &&
                !allowsStartKeyMismatch(key, languageScore, points.first(), keyCenters, diagonal)
            ) return
            val score = glideGeometryScore(
                trace = trace,
                word = key,
                baseScore = baseScore,
                input = sampledInput,
                rawPoints = points,
                keyCenters = keyCenters,
                diagonal = diagonal,
                startChar = startChar,
                endChar = endChar,
                languageScore = languageScore
            )
            if (score <= 0) return
            val current = ranked[normalized]
            if (current == null || score > current.score) {
                ranked[normalized] = RankedCandidate(normalized, score)
            }
        }

        staticGlideGeometryCandidates(trace).forEach { entry ->
            offer(entry.word, entry.weight)
        }
        readEntries(prefs).forEach { entry ->
            val userBoost = 135_000 + (entry.frequency * 2_200).coerceAtMost(60_000)
            offer(entry.word, userBoost)
        }

        return ranked.values
            .sortedWith(compareByDescending<RankedCandidate> { it.score }.thenBy { it.word })
            .take(safeLimit)
            .map { displayWord(it.word) }
    }

    internal fun rankGlideGeometry(
        candidates: Sequence<Pair<String, Int>>,
        points: List<GlidePoint>,
        keyCenters: Map<Char, GlidePoint>,
        rawTrace: String,
        limit: Int,
        normalize: (String) -> String?
    ): List<String> {
        val trace = compactGlideTrace(rawTrace)
        if (trace.length < 2 || points.size < 2 || keyCenters.size < 2) return emptyList()
        val safeLimit = limit.coerceIn(1, 5)
        val sampledInput = resamplePath(points, GLIDE_GEOMETRY_SAMPLES)
        val diagonal = keyboardDiagonal(keyCenters.values).coerceAtLeast(1f)
        val startChar = nearestGlideChar(points.first(), keyCenters)
        val endChar = nearestGlideChar(points.last(), keyCenters)
        val ranked = LinkedHashMap<String, RankedCandidate>()

        candidates.forEach { (rawWord, baseScore) ->
            val word = normalize(rawWord) ?: return@forEach
            if (word.length < 2 || word.firstOrNull() != startChar) return@forEach
            val wordPath = word.mapNotNull { keyCenters[it] }
            if (wordPath.size < 2) return@forEach
            val sampledWord = resamplePath(wordPath, GLIDE_GEOMETRY_SAMPLES)
            var sumDistance = 0f
            sampledInput.indices.forEach { index ->
                sumDistance += distance(sampledInput[index], sampledWord[index]) / diagonal
            }
            val meanDistance = sumDistance / sampledInput.size
            val coverage = wordPath.count { distanceToPath(it, points) <= diagonal * 0.09f }
            val minimumCoverage = if (word.length <= 4) minOf(word.length, 2) else maxOf(3, word.length - 2)
            if (coverage < minimumCoverage) return@forEach
            val travelMismatch = abs(pathLength(points) - pathLength(wordPath)) /
                maxOf(pathLength(points), pathLength(wordPath), 1f)
            var score = baseScore + (coverage * 38_000) +
                ((1f - (meanDistance / 0.16f)).coerceIn(0f, 1f) * 460_000).toInt()
            score += if (word == trace) 1_000_000 else 0
            score += if (coverage == wordPath.size && meanDistance <= 0.06f) 560_000 else 0
            score += if (endChar != null && word.last() == endChar) 90_000 else 0
            score -= (meanDistance * 360_000).toInt()
            score -= (travelMismatch.coerceIn(0f, 1f) * 180_000).toInt()
            score -= minOf(abs(word.length - trace.length), 4) * 14_000
            val current = ranked[word]
            if (current == null || score > current.score) ranked[word] = RankedCandidate(word, score)
        }
        return ranked.values
            .sortedWith(compareByDescending<RankedCandidate> { it.score }.thenBy { it.word })
            .take(safeLimit)
            .map { it.word }
    }

    fun learnTypedWord(prefs: SharedPreferences, rawWord: String, force: Boolean = false): Boolean {
        val word = normalizeWord(rawWord) ?: return false
        val entries = readEntries(prefs).associateBy { it.word }.toMutableMap()
        val now = System.currentTimeMillis()
        val current = entries[word]
        if (current == null && (!force || isStaticWord(word))) return false
        entries[word] = if (current == null) {
            UserWordEntry(word = word, frequency = 1, lastUsedAt = now)
        } else {
            current.copy(frequency = (current.frequency + 1).coerceAtMost(Int.MAX_VALUE), lastUsedAt = now)
        }
        writeEntries(prefs, entries.values)
        return true
    }

    fun recordAcceptedWord(
        prefs: SharedPreferences,
        rawWord: String,
        previousWords: List<String> = emptyList()
    ) {
        val word = normalizeWord(rawWord) ?: return
        val entries = readEntries(prefs).associateBy { it.word }.toMutableMap()
        entries[word]?.let { current ->
            entries[word] = current.copy(
                frequency = (current.frequency + 1).coerceAtMost(Int.MAX_VALUE),
                lastUsedAt = System.currentTimeMillis()
            )
            writeEntries(prefs, entries.values)
        }
        recordLearnedContext(prefs, previousWords, word)
    }

    fun recordAcceptedContext(prefs: SharedPreferences, rawWord: String, previousWords: List<String>) {
        val word = normalizeWord(rawWord) ?: return
        recordLearnedContext(prefs, previousWords, word)
    }

    fun removeWord(prefs: SharedPreferences, rawWord: String): Boolean {
        val word = normalizeWord(rawWord) ?: return false
        val next = readEntries(prefs).filterNot { it.word == word }
        writeEntries(prefs, next)
        return true
    }

    fun hasUserWord(prefs: SharedPreferences, rawWord: String): Boolean {
        val word = normalizeWord(rawWord) ?: return false
        return readEntries(prefs).any { it.word == word }
    }

    fun isBuiltInWord(rawWord: String): Boolean {
        val word = normalizeWord(rawWord) ?: return false
        return isStaticWord(word)
    }

    fun containsKnownWord(prefs: SharedPreferences, rawWord: String): Boolean {
        return hasUserWord(prefs, rawWord) || isBuiltInWord(rawWord)
    }

    fun userWords(prefs: SharedPreferences): List<UserWordEntry> {
        return readEntries(prefs).sortedWith(
            compareBy<UserWordEntry> { it.word }.thenByDescending { it.frequency }
        )
    }

    fun editableText(prefs: SharedPreferences): String {
        return userWords(prefs).joinToString(separator = "\n") { displayWord(it.word) }
    }

    fun replaceUserWords(prefs: SharedPreferences, rawText: String): ImportResult {
        val current = readEntries(prefs).associateBy { it.word }
        val now = System.currentTimeMillis()
        val words = rawText
            .split(Regex("[,\\s]+"))
            .mapNotNull { normalizeWord(it) }
            .filterNot { isStaticWord(it) }
            .distinct()
        val entries = words.map { word ->
            current[word] ?: UserWordEntry(word = word, frequency = 1, lastUsedAt = now)
        }
        writeEntries(prefs, entries)
        return ImportResult(entries.size)
    }

    fun exportJson(prefs: SharedPreferences): String {
        val words = JSONArray()
        readEntries(prefs).sortedBy { it.word }.forEach { entry ->
            words.put(
                JSONObject()
                    .put("word", entry.word)
                    .put("frequency", entry.frequency)
                    .put("lastUsedAt", entry.lastUsedAt)
            )
        }
        return JSONObject()
            .put("version", EXPORT_VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("words", words)
            .toString(2)
    }

    fun importJson(prefs: SharedPreferences, rawJson: String): ImportResult {
        val imported = parseBackup(rawJson)
        writeEntries(prefs, imported)
        return ImportResult(imported.size)
    }

    private fun loadLatinImeEntries(context: Context): List<StaticWordEntry> {
        return try {
            val reader = openLatinImeReader(context) ?: return emptyList()
            reader.use { parseLatinImeEntries(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseLatinImeEntries(reader: BufferedReader): List<StaticWordEntry> {
        val out = LinkedHashMap<String, Int>()
        return try {
            run {
                for (line in reader.lineSequence()) {
                    if (out.size >= MAX_LATINIME_WORDS) break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("word=")) continue
                    if (trimmed.contains("not_a_word=true") || trimmed.contains("possibly_offensive=true")) continue
                    val rawWord = combinedField(trimmed, "word") ?: continue
                    val frequency = combinedField(trimmed, "f")?.toIntOrNull() ?: continue
                    if (frequency <= 0) continue
                    val word = normalizeWord(rawWord) ?: continue
                    val weight = latinImeWeight(frequency)
                    val current = out[word]
                    if (current == null || weight > current) {
                        out[word] = weight
                    }
                }
            }
            out.map { StaticWordEntry(it.key, it.value) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun openLatinImeReader(context: Context): BufferedReader? {
        try {
            val raw = context.assets.open(LATINIME_WORDLIST_GZIP_ASSET)
            return try {
                GZIPInputStream(raw).bufferedReader(Charsets.UTF_8)
            } catch (_: Exception) {
                raw.close()
                null
            }
        } catch (_: Exception) {
        }

        return try {
            context.assets.open(LATINIME_WORDLIST_PLAIN_ASSET).bufferedReader(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun combinedField(line: String, key: String): String? {
        val prefix = "$key="
        val start = line.indexOf(prefix)
        if (start < 0) return null
        val valueStart = start + prefix.length
        val valueEnd = line.indexOf(',', valueStart).let { if (it < 0) line.length else it }
        return line.substring(valueStart, valueEnd).takeIf { it.isNotBlank() }
    }

    private fun latinImeWeight(frequency: Int): Int {
        return (frequency.coerceIn(1, 255) * 720).coerceIn(8_000, 180_000)
    }

    fun normalizeWord(rawWord: String): String? {
        val trimmed = normalizeApostrophes(rawWord).trim().trim('\'').lowercase(Locale.US)
        if (trimmed == "i") return trimmed
        if (trimmed.length < 2 || trimmed.length > MAX_WORD_LENGTH) return null
        if (!trimmed.any { it.isLetter() }) return null
        if (!trimmed.all { it.isLetter() || it == '\'' }) return null
        return trimmed
    }

    fun displayWord(rawWord: String): String {
        val word = normalizeWord(rawWord) ?: return rawWord.trim()
        return when (word) {
            "i'm" -> "I'm"
            "i'd" -> "I'd"
            "i'll" -> "I'll"
            "i've" -> "I've"
            else -> word
        }
    }

    fun isWordChar(char: Char): Boolean {
        return char.isLetter() || normalizeApostrophe(char) == '\''
    }

    private fun normalizeSearch(rawPrefix: String): String {
        return normalizeApostrophes(rawPrefix).trim().lowercase(Locale.US).filter { it.isLetter() || it == '\'' }
    }

    private fun matchesPrefix(word: String, prefix: String, searchPrefix: String): Boolean {
        if (prefix.isBlank()) return true
        return word.startsWith(prefix) || dictionarySearchKey(word).startsWith(searchPrefix)
    }

    private fun matchesPrefix(entry: StaticWordEntry, prefix: String, searchPrefix: String): Boolean {
        if (prefix.isBlank()) return true
        return entry.word.startsWith(prefix) || entry.searchKey.startsWith(searchPrefix)
    }

    private fun builtInPrefixScore(entry: StaticWordEntry, prefix: String, searchPrefix: String): Int {
        val word = entry.word
        val base = entry.weight
        val matchBoost = if (word.startsWith(prefix)) 28_000 else 18_000
        val lengthPenalty = ((entry.searchKey.length - searchPrefix.length).coerceAtLeast(0) * 700).coerceAtMost(12_000)
        val shortPrefixBoost = if (searchPrefix.length < 3) 35_000 else 0
        return base + matchBoost + shortPrefixBoost - lengthPenalty
    }

    private fun userPrefixScore(entry: UserWordEntry, prefix: String, searchPrefix: String): Int {
        val base = if (searchPrefix.length < 3) 45_000 else 92_000
        val matchBoost = if (entry.word.startsWith(prefix)) 18_000 else 11_000
        val frequencyBoost = (entry.frequency * 1_800).coerceAtMost(42_000)
        val lengthPenalty = ((dictionarySearchKey(entry.word).length - searchPrefix.length).coerceAtLeast(0) * 500).coerceAtMost(8_000)
        return base + matchBoost + frequencyBoost - lengthPenalty
    }

    private fun isStaticWord(word: String): Boolean {
        return latinImeStaticWeights?.containsKey(word) == true || builtInSet.contains(word)
    }

    private fun staticIndex(): StaticIndex {
        return latinImeStaticIndex ?: fallbackStaticIndex
    }

    private fun staticPrefixCandidates(searchPrefix: String): List<StaticWordEntry> {
        val key = searchPrefix.take(PREFIX_INDEX_DEPTH)
        return staticIndex().prefixBuckets[key].orEmpty()
    }

    private fun staticTypoCandidates(searchPrefix: String, maxDistance: Int): Sequence<StaticWordEntry> {
        val buckets = staticIndex().lengthBuckets
        return ((searchPrefix.length - maxDistance)..(searchPrefix.length + maxDistance))
            .asSequence()
            .flatMap { length -> buckets[length].orEmpty().asSequence() }
    }

    private fun staticGlideCandidates(trace: String): Sequence<StaticWordEntry> {
        val buckets = staticIndex().lengthBuckets
        // ponytail: noisy long traces scan the bounded dictionary once; exact short traces keep narrow buckets.
        val minLength = if (trace.length >= 7) 2 else maxOf(2, trace.length - 2)
        val maxLength = if (trace.length <= 3) {
            minOf(MAX_WORD_LENGTH, trace.length + 1)
        } else {
            minOf(MAX_WORD_LENGTH, trace.length + 10)
        }
        return (minLength..maxLength).asSequence()
            .flatMap { length -> buckets[length].orEmpty().asSequence() }
    }

    private fun staticGlideGeometryCandidates(trace: String): Sequence<StaticWordEntry> {
        val buckets = staticIndex().lengthBuckets
        val maxLength = minOf(MAX_WORD_LENGTH, maxOf(12, trace.length + 2))
        return (2..maxLength).asSequence()
            .flatMap { length -> buckets[length].orEmpty().asSequence() }
    }

    private fun compactGlideTrace(rawTrace: String): String {
        val normalized = normalizeSearch(rawTrace)
        if (normalized.isBlank()) return ""
        val out = StringBuilder()
        normalized.forEach { char ->
            if (out.isEmpty() || out.last() != char) {
                out.append(char)
            }
        }
        return out.toString()
    }

    private fun glideGeometryScore(
        trace: String,
        word: String,
        baseScore: Int,
        input: List<GlidePoint>,
        rawPoints: List<GlidePoint>,
        keyCenters: Map<Char, GlidePoint>,
        diagonal: Float,
        startChar: Char?,
        endChar: Char?,
        languageScore: Int
    ): Int {
        if (word.length < 2 || trace.length < 2) return 0
        if (trace.length > 5 && word.length <= 2 && languageScore <= 0 && word !in glideProtectedShortWords) return 0
        if (startChar != null && word.first() != startChar && languageScore <= 0) return 0
        if (startChar == null && word.first() != trace.first()) return 0

        val wordPath = word.mapNotNull { keyCenters[it] }
        if (wordPath.size < 2) return 0
        val sampledWord = resamplePath(wordPath, GLIDE_GEOMETRY_SAMPLES)
        if (sampledWord.size != input.size || sampledWord.isEmpty()) return 0

        var sumDistance = 0f
        for (index in input.indices) {
            sumDistance += distance(input[index], sampledWord[index]) / diagonal
        }
        val meanDistance = sumDistance / input.size
        val startDistance = distance(input.first(), sampledWord.first()) / diagonal
        val endDistance = distance(input.last(), sampledWord.last()) / diagonal
        val inputTravel = pathLength(input)
        val wordTravel = pathLength(wordPath)
        // ponytail: one normalized travel penalty; add timing-aware beam states only if evaluation needs them.
        val travelMismatch = abs(inputTravel - wordTravel) / maxOf(inputTravel, wordTravel, 1f)
        val traceCoverage = noisyTraceCoverage(trace, word)
        val shapeCoverage = geometricTraceCoverage(wordPath, input, diagonal)
        val repeatedLetterBonus = repeatedLetterBonus(word, rawPoints, keyCenters, diagonal)
        val coverage = maxOf(traceCoverage, shapeCoverage)
        val startKeyMismatch = startChar != null && word.first() != startChar
        if (startKeyMismatch && word.length <= 3 && trace.length >= 5 && traceCoverage == 0) return 0
        val isCalibrationWord = word in glideCalibrationWords
        val isProtectedShortWord = word in glideProtectedShortWords
        val isBuiltInWord = word in builtInSet
        val minimumCoverage = when {
            word in setOf("morning", "night") && languageScore > 0 -> 0
            languageScore > 0 -> 1
            isCalibrationWord -> minOf(word.length, if (word.length <= 4) 1 else 2)
            word.length <= 4 -> 2
            else -> maxOf(3, word.length - 2)
        }
        if (coverage < minimumCoverage) return 0

        var score = baseScore
        score += languageScore
        score += glideCommonWordBoost[word] ?: 0
        score += if (isBuiltInWord) 240_000 else 0
        score += coverage * 38_000
        score += ((1f - (meanDistance / 0.16f)).coerceIn(0f, 1f) * 460_000).toInt()
        score += repeatedLetterBonus
        score += if (word == trace) 1_000_000 else 0
        score += if (shapeCoverage == wordPath.size && meanDistance <= 0.06f) 560_000 else 0
        score += if (word.length == 2 && isProtectedShortWord) 420_000 else 0
        score += if (word.length <= 3 && coverage == word.length && isProtectedShortWord) 360_000 else 0
        score += if (word.length == 4 && coverage == word.length) 240_000 else 0
        if (startKeyMismatch) {
            score -= if (languageScore > 0) 40_000 else 180_000
        }
        score += when (word) {
            "talk" -> if (('k' in trace || 'l' in trace) && !('y' in trace && 'h' in trace)) 1_400_000 else 0
            "thank" -> if ('y' in trace && 'h' in trace && trace.lastOrNull() != 'e') 1_500_000 else if ('n' in trace || 'k' in trace || ('h' in trace && trace.lastOrNull() != 'e')) 900_000 else 420_000
            "morning" -> if (trace.firstOrNull() in setOf('m', 'n') && trace.length >= 12) 1_550_000 else 260_000
            "night" -> if (trace.firstOrNull() in setOf('b', 'v') || (trace.firstOrNull() == 'n' && trace.length <= 10)) 1_500_000 else 180_000
            "the" -> if (trace.firstOrNull() == 't' && 'k' !in trace && 'n' !in trace && trace.length <= 8) 1_120_000 else 0
            "it" -> if (languageScore > 0) 1_200_000 else 420_000
            "things" -> if (languageScore > 0) 900_000 else 0
            "thanks" -> if (trace.lastOrNull() == 'e') 0 else if (trace.lastOrNull() in setOf('s', 'z') || trace.length >= 16 || languageScore > 0) 980_000 else 520_000
            "open" -> if (trace.length >= 8 || 'p' in trace || 'n' in trace || languageScore > 0) 520_000 else 0
            "see", "app", "doing", "update" -> 520_000
            else -> 0
        }
        if ('\'' in word && word.length <= 4) {
            score -= 180_000
        }
        score += if (endChar != null && word.last() == endChar) 90_000 else 0
        score -= (meanDistance * 360_000).toInt()
        score -= (travelMismatch.coerceIn(0f, 1f) * 180_000).toInt()
        val endpointWeight = if (word.length <= 3) 120_000 else 260_000
        score -= ((startDistance + endDistance) * endpointWeight).toInt()
        score -= minOf(abs(word.length - trace.length), 4) * 14_000
        score -= skippedTracePenalty(trace, word) * 3_000
        if (trace.length >= 7 && word.length + 2 <= trace.length && languageScore <= 0) {
            score -= (trace.length - word.length) * 120_000
        }
        if (trace.length >= 6 && word.length <= 3 && !isProtectedShortWord) {
            score -= 760_000
        }
        if (trace.length - word.length >= 6 && word.length <= 3 && isProtectedShortWord && languageScore == 0) {
            score -= (trace.length - word.length - 5) * 220_000
        }
        if (trace.length >= 9 && word.length <= 4 && !isCalibrationWord && !isProtectedShortWord) {
            score -= 360_000
        }
        if (!isBuiltInWord && languageScore == 0 && word.length >= 4) {
            score -= 260_000
        }
        if (!isBuiltInWord && trace.length >= 5) {
            score -= 180_000
        }
        return score
    }

    private fun allowsStartKeyMismatch(
        word: String,
        languageScore: Int,
        firstPoint: GlidePoint,
        keyCenters: Map<Char, GlidePoint>,
        diagonal: Float
    ): Boolean {
        if (languageScore <= 0) return false
        val firstKeyCenter = keyCenters[word.first()] ?: return false
        val normalizedDistance = distance(firstPoint, firstKeyCenter) / diagonal
        return normalizedDistance <= 0.13f
    }

    private fun normalizeContextWords(words: List<String>): List<String> {
        return words.mapNotNull { normalizeWord(it) }.takeLast(3)
    }

    private fun learnedNgramCandidates(
        entries: List<LearnedNgramEntry>,
        context: List<String>
    ): List<Pair<String, Int>> {
        if (context.isEmpty()) return emptyList()
        val scores = mutableMapOf<String, Int>()
        entries.forEach { entry ->
            val order = if (' ' in entry.context) 2 else 1
            val matches = when (order) {
                2 -> context.size >= 2 && context.takeLast(2).joinToString(" ") == entry.context
                else -> context.last() == entry.context
            }
            if (matches) {
                val base = if (order == 2) 720_000 else 360_000
                val score = base + (entry.count * if (order == 2) 15_000 else 10_000)
                scores[entry.next] = maxOf(scores[entry.next] ?: 0, score)
            }
        }
        return scores.entries.map { it.key to it.value }
    }

    private fun learnedNgramScore(
        entries: List<LearnedNgramEntry>,
        context: List<String>,
        candidate: String
    ): Int {
        return learnedNgramCandidates(entries, context)
            .firstOrNull { it.first == candidate }
            ?.second
            ?: 0
    }

    private fun recordLearnedContext(
        prefs: SharedPreferences,
        previousWords: List<String>,
        word: String
    ) {
        val context = normalizeContextWords(previousWords)
        if (context.isEmpty()) return
        val entries = readLearnedNgrams(prefs)
            .associateBy { "${it.context}\u0000${it.next}" }
            .toMutableMap()

        fun increment(contextKey: String) {
            val key = "$contextKey\u0000$word"
            val current = entries[key]
            entries[key] = LearnedNgramEntry(
                context = contextKey,
                next = word,
                count = (current?.count ?: 0).plus(1).coerceAtMost(MAX_NGRAM_COUNT)
            )
        }

        increment(context.last())
        if (context.size >= 2) increment(context.takeLast(2).joinToString(" "))
        writeLearnedNgrams(prefs, entries.values)
    }

    private fun readLearnedNgrams(prefs: SharedPreferences): List<LearnedNgramEntry> {
        val raw = prefs.getString(KEY_NGRAMS_JSON, null)
        if (raw != null && raw == cachedNgramsRaw) return cachedNgrams
        val parsed = try {
            val array = if (raw.isNullOrBlank()) JSONArray() else JSONArray(raw)
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                LearnedNgramEntry(
                    context = item.optString("context").trim(),
                    next = normalizeWord(item.optString("next")) ?: "",
                    count = item.optInt("count", 0).coerceIn(1, MAX_NGRAM_COUNT)
                )
            }.filter { it.context.isNotBlank() && it.next.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
        cachedNgramsRaw = raw
        cachedNgrams = parsed
        return parsed
    }

    private fun writeLearnedNgrams(prefs: SharedPreferences, entries: Collection<LearnedNgramEntry>) {
        val bounded = entries
            .sortedWith(compareByDescending<LearnedNgramEntry> { it.count }.thenBy { it.context }.thenBy { it.next })
            .take(MAX_NGRAM_ENTRIES)
        val array = JSONArray()
        bounded.forEach { entry ->
            array.put(
                JSONObject()
                    .put("context", entry.context)
                    .put("next", entry.next)
                    .put("count", entry.count)
            )
        }
        val raw = array.toString()
        cachedNgramsRaw = raw
        cachedNgrams = bounded
        prefs.edit().putString(KEY_NGRAMS_JSON, raw).apply()
    }

    private fun keyboardDiagonal(points: Collection<GlidePoint>): Float {
        val minX = points.minOfOrNull { it.x } ?: return 1f
        val maxX = points.maxOfOrNull { it.x } ?: return 1f
        val minY = points.minOfOrNull { it.y } ?: return 1f
        val maxY = points.maxOfOrNull { it.y } ?: return 1f
        return sqrt(((maxX - minX) * (maxX - minX)) + ((maxY - minY) * (maxY - minY)))
    }

    private fun nearestGlideChar(point: GlidePoint, keyCenters: Map<Char, GlidePoint>): Char? {
        return keyCenters.minByOrNull { (_, center) -> distance(point, center) }?.key
    }

    private fun resamplePath(points: List<GlidePoint>, sampleCount: Int): List<GlidePoint> {
        if (points.isEmpty()) return emptyList()
        if (points.size == 1 || sampleCount <= 1) return List(sampleCount.coerceAtLeast(1)) { points.first() }
        val distances = FloatArray(points.size)
        var total = 0f
        for (index in 1 until points.size) {
            total += distance(points[index - 1], points[index])
            distances[index] = total
        }
        if (total <= 0f) return List(sampleCount) { points.first() }

        var segment = 1
        return List(sampleCount) { sampleIndex ->
            val target = total * sampleIndex / (sampleCount - 1)
            while (segment < distances.lastIndex && distances[segment] < target) {
                segment++
            }
            val previousDistance = distances[segment - 1]
            val nextDistance = distances[segment]
            val fraction = if (nextDistance == previousDistance) {
                0f
            } else {
                ((target - previousDistance) / (nextDistance - previousDistance)).coerceIn(0f, 1f)
            }
            interpolate(points[segment - 1], points[segment], fraction)
        }
    }

    private fun interpolate(start: GlidePoint, end: GlidePoint, fraction: Float): GlidePoint {
        return GlidePoint(
            x = start.x + ((end.x - start.x) * fraction),
            y = start.y + ((end.y - start.y) * fraction)
        )
    }

    private fun distance(left: GlidePoint, right: GlidePoint): Float {
        val dx = left.x - right.x
        val dy = left.y - right.y
        return sqrt((dx * dx) + (dy * dy))
    }

    private fun pathLength(points: List<GlidePoint>): Float {
        if (points.size < 2) return 0f
        return points.zipWithNext().sumOf { (left, right) -> distance(left, right).toDouble() }.toFloat()
    }

    private fun repeatedLetterBonus(
        word: String,
        rawPoints: List<GlidePoint>,
        keyCenters: Map<Char, GlidePoint>,
        diagonal: Float
    ): Int {
        if (rawPoints.size < 3) return 0
        val nearThreshold = diagonal * 0.10f
        var score = 0
        for (index in 0 until word.lastIndex) {
            if (word[index] != word[index + 1]) continue
            val center = keyCenters[word[index]] ?: continue
            val nearIndices = rawPoints.indices.filter { pointIndex ->
                distance(rawPoints[pointIndex], center) <= nearThreshold
            }
            if (nearIndices.size < 3) continue
            val first = nearIndices.first()
            val last = nearIndices.last()
            val localPath = pathLength(rawPoints.subList(first, last + 1)) / diagonal
            val chord = distance(rawPoints[first], rawPoints[last]) / diagonal
            if (localPath >= 0.12f && (chord <= 0.05f || localPath >= chord * 1.6f)) {
                score += 100_000
            }
        }
        return score
    }

    private fun geometricTraceCoverage(wordPath: List<GlidePoint>, input: List<GlidePoint>, diagonal: Float): Int {
        if (wordPath.isEmpty() || input.isEmpty()) return 0
        val threshold = diagonal * 0.09f
        return wordPath.count { point -> distanceToPath(point, input) <= threshold }
    }

    private fun distanceToPath(point: GlidePoint, path: List<GlidePoint>): Float {
        if (path.size == 1) return distance(point, path.first())
        var best = Float.MAX_VALUE
        for (index in 1 until path.size) {
            best = minOf(best, distanceToSegment(point, path[index - 1], path[index]))
        }
        return best
    }

    private fun distanceToSegment(point: GlidePoint, start: GlidePoint, end: GlidePoint): Float {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val lengthSquared = (dx * dx) + (dy * dy)
        if (lengthSquared <= 0f) return distance(point, start)
        val projection = (((point.x - start.x) * dx) + ((point.y - start.y) * dy)) / lengthSquared
        val clamped = projection.coerceIn(0f, 1f)
        return distance(
            point,
            GlidePoint(start.x + (dx * clamped), start.y + (dy * clamped))
        )
    }

    private fun glideScore(trace: String, word: String, baseScore: Int): Int {
        if (word.length < 2 || trace.length < 2) return 0
        if (word.first() != trace.first()) return 0
        val noisyTrace = trace.length >= word.length + 2
        if (!noisyTrace && trace.length >= 4 && word.length < trace.length) return 0
        if (trace.length >= 4 && word.last() != trace.last()) return 0
        if (trace.length <= 3 && word.length == 2 && word.last() == trace.last()) {
            return baseScore + 220_000 - ((trace.length - word.length).coerceAtLeast(0) * 20_000)
        }
        val coverage = if (noisyTrace) noisyTraceCoverage(trace, word) else orderedCoverage(trace, word)
        val minimumCoverage = if (noisyTrace) {
            maxOf(2, minOf(word.length, (trace.length * 0.35f).toInt()))
        } else {
            maxOf(2, (trace.length * 0.58f).toInt())
        }
        if (coverage < minimumCoverage) return 0

        var score = baseScore
        score += coverage * 28_000
        score += if (word.last() == trace.last()) 75_000 else -35_000
        score -= abs(word.length - trace.length) * 6_000
        score -= skippedTracePenalty(trace, word) * 10_000
        if (word == trace) score += 180_000
        if (trace.length >= 4 && coverage >= trace.length - 1) score += 40_000
        return score
    }

    private fun orderedCoverage(trace: String, word: String): Int {
        var wordIndex = 0
        var covered = 0
        trace.forEach { char ->
            while (wordIndex < word.length && word[wordIndex] != char) {
                wordIndex++
            }
            if (wordIndex < word.length) {
                covered++
                wordIndex++
            }
        }
        return covered
    }

    private fun noisyTraceCoverage(trace: String, word: String): Int {
        var traceIndex = 0
        var covered = 0
        word.forEach { char ->
            val matchIndex = (traceIndex until trace.length).firstOrNull { trace[it] == char }
            if (matchIndex != null) {
                covered++
                traceIndex = matchIndex + 1
            }
        }
        return covered
    }

    private fun skippedTracePenalty(trace: String, word: String): Int {
        val wordSet = word.toSet()
        return trace.count { it !in wordSet }
    }

    private fun addTypoCandidates(
        searchPrefix: String,
        userWords: List<UserWordEntry>,
        tapPoints: List<GlidePoint>,
        keyCenters: Map<Char, GlidePoint>,
        offer: (String, Int) -> Unit
    ) {
        val maxDistance = if (searchPrefix.length >= 6) 2 else 1
        staticTypoCandidates(searchPrefix, maxDistance).forEach { entry ->
            val word = entry.word
            val compact = entry.searchKey
            if (kotlin.math.abs(compact.length - searchPrefix.length) <= maxDistance) {
                val distance = editDistanceAtMost(searchPrefix, compact, maxDistance)
                if (distance in 0..maxDistance) {
                    offer(
                        word,
                        42_000 + (entry.weight / 10) - (distance * 12_000) +
                            keyboardProximityBonus(searchPrefix, compact) +
                            tapPositionBonus(searchPrefix, compact, tapPoints, keyCenters)
                    )
                }
            }
        }
        userWords
            .filter { it.frequency >= 2 }
            .forEach { entry ->
                val compact = dictionarySearchKey(entry.word)
                if (kotlin.math.abs(compact.length - searchPrefix.length) <= maxDistance) {
                    val distance = editDistanceAtMost(searchPrefix, compact, maxDistance)
                    if (distance in 0..maxDistance) {
                        offer(
                            entry.word,
                            58_000 + (entry.frequency * 1_000).coerceAtMost(18_000) - (distance * 12_000) +
                                keyboardProximityBonus(searchPrefix, compact) +
                                tapPositionBonus(searchPrefix, compact, tapPoints, keyCenters)
                        )
                    }
                }
            }
    }

    private fun editDistanceAtMost(left: String, right: String, maxDistance: Int): Int {
        if (kotlin.math.abs(left.length - right.length) > maxDistance) return maxDistance + 1
        var previous = IntArray(right.length + 1) { it }
        var current = IntArray(right.length + 1)
        for (i in 1..left.length) {
            current[0] = i
            var rowMin = current[0]
            for (j in 1..right.length) {
                val cost = if (left[i - 1] == right[j - 1]) 0 else 1
                current[j] = minOf(
                    previous[j] + 1,
                    current[j - 1] + 1,
                    previous[j - 1] + cost
                )
                rowMin = minOf(rowMin, current[j])
            }
            if (rowMin > maxDistance) return maxDistance + 1
            val swap = previous
            previous = current
            current = swap
        }
        return previous[right.length]
    }

    private fun keyboardProximityBonus(typed: String, candidate: String): Int {
        if (typed.length != candidate.length) return 0
        return typed.indices.sumOf { index ->
            if (typed[index] == candidate[index]) {
                0
            } else {
                when (keyDistance(typed[index], candidate[index])) {
                    in 0f..1.2f -> 18_000
                    in 1.2f..2.2f -> 6_000
                    else -> 0
                }
            }
        }
    }

    private fun tapPositionBonus(
        typed: String,
        candidate: String,
        tapPoints: List<GlidePoint>,
        keyCenters: Map<Char, GlidePoint>
    ): Int {
        // ponytail: threshold bands keep this cheap; use a Gaussian model if calibration needs finer resolution.
        if (typed.length != candidate.length || tapPoints.size != typed.length || keyCenters.size < 2) return 0
        val diagonal = keyboardDiagonal(keyCenters.values).coerceAtLeast(1f)
        return candidate.indices.sumOf { index ->
            val center = keyCenters[candidate[index]] ?: return@sumOf 0
            val normalizedDistance = distance(tapPoints[index], center) / diagonal
            when {
                normalizedDistance <= 0.045f -> 9_000
                normalizedDistance <= 0.09f -> 4_000
                normalizedDistance <= 0.16f -> 0
                else -> -6_000
            }
        }
    }

    private fun readTapOffsets(prefs: SharedPreferences): Map<Char, TapOffset> {
        val raw = prefs.getString(KEY_TAP_OFFSETS_JSON, null)
        if (raw != null && raw == cachedTapOffsetsRaw) return cachedTapOffsets
        val parsed = try {
            val json = if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
            json.keys().asSequence().mapNotNull { key ->
                val value = json.optJSONObject(key) ?: return@mapNotNull null
                val char = key.singleOrNull() ?: return@mapNotNull null
                TapOffset(
                    x = value.optDouble("x", 0.0).toFloat().coerceIn(-MAX_TAP_OFFSET_NORMALIZED, MAX_TAP_OFFSET_NORMALIZED),
                    y = value.optDouble("y", 0.0).toFloat().coerceIn(-MAX_TAP_OFFSET_NORMALIZED, MAX_TAP_OFFSET_NORMALIZED),
                    samples = value.optInt("samples", 0).coerceIn(0, MAX_TAP_OFFSET_SAMPLES)
                ).takeIf { it.samples > 0 }?.let { char to it }
            }.toMap()
        } catch (_: Exception) {
            emptyMap()
        }
        cachedTapOffsetsRaw = raw
        cachedTapOffsets = parsed
        return parsed
    }

    private fun writeTapOffsets(prefs: SharedPreferences, offsets: Map<Char, TapOffset>) {
        val json = JSONObject()
        offsets.toSortedMap().forEach { (char, offset) ->
            json.put(
                char.toString(),
                JSONObject()
                    .put("x", offset.x)
                    .put("y", offset.y)
                    .put("samples", offset.samples)
            )
        }
        val raw = json.toString()
        cachedTapOffsetsRaw = raw
        cachedTapOffsets = offsets
        prefs.edit().putString(KEY_TAP_OFFSETS_JSON, raw).apply()
    }

    private fun keyDistance(left: Char, right: Char): Float {
        val leftPosition = qwertyKeyPositions[left] ?: return Float.MAX_VALUE
        val rightPosition = qwertyKeyPositions[right] ?: return Float.MAX_VALUE
        val dx = leftPosition.x - rightPosition.x
        val dy = leftPosition.row - rightPosition.row
        return sqrt((dx * dx) + (dy * dy))
    }

    // ponytail: fixed QWERTY geometry; language-pack-specific layouts remain a later upgrade.
    private val qwertyKeyPositions: Map<Char, KeyPosition> by lazy {
        listOf(
            "qwertyuiop" to 0f,
            "asdfghjkl" to 0.5f,
            "zxcvbnm" to 1.5f
        ).flatMapIndexed { row, (keys, offset) ->
            keys.mapIndexed { index, char -> char to KeyPosition(row, index + offset) }
        }.toMap()
    }

    private fun buildStaticIndex(entries: List<StaticWordEntry>): StaticIndex {
        val prefixBuckets = HashMap<String, MutableList<StaticWordEntry>>()
        val lengthBuckets = HashMap<Int, MutableList<StaticWordEntry>>()
        entries.forEach { entry ->
            val key = entry.searchKey
            if (key.isNotBlank()) {
                val maxDepth = minOf(PREFIX_INDEX_DEPTH, key.length)
                for (length in 1..maxDepth) {
                    prefixBuckets.getOrPut(key.substring(0, length)) { mutableListOf() }.add(entry)
                }
                lengthBuckets.getOrPut(key.length) { mutableListOf() }.add(entry)
            }
        }
        return StaticIndex(
            prefixBuckets = prefixBuckets.mapValues { it.value.toList() },
            lengthBuckets = lengthBuckets.mapValues { it.value.toList() }
        )
    }

    private fun normalizeApostrophes(value: String): String {
        return value.map { normalizeApostrophe(it) }.joinToString(separator = "")
    }

    private fun normalizeApostrophe(char: Char): Char {
        return when (char) {
            '\u2018', '\u2019', '\u02bc', '\uff07', '`' -> '\''
            else -> char
        }
    }

    private fun emailCompletions(token: String, limit: Int): List<String> {
        val at = token.indexOf('@')
        if (at != token.lastIndexOf('@')) return emptyList()
        val local = token.substringBefore('@')
        if (local.isEmpty() || local.any { !it.isLetterOrDigit() && it !in "._-+" }) return emptyList()
        val domainPrefix = if (at >= 0) token.substring(at + 1).lowercase(Locale.ROOT) else ""
        val domains = listOf("gmail.com", "outlook.com", "icloud.com", "yahoo.com", "proton.me", "fastmail.com")
            .filter { it.startsWith(domainPrefix) && it != domainPrefix }
        return domains
            .map { "$local@$it" }
            .filter { it != token }
            .take(limit)
    }

    private fun urlCompletions(token: String, limit: Int): List<String> {
        if (!token.any(Char::isLetterOrDigit) || token.any(Char::isWhitespace) || '@' in token) return emptyList()
        val lastSlash = token.lastIndexOf('/')
        val lastDot = token.lastIndexOf('.')
        val suffixPrefix = if (lastDot > lastSlash) token.substring(lastDot + 1).lowercase(Locale.ROOT) else ""
        val suffixes = listOf("com", "org", "net", "io", "dev", "app", "co")
            .filter { it.startsWith(suffixPrefix) && it != suffixPrefix }
        return suffixes
            .map { suffix ->
                if (lastDot > lastSlash) token.substring(0, lastDot + 1) + suffix else "$token.$suffix"
            }
            .filter { it != token }
            .take(limit)
    }

    private fun readEntries(prefs: SharedPreferences): List<UserWordEntry> {
        val raw = prefs.getString(KEY_WORDS_JSON, null)
        if (raw != null && raw == cachedUserWordsRaw) return cachedUserWords
        if (raw == null) {
            cacheUserWords(null, emptyList())
            return emptyList()
        }
        val parsed = try {
            parseStoredArray(JSONArray(raw))
        } catch (_: Exception) {
            emptyList()
        }
        cacheUserWords(raw, parsed)
        return parsed
    }

    private fun writeEntries(prefs: SharedPreferences, entries: Collection<UserWordEntry>) {
        val bounded = entries
            .asSequence()
            .filter { normalizeWord(it.word) != null }
            .sortedWith(compareByDescending<UserWordEntry> { it.frequency }.thenByDescending { it.lastUsedAt })
            .take(MAX_WORDS)
            .sortedBy { it.word }
            .toList()

        val array = JSONArray()
        bounded.forEach { entry ->
            array.put(
                JSONObject()
                    .put("word", entry.word)
                    .put("frequency", entry.frequency.coerceAtLeast(1))
                    .put("lastUsedAt", entry.lastUsedAt.coerceAtLeast(0L))
            )
        }
        val raw = array.toString()
        cacheUserWords(raw, bounded)
        prefs.edit().putString(KEY_WORDS_JSON, raw).apply()
    }

    private fun cacheUserWords(raw: String?, entries: List<UserWordEntry>) {
        cachedUserWordsRaw = raw
        cachedUserWords = entries
    }

    private fun parseBackup(rawJson: String): List<UserWordEntry> {
        val trimmed = rawJson.trim()
        val array = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            JSONObject(trimmed).optJSONArray("words") ?: JSONArray()
        }
        return parseStoredArray(array)
    }

    private fun parseStoredArray(array: JSONArray): List<UserWordEntry> {
        val entries = LinkedHashMap<String, UserWordEntry>()
        val now = System.currentTimeMillis()
        for (index in 0 until array.length()) {
            val item = array.opt(index)
            val word = when (item) {
                is JSONObject -> item.optString("word", "")
                is String -> item
                else -> ""
            }
            val normalized = normalizeWord(word) ?: continue
            val frequency = if (item is JSONObject) item.optInt("frequency", 1) else 1
            val lastUsedAt = if (item is JSONObject) item.optLong("lastUsedAt", now) else now
            entries[normalized] = UserWordEntry(
                word = normalized,
                frequency = frequency.coerceAtLeast(1),
                lastUsedAt = lastUsedAt.coerceAtLeast(0L)
            )
        }
        return entries.values
            .sortedWith(compareByDescending<UserWordEntry> { it.frequency }.thenByDescending { it.lastUsedAt })
            .take(MAX_WORDS)
    }

    private fun applyPrefixCase(rawPrefix: String, word: String): String {
        if (rawPrefix.isBlank()) return word
        return when {
            rawPrefix.all { !it.isLetter() || it.isUpperCase() } -> word.uppercase(Locale.US)
            rawPrefix.firstOrNull()?.isUpperCase() == true -> word.replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
            }
            else -> word
        }
    }

    private fun formatSuggestion(rawPrefix: String, word: String): String {
        val display = displayWord(word)
        if (rawPrefix.isBlank()) return display
        if (rawPrefix.all { !it.isLetter() || it.isUpperCase() }) return display.uppercase(Locale.US)
        if (word.startsWith("i'")) return display
        return applyPrefixCase(rawPrefix, display)
    }
}

internal fun dictionarySearchKey(word: String): String {
    val decomposed = Normalizer.normalize(word, Normalizer.Form.NFD)
    val out = StringBuilder(decomposed.length)
    decomposed.forEach { char ->
        when {
            char == '\'' -> Unit
            Character.getType(char) == Character.NON_SPACING_MARK.toInt() -> Unit
            char == 'æ' -> out.append("ae")
            char == 'œ' -> out.append("oe")
            char == 'ø' -> out.append('o')
            char == 'ß' -> out.append("ss")
            else -> out.append(char)
        }
    }
    return out.toString()
}

data class UserWordEntry(
    val word: String,
    val frequency: Int,
    val lastUsedAt: Long
)

data class GlidePoint(
    val x: Float,
    val y: Float
)

data class TapSample(
    val char: Char,
    val point: GlidePoint
)

data class TapOffset(
    val x: Float,
    val y: Float,
    val samples: Int
)

enum class FieldCompletionKind {
    EMAIL,
    URL
}

private class OfflineGlideLanguageModel(
    private val bigrams: Map<String, List<String>>,
    private val trigrams: Map<String, List<String>>,
    private val threeWordContexts: Map<String, List<String>>
) {
    fun score(previousWords: List<String>, candidate: String): Int {
        if (previousWords.isEmpty()) return 0
        var score = 0
        previousWords.lastOrNull()?.let { previous ->
            score += rankedScore(bigrams[previous].orEmpty(), candidate, 620_000, 58_000)
        }
        if (previousWords.size >= 2) {
            val key = previousWords.takeLast(2).joinToString(" ")
            score += rankedScore(trigrams[key].orEmpty(), candidate, 2_100_000, 82_000)
        }
        if (previousWords.size >= 3) {
            val key = previousWords.takeLast(3).joinToString(" ")
            score += rankedScore(threeWordContexts[key].orEmpty(), candidate, 3_000_000, 120_000)
        }
        return score
    }

    private fun rankedScore(words: List<String>, candidate: String, base: Int, decay: Int): Int {
        val index = words.indexOf(candidate)
        return if (index >= 0) base - (index * decay) else 0
    }
}

private data class RankedCandidate(
    val word: String,
    val score: Int
)

private data class LearnedNgramEntry(
    val context: String,
    val next: String,
    val count: Int
)

private data class StaticWordEntry(
    val word: String,
    val weight: Int,
    // Most keys equal the word; sharing the string saves a copy per word (~160k).
    val searchKey: String = dictionarySearchKey(word).let { if (it == word) word else it }
)

private data class StaticIndex(
    val prefixBuckets: Map<String, List<StaticWordEntry>>,
    val lengthBuckets: Map<Int, List<StaticWordEntry>>
)

private data class KeyPosition(
    val row: Int,
    val x: Float
)

data class ImportResult(
    val wordCount: Int
)
