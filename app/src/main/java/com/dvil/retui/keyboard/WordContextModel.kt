package com.dvil.retui.keyboard

import android.content.Context
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.exp
import kotlin.math.ln

/**
 * How often English words follow each other, read in place from a packed file. Mapped from the APK,
 * so it takes no heap.
 *
 * Little endian, each section padded to 4 bytes. N words, B pairs, M triple contexts, T triples:
 * - "RKW1", then N, B, M, T as int32
 * - int32[N+1] where each word's text starts, then the UTF-8 text, words sorted by bytes
 * - uint16[N] rarity, -ln(probability) * 1000
 * - int32[N+1] where each word's pairs start, int32[N] the sum of their counts
 * - uint16[B] the next word, ascending per context, then uint8[B] round(ln(count) * 20)
 * - int32[M] the pair each triple context is, ascending, int32[M+1] where its triples start,
 *   int32[M] the sum of their counts
 * - uint16[T] the next word, then uint8[T] its count, as for pairs
 *
 * "<s>" is a word too: it stands for the start of a sentence.
 */
internal class WordContextModel(source: ByteBuffer) {
    companion object {
        private const val ASSET = "wordpairs/en.rkw"
        private const val MAGIC = 0x31574B52 // "RKW1"
        /** Stands in for the previous word at the start of a sentence. */
        const val SENTENCE_START = "<s>"
        /** Weight of the word's general frequency against what was seen in this context. */
        private const val BACKOFF = 60.0
        private const val UNSEEN_RARITY = 18f

        fun open(context: Context): WordContextModel? = try {
            context.assets.openFd(ASSET).use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { channel ->
                    WordContextModel(channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length))
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private val data: ByteBuffer = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    private val words: Int
    private val wordEnd: Int
    private val text: Int
    private val rarity: Int
    private val pairStart: Int
    private val pairTotal: Int
    private val pairNext: Int
    private val pairCount: Int
    private val triples: Int
    private val tripleContext: Int
    private val tripleStart: Int
    private val tripleTotal: Int
    private val tripleNext: Int
    private val tripleCount: Int

    init {
        require(data.getInt(0) == MAGIC) { "not a word-pair file" }
        words = data.getInt(4)
        val pairs = data.getInt(8)
        triples = data.getInt(12)
        val tripleRows = data.getInt(16)
        var at = 20
        fun section(bytes: Int): Int = at.also { at += (bytes + 3) and 3.inv() }
        wordEnd = section((words + 1) * 4)
        text = section(data.getInt(wordEnd + words * 4))
        rarity = section(words * 2)
        pairStart = section((words + 1) * 4)
        pairTotal = section(words * 4)
        pairNext = section(pairs * 2)
        pairCount = section(pairs)
        tripleContext = section(triples * 4)
        tripleStart = section((triples + 1) * 4)
        tripleTotal = section(triples * 4)
        tripleNext = section(tripleRows * 2)
        tripleCount = section(tripleRows)
        require(at == data.limit()) { "word-pair file is cut short" }
    }

    /** Position of [word] in the file, or -1. */
    fun id(word: String): Int {
        val key = word.toByteArray()
        var low = 0
        var high = words - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val order = compare(middle, key)
            if (order == 0) return middle
            if (order < 0) low = middle + 1 else high = middle - 1
        }
        return -1
    }

    private fun compare(id: Int, key: ByteArray): Int {
        val start = data.getInt(wordEnd + id * 4)
        val length = data.getInt(wordEnd + id * 4 + 4) - start
        for (index in 0 until minOf(length, key.size)) {
            val difference = (data.get(text + start + index).toInt() and 0xFF) - (key[index].toInt() and 0xFF)
            if (difference != 0) return difference
        }
        return length - key.size
    }

    fun word(id: Int): String {
        val start = data.getInt(wordEnd + id * 4)
        return String(ByteArray(data.getInt(wordEnd + id * 4 + 4) - start) { data.get(text + start + it) })
    }

    /** -ln of how likely the word is on its own: about 5 for "are", 12 for "awe". */
    fun rarity(id: Int): Float =
        if (id < 0) UNSEEN_RARITY else (data.getShort(rarity + id * 2).toInt() and 0xFFFF) / 1000f

    /** What follows the last two of [previous], or null when the file does not know the last one. */
    fun after(previous: List<String>): Following? {
        val last = id(previous.lastOrNull() ?: return null)
        if (last < 0) return null
        val beforeLast = if (previous.size > 1) id(previous[previous.size - 2]) else -1
        return Following(last, beforeLast)
    }

    inner class Following(last: Int, beforeLast: Int) {
        private val pairFrom = data.getInt(pairStart + last * 4)
        private val pairTo = data.getInt(pairStart + last * 4 + 4)
        private val pairSum = data.getInt(pairTotal + last * 4)
        private val triple: Int = if (beforeLast < 0) -1 else {
            val pair = find(
                pairNext, data.getInt(pairStart + beforeLast * 4), data.getInt(pairStart + beforeLast * 4 + 4), last
            )
            if (pair < 0) -1 else findContext(pair)
        }
        private val tripleFrom = if (triple < 0) 0 else data.getInt(tripleStart + triple * 4)
        private val tripleTo = if (triple < 0) 0 else data.getInt(tripleStart + triple * 4 + 4)
        private val tripleSum = if (triple < 0) 0 else data.getInt(tripleTotal + triple * 4)

        private fun pairSeen(id: Int): Int = count(pairCount, find(pairNext, pairFrom, pairTo, id))

        private fun tripleSeen(id: Int): Int = count(tripleCount, find(tripleNext, tripleFrom, tripleTo, id))

        /** Times the word was seen here. */
        fun seen(id: Int): Int = maxOf(pairSeen(id), tripleSeen(id))

        /** ln of how likely the word is here. */
        fun logProbability(id: Int): Float {
            val alone = exp(-rarity(id).toDouble())
            val afterOne = (pairSeen(id) + BACKOFF * alone) / (pairSum + BACKOFF)
            if (triple < 0) return ln(afterOne).toFloat()
            return ln((tripleSeen(id) + BACKOFF * afterOne) / (tripleSum + BACKOFF)).toFloat()
        }

        /** Calls [action] for each word seen here at least [times] times. */
        fun forEachSeen(times: Int, action: (Int) -> Unit) {
            // A kept triple always has its pair, with at least the same count.
            for (index in pairFrom until pairTo) {
                if (count(pairCount, index) >= times) action(unsignedShort(pairNext, index))
            }
        }
    }

    private fun unsignedShort(section: Int, index: Int): Int = data.getShort(section + index * 2).toInt() and 0xFFFF

    private fun count(section: Int, index: Int): Int =
        if (index < 0) 0 else Math.round(exp((data.get(section + index).toInt() and 0xFF) / 20.0)).toInt()

    private fun find(section: Int, from: Int, to: Int, id: Int): Int =
        search(from, to, id) { unsignedShort(section, it) }

    private fun findContext(pair: Int): Int = search(0, triples, pair) { data.getInt(tripleContext + it * 4) }

    private inline fun search(from: Int, to: Int, wanted: Int, valueAt: (Int) -> Int): Int {
        var low = from
        var high = to - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val value = valueAt(middle)
            if (value == wanted) return middle
            if (value < wanted) low = middle + 1 else high = middle - 1
        }
        return -1
    }
}
