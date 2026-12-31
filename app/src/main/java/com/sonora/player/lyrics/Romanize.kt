package com.sonora.player.lyrics

import android.os.Build
import java.text.Normalizer

/**
 * Lyrics in Latin letters, to sing along without reading the script. India's scripts are done here, the way people
 * type them ("tum hi ho", not "tuma hī ho"): Android's own transliterator writes the vowels Hindi doesn't say.
 * Everything else (Korean, Cyrillic, Arabic, kana…) goes through Android's.
 */
object Romanize {
    /** Whether [text] has a fair amount of another script in it. */
    fun needed(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty()) return false
        return letters.count { !latin(it) } * 5 > letters.length
    }

    /** [line] in Latin letters, or null when it's in them already or can't be done on the phone (kanji). */
    fun line(line: String): String? {
        if (line.none { it.isLetter() && !latin(it) }) return null
        val out = StringBuilder()
        val run = StringBuilder()
        var indic = false
        fun flush() {
            if (run.isNotEmpty()) out.append(if (indic) word(run.toString()) else run)
            run.setLength(0)
        }
        // Precomposed letters with a dot come apart, so one table covers both spellings.
        for (ch in Normalizer.normalize(line, Normalizer.Form.NFC)) {
            val i = ch.code in 0x0900..0x0D7F && ch !in '\u0964'..'\u0965' || (indic && ch in "\u200c\u200d")
            if (i != indic) { flush(); indic = i }
            run.append(if (ch in '\u0964'..'\u0965') ',' else ch)
        }
        flush()
        var s = out.toString()
        if (s.any { it.isLetter() && !latin(it) }) s = other(s) ?: return null
        return s.replace(Regex("\\s+"), " ").trim().trimEnd(',').ifEmpty { null }
    }

    private fun latin(c: Char) = c.code < 0x250 || c.code in 0x1E00..0x1EFF

    private fun other(s: String): String? {
        // Chinese characters read differently in Japanese; Android only knows the Chinese way.
        val kana = s.any { it.code in 0x3040..0x30FF }
        if (kana && s.any { it.code in 0x4E00..0x9FFF }) return null
        if (Build.VERSION.SDK_INT < 29) return null
        return runCatching { android.icu.text.Transliterator.getInstance("Any-Latin; NFD; [:Nonspacing Mark:] Remove; NFC").transliterate(s) }.getOrNull()
    }

    // ---- India's scripts: Unicode lays them out alike, so one table by place in the block does for all of them.

    private val vowels = mapOf(
        0x05 to "a", 0x06 to "aa", 0x07 to "i", 0x08 to "ee", 0x09 to "u", 0x0A to "oo", 0x0B to "ri", 0x0D to "e", 0x0E to "e", 0x0F to "e",
        0x10 to "ai", 0x11 to "o", 0x12 to "o", 0x13 to "o", 0x14 to "au", 0x60 to "ri",
    )
    private val signs = mapOf(
        0x3E to "aa", 0x3F to "i", 0x40 to "ee", 0x41 to "u", 0x42 to "oo", 0x43 to "ri", 0x45 to "e", 0x46 to "e", 0x47 to "e", 0x48 to "ai",
        0x49 to "o", 0x4A to "o", 0x4B to "o", 0x4C to "au",
    )
    private val consonants = mapOf(
        0x15 to "k", 0x16 to "kh", 0x17 to "g", 0x18 to "gh", 0x19 to "n", 0x1A to "ch", 0x1B to "chh", 0x1C to "j", 0x1D to "jh", 0x1E to "n",
        0x1F to "t", 0x20 to "th", 0x21 to "d", 0x22 to "dh", 0x23 to "n", 0x24 to "t", 0x25 to "th", 0x26 to "d", 0x27 to "dh", 0x28 to "n",
        0x29 to "n", 0x2A to "p", 0x2B to "ph", 0x2C to "b", 0x2D to "bh", 0x2E to "m", 0x2F to "y", 0x30 to "r", 0x31 to "r", 0x32 to "l",
        0x33 to "l", 0x34 to "zh", 0x35 to "v", 0x36 to "sh", 0x37 to "sh", 0x38 to "s", 0x39 to "h",
        // Letters some fonts and files still store in one piece.
        0x58 to "q", 0x59 to "kh", 0x5A to "g", 0x5B to "z", 0x5C to "d", 0x5D to "dh", 0x5E to "f", 0x5F to "y",
    )
    private val dotted = mapOf(0x15 to "q", 0x16 to "kh", 0x17 to "g", 0x1C to "z", 0x21 to "d", 0x22 to "dh", 0x2B to "f", 0x38 to "sh", 0x2F to "y")

    /** Small words everyone writes one way, whatever the letters say. */
    private val usual = mapOf(
        "यह" to "yeh", "वह" to "woh", "ये" to "ye", "वो" to "woh", "में" to "mein", "मैं" to "main", "हैं" to "hain", "है" to "hai", "नहीं" to "nahi", "क्यों" to "kyun",
        "हूँ" to "hoon", "हूं" to "hoon", "तू" to "tu", "की" to "ki", "भी" to "bhi", "ही" to "hi", "जी" to "ji", "सी" to "si", "थी" to "thi",
    )

    /** One syllable: its consonants, its vowel (null when none is written, so the "a" that goes without saying) and a nasal after. */
    private class Syl(var c: String, var v: String?, var tail: String = "", var cluster: Boolean = false, var mute: Boolean = false)

    private fun word(w: String): String {
        usual[w]?.let { return it }
        val base = w.firstOrNull { it.code in 0x0900..0x0D7F }?.code?.and(0x7F.inv()) ?: return w
        val syls = ArrayList<Syl>()
        var join = false // the last consonant had its vowel cut off: the next one joins it
        var double = false // Punjabi's mark for a doubled letter
        var i = 0
        while (i < w.length) {
            val o = w[i].code - base
            val cons = consonants[o]
            when {
                cons != null -> {
                    var c = cons
                    if (i + 1 < w.length && w[i + 1].code - base == 0x3C) { c = dotted[o] ?: c; i++ }
                    if (base == 0x0980 && o == 0x2F) c = "j"
                    if (double) { c = c.take(1) + c; double = false }
                    val last = syls.lastOrNull()
                    if (join && last != null) {
                        last.c = when { last.c == "j" && o == 0x1E -> "gy"; last.c.endsWith("k") && o == 0x37 -> last.c + "sh"; else -> last.c + c }
                        last.mute = false
                        last.cluster = true
                    } else syls += Syl(c, null)
                    join = false
                }
                o == 0x4D -> { join = true; syls.lastOrNull()?.mute = true }
                signs[o] != null -> syls.lastOrNull()?.v = signs[o]
                vowels[o] != null -> { syls += Syl("", vowels[o]); join = false }
                // A nasal: "m" before the lips' letters, "n" elsewhere.
                o in 0x00..0x02 || o == 0x70 -> {
                    val next = w.getOrNull(i + 1)?.let { it.code - base }
                    syls.lastOrNull()?.tail = if (next != null && next in 0x2A..0x2E) "m" else if (base >= 0x0B80 && next == null) "m" else "n"
                }
                o == 0x71 -> double = true
                o == 0x03 -> syls.lastOrNull()?.tail = "h"
                o in 0x66..0x6F -> { syls += Syl(('0' + (o - 0x66)).toString(), ""); join = false }
            }
            i++
        }
        // The unwritten "a" is said in the south's languages, and mostly not in the north's: not at a word's end, nor in the middle between two sounded syllables.
        val north = base <= 0x0B00
        fun sounded(s: Syl) = !s.mute && (s.v == null || s.v!!.isNotEmpty())
        if (north) {
            val end = syls.lastOrNull()
            if (syls.size > 1 && end != null && end.v == null && !end.cluster && end.tail.isEmpty()) end.mute = true
            for (k in syls.size - 2 downTo 1) {
                val s = syls[k]
                if (s.v != null || s.mute || s.cluster || s.tail.isNotEmpty() || s.c.isEmpty()) continue
                val before = syls[k - 1]; val after = syls[k + 1]
                if (sounded(before) && before.tail.isEmpty() && sounded(after) && !after.cluster && after.c.isNotEmpty()) s.mute = true
            }
        }
        val inherent = if (base == 0x0980) "o" else "a"
        val sb = StringBuilder()
        syls.forEachIndexed { k, s ->
            var v = if (s.mute) "" else s.v ?: inherent
            // "mera", not "meraa"; "gaadi", not "gaadee".
            if (k == syls.lastIndex && s.tail.isEmpty() && syls.size > 1) v = when (v) { "aa" -> "a"; "ee" -> "i"; "oo" -> "u"; else -> v }
            sb.append(s.c).append(v).append(s.tail)
        }
        return sb.toString()
    }
}
