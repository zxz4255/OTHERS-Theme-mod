/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import net.ccbluex.liquidbounce.features.module.modules.misc.music.LyricLine
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Compiles [LyricLine] tracks into a seek-safe, deterministic [SonnetProgram]
 * with lossless semantic word segmentation, parser-derived grapheme timing,
 * paragraph classification, shot grouping (up to 4 lines / 6s), and transitions.
 */
object SonnetProgramCompiler {

    private const val MICRO_LINE_DURATION_THRESHOLD = 0.10
    private const val SHORT_LINE_DURATION_THRESHOLD = 0.18
    private const val MICRO_LINE_RENDER_FLOOR = 0.067
    private const val INSTRUMENTAL_GAP_MIN_SEC = 6.5

    private val SHOT_KINDS = SonnetShotKind.entries
    private val TRANSITION_KINDS = SonnetTransitionKind.entries

    private val CHORUS_HINT = Regex("chorus|副歌|サビ", RegexOption.IGNORE_CASE)
    private val BREAK_HINT = Regex("bridge|break|間奏|间奏|ブリッジ|interlude", RegexOption.IGNORE_CASE)
    private val EMPHASIS_PUNCT = Regex("[!?！？…]")
    private val INSTRUMENTAL_TEXT = Regex("^[♪♫♩♬~～\\s·•\\-—.…]+$")

    private val JA_PARTICLES = setOf('は', 'が', 'を', 'に', 'で', 'と', 'も', 'の', 'へ', 'や', 'か', 'ね', 'よ', 'わ')
    private val ZH_PARTICLES = setOf('的', '了', '在', '是', '和', '与', '着', '过', '也', '都', '就', '把', '被', '让', '给', '向', '从', '啊', '呀', '吗', '呢', '吧')

    private enum class ScriptClass {
        SPACE,
        PUNCT,
        HAN,
        HIRAGANA,
        KATAKANA,
        HANGUL,
        LATIN_NUM,
        OTHER,
    }

    private fun classifyCodePoint(cp: Int): ScriptClass {
        if (Character.isWhitespace(cp)) return ScriptClass.SPACE
        return when {
            cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0xF900..0xFAFF || cp == 0x3005 -> ScriptClass.HAN
            cp in 0x3040..0x309F -> ScriptClass.HIRAGANA
            cp in 0x30A0..0x30FF || cp in 0x31F0..0x31FF || cp == 0x30FC -> ScriptClass.KATAKANA
            cp in 0xAC00..0xD7AF || cp in 0x1100..0x11FF || cp in 0x3130..0x318F -> ScriptClass.HANGUL
            Character.isLetterOrDigit(cp) -> ScriptClass.LATIN_NUM
            else -> {
                val t = Character.getType(cp)
                if (t == Character.CONNECTOR_PUNCTUATION.toInt() ||
                    t == Character.DASH_PUNCTUATION.toInt() ||
                    t == Character.START_PUNCTUATION.toInt() ||
                    t == Character.END_PUNCTUATION.toInt() ||
                    t == Character.INITIAL_QUOTE_PUNCTUATION.toInt() ||
                    t == Character.FINAL_QUOTE_PUNCTUATION.toInt() ||
                    t == Character.OTHER_PUNCTUATION.toInt() ||
                    t == Character.MATH_SYMBOL.toInt() ||
                    t == Character.CURRENCY_SYMBOL.toInt() ||
                    t == Character.MODIFIER_SYMBOL.toInt() ||
                    t == Character.OTHER_SYMBOL.toInt()
                ) ScriptClass.PUNCT else ScriptClass.OTHER
            }
        }
    }

    private fun isWordLikeText(text: String): Boolean {
        if (text.isEmpty()) return false
        if (text == "♪") return true
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val cls = classifyCodePoint(cp)
            if (cls != ScriptClass.SPACE && cls != ScriptClass.PUNCT) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /** Splits a string into grapheme clusters via [BreakIterator.getCharacterInstance]. */
    fun splitGraphemes(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val it = BreakIterator.getCharacterInstance(Locale.ROOT)
        it.setText(text)
        val out = ArrayList<String>(text.length)
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            out.add(text.substring(start, end))
            start = end
            end = it.next()
        }
        return out
    }

    private data class WordPart(val text: String, val index: Int, val isWordLike: Boolean)

