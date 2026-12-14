package com.dvil.retui.keyboard

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.system.measureNanoTime

class AutocorrectTest {
    companion object {
        @BeforeClass
        @JvmStatic
        fun loadWordList() {
            val file = File("src/main/assets/latinime/en_US_wordlist.combined.gz")
            LocalDictionary.preload(GZIPInputStream(file.inputStream()).bufferedReader())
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

    @Test
    fun staysFastEnoughForEverySpace() {
        val prefs = FakeSharedPreferences()
        val words = fixes.map { it.first } + keeps
        LocalDictionary.autocorrect(prefs, "warmup")
        val averageMs = measureNanoTime { words.forEach { LocalDictionary.autocorrect(prefs, it) } } / 1e6 / words.size
        println("autocorrect average ${"%.2f".format(averageMs)} ms")
        assertTrue("autocorrect took ${averageMs}ms per word", averageMs < 30.0)
    }
}
