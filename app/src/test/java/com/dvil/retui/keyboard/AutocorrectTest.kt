package com.dvil.retui.keyboard

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import kotlin.system.measureNanoTime

class AutocorrectTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun loadWordList() {
            val file = File("src/main/assets/latinime/en_US_wordlist.combined.gz")
            val pairs = ByteBuffer.wrap(File("src/main/assets/wordpairs/en.rkw").readBytes())
            LocalDictionary.preload(GZIPInputStream(file.inputStream()).bufferedReader(), WordContextModel(pairs))
        }

        @AfterClass
        @JvmStatic
        fun unloadWordList() = LocalDictionary.unloadForTest()

        private val fixes = listOf(
            "teh" to "the", "hte" to "the", "adn" to "and", "yuo" to "you", "taht" to "that",
            "jsut" to "just", "wnat" to "want", "becuase" to "because", "thier" to "their",
            "recieve" to "receive", "definately" to "definitely", "tommorow" to "tomorrow",
            "goign" to "going", "waht" to "what", "thw" to "the", "abd" to "and",
            "whst" to "what", "beacuse" to "because", "realy" to "really", "probaly" to "probably",
            "somthing" to "something", "tbe" to "the", "wirk" to "work", "comming" to "coming",
            "shoudl" to "should", "woudl" to "would", "coudl" to "could", "agian" to "again",
            "freind" to "friend", "tehy" to "they", "knwo" to "know", "peopel" to "people",
            "abotu" to "about", "liek" to "like", "nto" to "not", "ahve" to "have", "yhe" to "the",
            "dont" to "don't", "wont" to "won't", "im" to "I'm", "ive" to "I've", "youre" to "you're", "i" to "I",
            "Teh" to "The", "Dont" to "Don't",
            "thisnis" to "this is", "ofthe" to "of the", "inthe" to "in the", "itnis" to "it is",
            "Thisnis" to "This is", "andthe" to "and the",
            "hellow" to "hello", "Hellow" to "Hello", "thanksw" to "thanks", "goodd" to "good", "hrllo" to "hello",
            "helo" to "hello", "alot" to "a lot", "Alot" to "A lot", "hes" to "he's", "shes" to "she's"
        )

        // Real words, names, slang and shorthand that must be left as typed.
        private val keeps = listOf(
            "the", "form", "from", "there", "their", "its", "ill", "well", "were", "cant",
            "lol", "ok", "okay", "gonna", "wanna", "yeah", "hmm", "NASA", "iPhone", "GitHub",
            "retui", "termux", "kotlin", "sudo", "brb", "idk", "tbh",
            "xd", "haha", "emoji", "wifi", "url", "mâine", "când", "să", "über", "señor"
        )
    }

    @Test
    fun fixesCommonTypos() {
        val prefs = FakeSharedPreferences()
        val misses = fixes.mapNotNull { (typed, expected) ->
            val got = LocalDictionary.autocorrect(prefs, typed)
            if (got == expected) null else "$typed -> $got (want $expected)"
        }
        println("autocorrect fixes: ${fixes.size - misses.size}/${fixes.size}")
        misses.forEach { println("  miss: $it") }
        assertTrue("too many misses:\n${misses.joinToString("\n")}", misses.size <= fixes.size / 10)
    }

    @Test
    fun leavesKnownAndUnfamiliarWordsAlone() {
        val prefs = FakeSharedPreferences()
        val changed = keeps.mapNotNull { typed ->
            LocalDictionary.autocorrect(prefs, typed)?.let { "$typed -> $it" }
        }
        changed.forEach { println("  changed: $it") }
        assertTrue("changed words it should keep:\n${changed.joinToString("\n")}", changed.size <= keeps.size / 10)
    }

    @Test
    fun possessivesAndTheirNamesStay() {
        listOf("York", "Kim", "Pluto's", "weather's").forEach {
            assertEquals(it, null, LocalDictionary.autocorrect(FakeSharedPreferences(), it))
        }
    }

    @Test
    fun startsOnOnlyWhenEveryPhoneLanguageIsEnglish() {
        assertTrue(KeyboardPrefs.allEnglish(listOf("en", "en")))
        assertEquals(false, KeyboardPrefs.allEnglish(listOf("en", "ro")))
        assertEquals(false, KeyboardPrefs.allEnglish(listOf("de")))
    }

    @Test
    fun learnedWordsAreNeverCorrected() {
        val prefs = FakeSharedPreferences()
        assertEquals("the", LocalDictionary.autocorrect(prefs, "teh"))
        LocalDictionary.learnTypedWord(prefs, "teh", force = true)
        assertEquals(null, LocalDictionary.autocorrect(prefs, "teh"))
    }

    /** What space would do to the last word of [text]. */
    private fun correctLast(text: String, prefs: FakeSharedPreferences = FakeSharedPreferences()): String? {
        val typed = text.takeLastWhile { LocalDictionary.isWordChar(it) }
        val context = LocalDictionary.sentenceContext(text.dropLast(typed.length))
        return LocalDictionary.autocorrect(prefs, typed, previousWords = context)
    }

    @Test
    fun contextFixesSlipsThatSpellRareWords() {
        assertEquals("are", correctLast("how awe"))
        assertEquals("are", correctLast("Hey, how awe"))
        assertEquals("are", correctLast("Hi how aew"))
        assertEquals("are", correctLast("I'm fine. Where awe"))
    }

    @Test
    fun contextLeavesRealWordsAlone() {
        val texts = listOf(
            "in awe", "shock and awe", "Awe", "fine. Awe", "how Awe", "how ate", "thank your", "one if",
            "smart phones", "he is bald", "new york", "take that witch"
        )
        texts.forEach { assertEquals(it, null, correctLast(it)) }
    }

    @Test
    fun wordsAfterAnotherLanguageAreLeftAlone() {
        listOf("mujhe paani", "tum kaise ho", "bahut achchi hai").forEach { text ->
            assertEquals(text, null, correctLast(text))
        }
        // Names and chat shorthand are not another language.
        assertEquals("the", correctLast("told Priyanka teh"))
        assertEquals("coming", correctLast("idk comming"))
    }

    @Test
    fun wordsTheUserLearnedWinOverContext() {
        val prefs = FakeSharedPreferences()
        assertEquals("are", correctLast("how aew", prefs))
        LocalDictionary.learnTypedWord(prefs, "aew", force = true)
        assertEquals(null, correctLast("how aew", prefs))
    }

    @Test
    fun sentenceContextStopsWhereTheSentenceDoes() {
        val start = WordContextModel.SENTENCE_START
        assertEquals(listOf(start), LocalDictionary.sentenceContext(""))
        assertEquals(listOf(start, "how"), LocalDictionary.sentenceContext("Fine. how "))
        assertEquals(listOf("have", "a"), LocalDictionary.sentenceContext("I have a "))
        assertEquals(listOf("well", "don't"), LocalDictionary.sentenceContext("well, don’t "))
        assertEquals(listOf(start), LocalDictionary.sentenceContext("at 10 "))
    }

    @Test
    fun staysFastEnoughForEverySpace() {
        val prefs = FakeSharedPreferences()
        val words = fixes.map { it.first } + keeps
        LocalDictionary.autocorrect(prefs, "warmup")
        val averageMs = measureNanoTime {
            words.forEach { LocalDictionary.autocorrect(prefs, it, previousWords = listOf("to", "the")) }
        } / 1e6 / words.size
        println("autocorrect average ${"%.2f".format(averageMs)} ms")
        assertTrue("autocorrect took ${averageMs}ms per word", averageMs < 30.0)
    }
}