    /**
     * Lossless word-granularity segmentation covering Latin, Hangul, Japanese mixed script
     * (Kanji/Katakana/Hiragana with particle splits), and pure Chinese Han poetic chunking.
     */
    private fun segmentWords(fullText: String, sourceLine: LyricLine?): List<WordPart> {
        if (fullText.isEmpty()) return emptyList()
        if (fullText == "♪") return listOf(WordPart("♪", 0, true))

        // Check if parser-provided LyricWord entries already encode multi-character semantic words.
        if (sourceLine != null && sourceLine.words.size >= 2) {
            val reconstructed = StringBuilder(fullText.length)
            var hasMultiCharNonSpace = false
            for (w in sourceLine.words) {
                reconstructed.append(w.text)
                if (w.text.trim().length >= 2) hasMultiCharNonSpace = true
            }
            if (hasMultiCharNonSpace && reconstructed.toString() == fullText) {
                // Only use word list directly if it isn't trivially 1 giant token or all 1-char splits.
                val avgLen = sourceLine.words.count { it.text.isNotBlank() }
                if (avgLen >= 2 && sourceLine.words.none { it.text.trim().length > 10 && containsHan(it.text) }) {
                    val parts = ArrayList<WordPart>(sourceLine.words.size)
                    var cursor = 0
                    for (w in sourceLine.words) {
                        if (w.text.isNotEmpty()) {
                            // Keep splitting spaces separated from words so sticky punct behaves identically.
                            splitLeadingTrailingSpace(w.text, cursor, parts)
                            cursor += w.text.length
                        }
                    }
                    if (parts.isNotEmpty()) return parts
                }
            }
        }

        val hasKana = fullText.any { it in '\u3040'..'\u30FF' }
        val parts = ArrayList<WordPart>()
        var i = 0
        while (i < fullText.length) {
            val cp = fullText.codePointAt(i)
            val cls = classifyCodePoint(cp)
            val start = i
            when (cls) {
                ScriptClass.SPACE -> {
                    while (i < fullText.length && classifyCodePoint(fullText.codePointAt(i)) == ScriptClass.SPACE) {
                        i += Character.charCount(fullText.codePointAt(i))
                    }
                    parts.add(WordPart(fullText.substring(start, i), start, false))
                }
                ScriptClass.PUNCT -> {
                    i += Character.charCount(cp)
                    parts.add(WordPart(fullText.substring(start, i), start, false))
                }
                ScriptClass.LATIN_NUM -> {
                    while (i < fullText.length) {
                        val c = fullText.codePointAt(i)
                        val k = classifyCodePoint(c)
                        if (k == ScriptClass.LATIN_NUM) {
                            i += Character.charCount(c)
                        } else if ((c == '\''.code || c == '\u2019'.code || c == '-'.code) &&
                            i + 1 < fullText.length &&
                            classifyCodePoint(fullText.codePointAt(i + 1)) == ScriptClass.LATIN_NUM
                        ) {
                            i += 1
                        } else {
                            break
                        }
                    }
                    parts.add(WordPart(fullText.substring(start, i), start, true))
                }
                ScriptClass.HANGUL -> {
                    while (i < fullText.length && classifyCodePoint(fullText.codePointAt(i)) == ScriptClass.HANGUL) {
                        i += Character.charCount(fullText.codePointAt(i))
                    }
                    parts.add(WordPart(fullText.substring(start, i), start, true))
                }
                ScriptClass.KATAKANA -> {
                    while (i < fullText.length && classifyCodePoint(fullText.codePointAt(i)) == ScriptClass.KATAKANA) {
                        i += Character.charCount(fullText.codePointAt(i))
                    }
                    parts.add(WordPart(fullText.substring(start, i), start, true))
                }
                ScriptClass.HIRAGANA -> {
                    while (i < fullText.length && classifyCodePoint(fullText.codePointAt(i)) == ScriptClass.HIRAGANA) {
                        i += Character.charCount(fullText.codePointAt(i))
                    }
                    splitHiraganaRun(fullText.substring(start, i), start, parts)
                }
                ScriptClass.HAN -> {
                    while (i < fullText.length && classifyCodePoint(fullText.codePointAt(i)) == ScriptClass.HAN) {
                        i += Character.charCount(fullText.codePointAt(i))
                    }
                    val run = fullText.substring(start, i)
                    if (hasKana) {
                        // In Japanese text, Kanji runs (1-4 chars) are natural semantic anchors;
                        // only chunk unusually long runs > 5 chars.
                        chunkCjkRun(run, start, maxChunk = 4, splitParticles = false, out = parts)
                    } else {
                        chunkCjkRun(run, start, maxChunk = 3, splitParticles = true, out = parts)
                    }
                }
                ScriptClass.OTHER -> {
                    i += Character.charCount(cp)
                    val s = fullText.substring(start, i)
                    parts.add(WordPart(s, start, isWordLikeText(s)))
                }
            }
        }
        return parts
    }

    private fun splitLeadingTrailingSpace(token: String, baseOffset: Int, out: MutableList<WordPart>) {
        var i = 0
        while (i < token.length) {
            val isSp = Character.isWhitespace(token.codePointAt(i))
            val start = i
            while (i < token.length && Character.isWhitespace(token.codePointAt(i)) == isSp) {
                i += Character.charCount(token.codePointAt(i))
            }
            val sub = token.substring(start, i)
            out.add(WordPart(sub, baseOffset + start, !isSp && isWordLikeText(sub)))
        }
    }

    private fun splitHiraganaRun(run: String, baseOffset: Int, out: MutableList<WordPart>) {
        if (run.length <= 3) {
            out.add(WordPart(run, baseOffset, true))
            return
        }
        var cursor = 0
        var i = 0
        while (i < run.length) {
            val ch = run[i]
            if (ch in JA_PARTICLES && i > cursor && (i - cursor) >= 2 && i < run.length - 1) {
                out.add(WordPart(run.substring(cursor, i), baseOffset + cursor, true))
                out.add(WordPart(ch.toString(), baseOffset + i, true))
                cursor = i + 1
            } else if (i - cursor >= 4) {
                out.add(WordPart(run.substring(cursor, i), baseOffset + cursor, true))
                cursor = i
            }
            i++
        }
        if (cursor < run.length) {
            out.add(WordPart(run.substring(cursor), baseOffset + cursor, true))
        }
    }

    private fun chunkCjkRun(
        run: String,
        baseOffset: Int,
        maxChunk: Int,
        splitParticles: Boolean,
        out: MutableList<WordPart>,
    ) {
        val len = run.length
        if (len <= maxChunk) {
            out.add(WordPart(run, baseOffset, true))
            return
        }
        // First break around common Chinese function particles when surrounded by content.
        if (splitParticles) {
            val pieces = ArrayList<Pair<Int, String>>()
            var start = 0
            for (i in run.indices) {
                val ch = run[i]
                if (ch in ZH_PARTICLES && i > start && i < len - 1) {
                    pieces.add(start to run.substring(start, i))
                    pieces.add(i to ch.toString())
                    start = i + 1
                }
            }
            if (start < len) pieces.add(start to run.substring(start))
            if (pieces.size > 1) {
                for ((off, piece) in pieces) {
                    if (piece.length <= maxChunk + 1) {
                        out.add(WordPart(piece, baseOffset + off, true))
                    } else {
                        chunkEvenCjk(piece, baseOffset + off, out)
                    }
                }
                return
            }
        }
        chunkEvenCjk(run, baseOffset, out)
    }

    /** Splits a long Han clause into varied 2-3 char poetic blocks (avoiding dangling 1-char tails). */
    private fun chunkEvenCjk(run: String, baseOffset: Int, out: MutableList<WordPart>) {
        var pos = 0
        val n = run.length
        while (pos < n) {
            val rem = n - pos
            val take = when {
                rem <= 3 -> rem
                rem == 4 -> 2
                rem == 5 -> 2
                rem == 6 -> if (pos == 0) 2 else 2
                rem == 7 -> 2
                else -> if ((pos / 2) % 2 == 0) 3 else 2
            }
            out.add(WordPart(run.substring(pos, pos + take), baseOffset + pos, true))
            pos += take
        }
    }

    private fun containsHan(text: String): Boolean =
        text.any { it in '\u4E00'..'\u9FFF' || it in '\u3400'..'\u4DBF' }

    /** Builds parser-derived per-grapheme timing across a lyric line. */
    private fun buildLineGraphemeTimeline(
        fullText: String,
        startTime: Double,
        endTime: Double,
        sourceLine: LyricLine?,
    ): List<SonnetGraphemeTiming> {
        val graphemes = splitGraphemes(fullText)
        if (graphemes.isEmpty()) return emptyList()

        if (sourceLine != null && sourceLine.words.isNotEmpty()) {
            val wordTimings = ArrayList<SonnetGraphemeTiming>(graphemes.size)
            val reconstructed = StringBuilder(fullText.length)
            for ((wordIdx, word) in sourceLine.words.withIndex()) {
                val wText = word.text
                if (wText.isEmpty()) continue
                reconstructed.append(wText)
                val wGraphemes = splitGraphemes(wText)
                if (wGraphemes.isEmpty()) continue
                val ws = word.startMs / 1000.0
                val we = max(ws, word.endMs / 1000.0)
                val unit = (we - ws) / wGraphemes.size
                for (gi in wGraphemes.indices) {
                    val gs = ws + unit * gi
                    val ge = if (gi == wGraphemes.lastIndex) we else ws + unit * (gi + 1)
                    wordTimings.add(SonnetGraphemeTiming(wGraphemes[gi], gs, ge, wordIdx))
                }
            }
            if (reconstructed.toString() == fullText && wordTimings.size == graphemes.size) {
                return wordTimings
            }
        }

        val duration = max(endTime - startTime, 0.0)
        val unit = duration / graphemes.size
        return List(graphemes.size) { i ->
            SonnetGraphemeTiming(
                char = graphemes[i],
                startTime = startTime + unit * i,
                endTime = if (i == graphemes.lastIndex) endTime else startTime + unit * (i + 1),
                wordIndex = -1,
            )
        }
    }

    /** Produces lossless semantic segments with sticky non-whitespace punctuation. */
    fun buildSemanticSegments(
        fullText: String,
        startTime: Double,
        endTime: Double,
        sourceLine: LyricLine?,
    ): List<SonnetSemanticSegment> {
        if (fullText.isEmpty()) return emptyList()
        val timeline = buildLineGraphemeTimeline(fullText, startTime, endTime, sourceLine)
        val gStarts = IntArray(timeline.size)
        val gEnds = IntArray(timeline.size)
        var cursor = 0
        for (i in timeline.indices) {
            gStarts[i] = cursor
            cursor += timeline[i].char.length
            gEnds[i] = cursor
        }

        val parts = segmentWords(fullText, sourceLine)
        val rawSegments = ArrayList<MutableSegment>(parts.size)
        for (idx in parts.indices) {
            val part = parts[idx]
            val startOff = part.index
            val endOff = if (idx + 1 < parts.size) parts[idx + 1].index else fullText.length
            val text = fullText.substring(startOff, endOff)
            val segGraphemes = ArrayList<SonnetGraphemeTiming>()
            val wordSet = LinkedHashSet<Int>()
            for (gi in timeline.indices) {
                if (gEnds[gi] > startOff && gStarts[gi] < endOff) {
                    val item = timeline[gi]
                    segGraphemes.add(item)
                    if (item.wordIndex >= 0) wordSet.add(item.wordIndex)
                }
            }
            val sTime = segGraphemes.firstOrNull()?.startTime ?: startTime
            val eTime = segGraphemes.lastOrNull()?.endTime ?: endTime
            rawSegments.add(
                MutableSegment(
                    text = text,
                    startOffset = startOff,
                    endOffset = endOff,
                    startTime = sTime,
                    endTime = eTime,
                    wordSet = wordSet,
                    graphemes = segGraphemes,
                    isWordLike = part.isWordLike,
                )
            )
        }

        val sticky = ArrayList<MutableSegment>(rawSegments.size)
        for (seg in rawSegments) {
            val prev = sticky.lastOrNull()
            if (prev != null && !seg.isWordLike && seg.text.isNotBlank()) {
                prev.text += seg.text
                prev.endOffset = seg.endOffset
                prev.endTime = max(prev.endTime, seg.endTime)
                prev.graphemes.addAll(seg.graphemes)
                prev.wordSet.addAll(seg.wordSet)
            } else {
                sticky.add(seg)
            }
        }

        return sticky.map { s ->
            SonnetSemanticSegment(
                text = s.text,
                startOffset = s.startOffset,
                endOffset = s.endOffset,
                startTime = s.startTime,
                endTime = s.endTime,
                wordIndices = s.wordSet.toIntArray(),
                graphemes = s.graphemes,
                isWordLike = s.isWordLike,
            )
        }
    }

    private class MutableSegment(
        var text: String,
        val startOffset: Int,
        var endOffset: Int,
        val startTime: Double,
        var endTime: Double,
        val wordSet: LinkedHashSet<Int>,
        val graphemes: ArrayList<SonnetGraphemeTiming>,
        val isWordLike: Boolean,
    )

    /** Matches `getLineRenderEndTime` from `utils/lyrics/renderHints.ts`. */
    fun computeRenderEndTime(line: LyricLine): Double {
        val start = line.timeMs / 1000.0
        val end = max(start, line.endMs / 1000.0)
        val rawDuration = max(end - start, 0.0)
        val lastWordEnd = line.words.lastOrNull()?.endMs?.div(1000.0) ?: end

        if (rawDuration < MICRO_LINE_DURATION_THRESHOLD) {
            return max(end, start + MICRO_LINE_RENDER_FLOOR)
        }
        val isFast = rawDuration < SHORT_LINE_DURATION_THRESHOLD
        val enterDur = if (isFast) {
            SonnetMotion.clamp(rawDuration * 0.45, 0.045, 0.06)
        } else {
            min(0.42, max(0.22, max(rawDuration, 0.12) * 0.34))
        }
        val exitDur = if (isFast) {
            SonnetMotion.clamp(rawDuration * 0.22, 0.03, 0.04)
        } else {
            min(0.32, max(0.18, max(rawDuration, 0.12) * 0.18))
        }
        val linePassHold = if (isFast) 0.03 else 0.06
        val linePassStart = max(lastWordEnd, start) + linePassHold
        val exitStart = if (isFast) {
            max(start + enterDur + 0.01, max(linePassStart, end - exitDur))
        } else {
            max(linePassStart, end - exitDur)
        }
        return max(end, exitStart + exitDur)
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.5
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) * 0.5 else sorted[mid]
    }

    private data class InputEntry(
        val sourceLine: LyricLine?,
        val fullText: String,
        val translation: String,
        val startTime: Double,
        val endTime: Double,
        val rawRenderEndTime: Double,
        val isInstrumental: Boolean,
    )

    private data class ParagraphDraft(
        val lines: List<SonnetCompiledLine>,
        val boundary: SonnetParagraphBoundary,
    )

    private fun splitOversizedDraft(draft: ParagraphDraft): List<ParagraphDraft> {
        val output = ArrayList<ParagraphDraft>()
        var remaining = draft.lines
        var boundary = draft.boundary
        var guard = 0
        while (remaining.size > 6 ||
            (remaining.size > 1 && (remaining.last().renderEndTime - remaining.first().startTime) > 18.0)
        ) {
            if (guard++ > 1000) break
            var bestIdx = -1
            var bestGap = Double.NEGATIVE_INFINITY
            for (idx in 2 until remaining.size - 1) {
                val gap = remaining[idx].startTime - remaining[idx - 1].renderEndTime
                if (!gap.isNaN() && gap > bestGap) {
                    bestGap = gap
                    bestIdx = idx
                }
            }
            val splitIndex = max(1, if (bestIdx >= 0) bestIdx else min(4, remaining.size - 1))
            val head = remaining.subList(0, splitIndex)
            output.add(ParagraphDraft(head, boundary))
            remaining = remaining.subList(splitIndex, remaining.size)
            boundary = if (head.size >= 6) SonnetParagraphBoundary.LINE_CAP else SonnetParagraphBoundary.DURATION_CAP
        }
        output.add(ParagraphDraft(remaining, boundary))
        return output
    }

    private fun classifyParagraph(
        lines: List<SonnetCompiledLine>,
        index: Int,
        total: Int,
    ): SonnetParagraphKind {
        if (lines.all { it.isInstrumental }) return SonnetParagraphKind.BREAK
        if (lines.any { it.isChorus || CHORUS_HINT.containsMatchIn(it.fullText) }) return SonnetParagraphKind.CHORUS
        if (lines.any { BREAK_HINT.containsMatchIn(it.fullText) }) return SonnetParagraphKind.BREAK
        if (index == total - 1) return SonnetParagraphKind.OUTRO
        val duration = lines.last().renderEndTime - lines.first().startTime
        val segCount = lines.sumOf { line -> line.segments.count { it.isWordLike } }
        val punctCount = lines.sumOf { line -> EMPHASIS_PUNCT.findAll(line.fullText).count() }
        if (duration <= 3.5 || segCount <= 3) return SonnetParagraphKind.BREATH
        if (punctCount >= 2 || segCount / max(duration, 1.0) > 2.5) return SonnetParagraphKind.LIFT
        return SonnetParagraphKind.VERSE
    }

    private fun <T> chooseWithoutRepeat(choices: List<T>, seed: String, previous: T?): T {
        val start = SonnetRandom.posMod(SonnetRandom.hashSeed(seed), choices.size)
        for (offset in choices.indices) {
            val candidate = choices[(start + offset) % choices.size]
            if (candidate != previous) return candidate
        }
        return choices[start]
    }

    private fun buildCues(lines: List<SonnetCompiledLine>): List<SonnetAnimationCue> {
        val segments = lines.flatMap { it.segments }.filter { it.text.isNotEmpty() }
        return List(segments.size) { idx ->
            val seg = segments[idx]
            SonnetAnimationCue(
                at = seg.startTime,
                duration = max(0.08, seg.endTime - seg.startTime),
                kind = if (idx == segments.lastIndex) "accent" else "enter",
                segmentStart = idx,
                segmentEnd = idx + 1,
            )
        }
    }

    private fun groupShotLines(lines: List<SonnetCompiledLine>): List<List<SonnetCompiledLine>> {
        val groups = ArrayList<List<SonnetCompiledLine>>()
        var current = ArrayList<SonnetCompiledLine>()
        var groupStart = 0.0
        for (line in lines) {
            if (current.isEmpty()) {
                current.add(line)
                groupStart = line.startTime
            } else {
                val durationSoFar = line.renderEndTime - groupStart
                // Keep instrumental staff lines in their own dedicated shot so they never mix with text lines.
                if (current.size < 4 && durationSoFar <= 6.0 && current[0].isInstrumental == line.isInstrumental) {
                    current.add(line)
                } else {
                    groups.add(current)
                    current = ArrayList()
                    current.add(line)
                    groupStart = line.startTime
                }
            }
        }
        if (current.isNotEmpty()) groups.add(current)
        return groups
    }

    private fun buildShots(
        lines: List<SonnetCompiledLine>,
        kind: SonnetParagraphKind,
        paragraphIndex: Int,
        seed: String,
        previousKind: SonnetShotKind?,
    ): List<SonnetShot> {
        var lastKind = previousKind
        return groupShotLines(lines).mapIndexed { shotIndex, group ->
            val signature = group.joinToString("|") { it.fullText }
            var shotKind = if (group.all { it.isInstrumental }) {
                SonnetShotKind.QUIET_TABLEAU
            } else {
                chooseWithoutRepeat(SHOT_KINDS, "$seed:$paragraphIndex:$shotIndex:$signature", lastKind)
            }
            val wordCount = group.sumOf { line -> line.segments.count { it.isWordLike } }
            if (kind == SonnetParagraphKind.BREATH && shotIndex == 0 && wordCount <= 2) {
                shotKind = SonnetShotKind.QUIET_TABLEAU
            }
            if (kind == SonnetParagraphKind.CHORUS && shotKind == SonnetShotKind.QUIET_TABLEAU) {
                shotKind = SonnetShotKind.TYPE_IMPACT
            }
            lastKind = shotKind
            val rnd = SonnetRandom.hashSeed("$seed:$paragraphIndex:$shotIndex:camera")
            val zoomRandom = ((rnd ushr 16) and 255L) / 255.0
            val zoomBase = when (shotKind) {
                SonnetShotKind.POSTER_BLOCKS -> 1.02
                SonnetShotKind.QUIET_TABLEAU -> 1.12
                else -> 1.22
            }
            val zoomSpan = when (shotKind) {
                SonnetShotKind.POSTER_BLOCKS -> 0.16
                SonnetShotKind.QUIET_TABLEAU -> 0.20
                else -> 0.26
            }
            SonnetShot(
                id = "p$paragraphIndex-s$shotIndex",
                kind = shotKind,
                startTime = group.first().startTime,
                endTime = group.last().renderEndTime,
                lineIndices = IntArray(group.size) { group[it].sourceIndex },
                cues = buildCues(group),
                camera = SonnetShotCamera(
                    x = ((rnd and 255L) / 255.0 - 0.5) * 0.18,
                    y = (((rnd ushr 8) and 255L) / 255.0 - 0.5) * 0.14,
                    zoom = zoomBase + zoomRandom * zoomSpan,
                    rotation = (((rnd ushr 24) and 255L) / 255.0 - 0.5) * 0.08,
                ),
            )
        }
    }

    /**
     * Compiles [rawLines] into a deterministic [SonnetProgram]. Also synthesizes virtual `♪`
     * instrumental interlude lines during long silent gaps so the animated La Folia staff renders.
     */
    fun compile(rawLines: List<LyricLine>, seed: String = "sonnet"): SonnetProgram {
        if (rawLines.isEmpty()) {
            return SonnetProgram(seed = seed, paragraphGapThreshold = 1.5, paragraphs = emptyList())
        }

        val entries = ArrayList<InputEntry>(rawLines.size + 4)
        for (raw in rawLines) {
            val trimmed = raw.text.trim()
            if (trimmed.isEmpty()) continue
            val isInst = INSTRUMENTAL_TEXT.matches(trimmed)
            val start = raw.timeMs / 1000.0
            val end = max(start, raw.endMs / 1000.0)
            val renderEnd = computeRenderEndTime(raw)

            // Inject virtual instrumental staff entry if there is a long musical gap between lines.
            val prev = entries.lastOrNull()
            if (prev != null && !prev.isInstrumental && !isInst) {
                val gap = start - prev.endTime
                if (gap >= INSTRUMENTAL_GAP_MIN_SEC) {
                    val instStart = prev.endTime + 1.1
                    val instEnd = start - 0.55
                    if (instEnd - instStart >= 3.2) {
                        entries.add(
                            InputEntry(
                                sourceLine = null,
                                fullText = "♪",
                                translation = "",
                                startTime = instStart,
                                endTime = instEnd,
                                rawRenderEndTime = instEnd,
                                isInstrumental = true,
                            )
                        )
                    }
                }
            }

            entries.add(
                InputEntry(
                    sourceLine = raw,
                    fullText = if (isInst) "♪" else trimmed,
                    translation = if (isInst) "" else raw.translation.trim(),
                    startTime = start,
                    endTime = end,
                    rawRenderEndTime = renderEnd,
                    isInstrumental = isInst,
                )
            )
        }

        if (entries.isEmpty()) {
            return SonnetProgram(seed = seed, paragraphGapThreshold = 1.5, paragraphs = emptyList())
        }

        // Detect repeated lyric texts as lightweight chorus heuristic (matching dynamic energy).
        val textCounts = HashMap<String, Int>()
        for (e in entries) {
            if (!e.isInstrumental && e.fullText.length >= 4) {
                textCounts[e.fullText] = (textCounts[e.fullText] ?: 0) + 1
            }
        }

        val gaps = ArrayList<Double>(entries.size)
        for (i in 1 until entries.size) {
            val g = entries[i].startTime - min(entries[i - 1].rawRenderEndTime, entries[i].startTime)
            if (g > 0.0) gaps.add(g)
        }
        val gapThreshold = SonnetMotion.clamp(median(gaps) * 2.5, 1.25, 3.5)

        val compiled = List(entries.size) { idx ->
            val e = entries[idx]
            val nextStart = entries.getOrNull(idx + 1)?.startTime ?: Double.POSITIVE_INFINITY
            val clampedRenderEnd = max(e.startTime, min(e.rawRenderEndTime, nextStart))
            val isChorus = !e.isInstrumental && (textCounts[e.fullText] ?: 0) >= 2
            SonnetCompiledLine(
                sourceIndex = idx,
                sourceLine = e.sourceLine,
                fullText = e.fullText,
                translation = e.translation,
                startTime = e.startTime,
                endTime = e.endTime,
                renderEndTime = clampedRenderEnd,
                isChorus = isChorus,
                isInstrumental = e.isInstrumental,
                segments = buildSemanticSegments(e.fullText, e.startTime, e.endTime, e.sourceLine),
            )
        }

        val drafts = ArrayList<ParagraphDraft>()
        var currentLines = ArrayList<SonnetCompiledLine>()
        var currentBoundary = SonnetParagraphBoundary.SONG_START
        for (i in compiled.indices) {
            val line = compiled[i]
            val prev = compiled.getOrNull(i - 1)
            val gap = if (prev != null) line.startTime - prev.renderEndTime else 0.0
            val boundary = when {
                prev != null && prev.isInstrumental != line.isInstrumental -> SonnetParagraphBoundary.METADATA
                prev != null && gap >= gapThreshold -> SonnetParagraphBoundary.TIME_GAP
                else -> null
            }
            if (boundary != null && currentLines.isNotEmpty()) {
                drafts.addAll(splitOversizedDraft(ParagraphDraft(currentLines, currentBoundary)))
                currentLines = ArrayList()
                currentBoundary = boundary
            }
            currentLines.add(line)
        }
        if (currentLines.isNotEmpty()) {
            drafts.addAll(splitOversizedDraft(ParagraphDraft(currentLines, currentBoundary)))
        }

        var prevShot: SonnetShotKind? = null
        var prevTransition: SonnetTransitionKind? = null
        val paragraphs = drafts.mapIndexed { index, draft ->
            val pKind = classifyParagraph(draft.lines, index, drafts.size)
            val shots = buildShots(draft.lines, pKind, index, seed, prevShot)
            prevShot = shots.lastOrNull()?.kind ?: prevShot
            val next = drafts.getOrNull(index + 1)
            val endTime = draft.lines.last().renderEndTime
            val gap = if (next != null) next.lines.first().startTime - endTime else 0.0
            val transitionKind = if (next != null) {
                chooseWithoutRepeat(TRANSITION_KINDS, "$seed:$index:transition", prevTransition)
            } else {
                null
            }
            if (transitionKind != null) prevTransition = transitionKind
            val transitionDuration = if (next != null) {
                min(0.3, max(0.16, if (gap > 0.0) gap * 0.5 else 0.2))
            } else {
                0.0
            }
            val transitionEndTime = next?.lines?.first()?.startTime ?: endTime
            SonnetParagraph(
                id = "sonnet-p$index",
                kind = pKind,
                boundary = draft.boundary,
                startTime = draft.lines.first().startTime,
                endTime = endTime,
                lines = draft.lines,
                shots = shots,
                transitionOut = transitionKind?.let { tk ->
                    SonnetTransition(
                        kind = tk,
                        startTime = max(draft.lines.first().startTime, transitionEndTime - transitionDuration),
                        endTime = transitionEndTime,
                    )
                },
            )
        }

        return SonnetProgram(
            version = 1,
            seed = seed,
            paragraphGapThreshold = gapThreshold,
            paragraphs = paragraphs,
        )
    }

    fun findParagraphIndexAtTime(program: SonnetProgram, time: Double): Int {
        for (i in program.paragraphs.indices.reversed()) {
            if (time >= program.paragraphs[i].startTime) return i
        }
        return 0
    }

    fun findActiveShotIndex(shots: List<SonnetShot>, time: Double): Int {
        for (i in shots.indices.reversed()) {
            if (time >= shots[i].startTime) return i
        }
        return 0
    }

    fun resolveSceneTransitionFrame(
        program: SonnetProgram,
        paragraph: SonnetParagraph,
        paragraphIndex: Int,
        shotTimeline: List<SonnetShot>,
        visibleShotIndex: Int,
        time: Double,
        transitionsEnabled: Boolean,
    ): SonnetSceneTransitionFrame {
        val transitionSeed = SonnetRandom.hashSeed("${program.seed}:${paragraph.id}:transition-frame")
        val previousTransition = if (paragraphIndex > 0) program.paragraphs[paragraphIndex - 1].transitionOut else null
        val enterDuration = if (previousTransition != null) {
            max(0.16, min(0.3, previousTransition.endTime - previousTransition.startTime))
        } else {
            0.0
        }
        val entering = transitionsEnabled &&
            previousTransition != null &&
            time >= paragraph.startTime &&
            time <= paragraph.startTime + enterDuration

        val paragraphFrame = if (entering) {
            SonnetMotion.resolveEnterTransitionFrame(
                previousTransition!!.kind,
                time - paragraph.startTime,
                enterDuration,
                enabled = true,
                seed = transitionSeed,
            )
        } else {
            SonnetMotion.resolveExitTransitionFrame(paragraph, time, transitionsEnabled, transitionSeed)
        }

        val shotFrame = SonnetMotion.resolveShotTransitionFrame(
            shotTimeline,
            visibleShotIndex,
            time,
            transitionsEnabled,
            transitionSeed,
        )
        return if (shotFrame !== SonnetMotion.IDLE_TRANSITION_FRAME) shotFrame else paragraphFrame
    }
}
