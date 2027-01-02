/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Exact 1:1 port of Sonnet's typography role selection, poster-blocks zone flow,
 * all 7 kinetic-typography shot templates (and every sub-variant), giant decorative
 * background echoes, and per-grapheme entrance placement.
 */
object SonnetTypography {

    private const val SEMI_HERO_MIN_GAP = 2
    private const val SEMI_HERO_MIN_VISIBLE_LENGTH = 2
    private const val SEMI_HERO_MIN_LINE_WORDS = 4
    private const val SEMI_HERO_SCORE_RATIO = 0.35
    private const val SEMI_HERO_MULTI_WORD_COUNT = 9

    private val SCALE_LADDER = doubleArrayOf(1.0, 0.92, 0.84, 0.76, 0.68, 0.60, 0.52)

    fun isEmphasisRole(role: SonnetSegmentRole): Boolean =
        role == SonnetSegmentRole.HERO || role == SonnetSegmentRole.SEMI_HERO

    fun isLayoutSegment(segment: SonnetSemanticSegment): Boolean =
        segment.text.trim().isNotEmpty()

    private fun isCjkText(text: String): Boolean = text.any { ch ->
        ch in '\u4E00'..'\u9FFF' || ch in '\u3040'..'\u30FF' || ch in '\uAC00'..'\uD7AF'
    }

    private fun shouldRotateNonCjkSegment(segment: SonnetSemanticSegment, vertical: Boolean): Boolean =
        vertical &&
            segment.graphemes.count { it.char.trim().isNotEmpty() } > 1 &&
            !isCjkText(segment.text)

    private fun verticalText(segment: SonnetSemanticSegment): String =
        if (segment.graphemes.isNotEmpty()) {
            segment.graphemes.joinToString("\n") { it.char }
        } else {
            SonnetProgramCompiler.splitGraphemes(segment.text).joinToString("\n")
        }

    fun visibleSegmentLength(segment: SonnetSemanticSegment): Int =
        segment.graphemes.count { it.char.trim().isNotEmpty() }

    fun scoreHeroSegment(segment: SonnetSemanticSegment): Double {
        val lengthScore = min(visibleSegmentLength(segment), 8) * 14.0
        val durationScore = min(2.5, max(0.0, segment.endTime - segment.startTime)) * 18.0
        return lengthScore + durationScore
    }

    fun findHeroSegmentIndex(segments: List<SonnetSemanticSegment>): Int {
        var bestIndex = segments.indexOfFirst { it.isWordLike }
        var bestScore = Double.NEGATIVE_INFINITY
        for (i in segments.indices) {
            val seg = segments[i]
            if (!seg.isWordLike || visibleSegmentLength(seg) == 0) continue
            val score = scoreHeroSegment(seg)
            if (score > bestScore) {
                bestScore = score
                bestIndex = i
            }
        }
        return max(0, bestIndex)
    }

    fun findSemiHeroSegmentIndices(segments: List<SonnetSemanticSegment>, heroIndex: Int): List<Int> {
        val hero = segments.getOrNull(heroIndex) ?: return emptyList()
        val wordLikeCount = segments.count { it.isWordLike && visibleSegmentLength(it) > 0 }
        if (wordLikeCount < SEMI_HERO_MIN_LINE_WORDS) return emptyList()

        val threshold = scoreHeroSegment(hero) * SEMI_HERO_SCORE_RATIO
        val candidates = ArrayList<Int>()
        for (i in segments.indices) {
            val seg = segments[i]
            if (i != heroIndex &&
                seg.isWordLike &&
                visibleSegmentLength(seg) >= SEMI_HERO_MIN_VISIBLE_LENGTH &&
                abs(i - heroIndex) >= SEMI_HERO_MIN_GAP &&
                scoreHeroSegment(seg) >= threshold
            ) {
                candidates.add(i)
            }
        }
        if (candidates.isEmpty()) return emptyList()

        fun bestOf(list: List<Int>): Int? {
            var best: Int? = null
            var bestScore = Double.NEGATIVE_INFINITY
            for (idx in list) {
                val sc = scoreHeroSegment(segments[idx])
                if (sc > bestScore) {
                    bestScore = sc
                    best = idx
                }
            }
            return best
        }

        val heroLeansEarly = heroIndex <= (segments.size - 1) / 2.0
        val primarySide = candidates.filter { if (heroLeansEarly) it > heroIndex else it < heroIndex }
        val secondarySide = candidates.filter { if (heroLeansEarly) it < heroIndex else it > heroIndex }

        val picks = ArrayList<Int>(2)
        val primary = bestOf(primarySide) ?: bestOf(secondarySide)
        if (primary != null) picks.add(primary)
        if (wordLikeCount >= SEMI_HERO_MULTI_WORD_COUNT && primary != null) {
            val secondary = bestOf(secondarySide.filter { abs(it - primary) >= SEMI_HERO_MIN_GAP })
            if (secondary != null) picks.add(secondary)
        }
        picks.sort()
        return picks
    }

    private class LayoutBox(
        val index: Int,
        var isHero: Boolean,
        val isSemiHero: Boolean,
        var displayText: String,
        val verticalDisplayText: String?,
        val verticalMeasuredWidth: Double?,
        val verticalMeasuredHeight: Double?,
        val verticalFontScale: Double?,
        var fontScale: Double,
        var vertical: Boolean,
        var layoutDirection: SonnetLayoutDirection,
        var rotation: Double,
        var measuredWidth: Double,
        var measuredHeight: Double,
        val timingPhase: Double,
        var roleOverride: SonnetSegmentRole? = null,
        var x: Double = 0.0,
        var y: Double = 0.0,
        var enterX: Double = 0.0,
        var enterY: Double = 0.0,
    ) {
        fun copyForDecoration(
            fontScale: Double,
            x: Double,
            y: Double,
            rotation: Double,
            enterX: Double,
            enterY: Double,
        ) = LayoutBox(
            index = index,
            isHero = false,
            isSemiHero = false,
            displayText = displayText.replace("\n", ""),
            verticalDisplayText = null,
            verticalMeasuredWidth = null,
            verticalMeasuredHeight = null,
            verticalFontScale = null,
            fontScale = fontScale,
            vertical = false,
            layoutDirection = layoutDirection,
            rotation = rotation,
            measuredWidth = measuredWidth,
            measuredHeight = measuredHeight,
            timingPhase = timingPhase,
            roleOverride = SonnetSegmentRole.DECORATION,
            x = x,
            y = y,
            enterX = enterX,
            enterY = enterY,
        )
    }

    /**
     * Resolves exact box placements for a single shot's grouped lines.
     * `measureText(text, fontSize, isHeavy)` returns width in logical canvas pixels.
     */
    fun resolveLayout(
        lines: List<List<SonnetSemanticSegment>>,
        shotKind: SonnetShotKind,
        width: Double,
        height: Double,
        baseFontSize: Double,
        measureText: (text: String, fontSize: Double, isHeavy: Boolean) -> Double,
    ): List<SonnetTypographyPlacement> {
        val segments = lines.flatten()
        if (segments.isEmpty()) return emptyList()

        val heroIndices = HashSet<Int>()
        val semiHeroIndices = HashSet<Int>()
        var offset = 0
        for (lineSegs in lines) {
            if (lineSegs.isEmpty()) continue
            val localHero = findHeroSegmentIndex(lineSegs)
            heroIndices.add(offset + localHero)
            for (sh in findSemiHeroSegmentIndices(lineSegs, localHero)) {
                semiHeroIndices.add(offset + sh)
            }
            offset += lineSegs.size
        }

        val heroIndex = findHeroSegmentIndex(segments)
        val midpoints = DoubleArray(segments.size) { (segments[it].startTime + segments[it].endTime) * 0.5 }
        val timelineStart = midpoints.minOrNull() ?: 0.0
        val timelineEnd = midpoints.maxOrNull() ?: 0.0
        val timelineDuration = timelineEnd - timelineStart
        val phases = DoubleArray(segments.size) { i ->
            if (timelineDuration > 0.001) {
                (midpoints[i] - timelineStart) / timelineDuration
            } else {
                i.toDouble() / max(1, segments.size - 1).toDouble()
            }
        }

        val layoutVariantSeed = segments.sumOf { max(1, it.text.trim().length) } + segments.size
        val posterLayoutSeed = SonnetRandom.hashSeed(segments.joinToString("\u241f") { it.text })
        var editorialVariant = layoutVariantSeed % 5
        val ribbonVariant = layoutVariantSeed % 3
        val tableauVariant = layoutVariantSeed % 4
        val collageVariant = layoutVariantSeed % 3

        var secondaryHeroIndex = -1
        if (editorialVariant == 3 && segments.size > 2) {
            var bestScore = Double.NEGATIVE_INFINITY
            for (i in segments.indices) {
                val seg = segments[i]
                if (i == heroIndex || !seg.isWordLike || visibleSegmentLength(seg) == 0) continue
                val distBonus = if (abs(i - heroIndex) > 1) 50.0 else 0.0
                val sc = scoreHeroSegment(seg) + distBonus
                if (sc > bestScore) {
                    bestScore = sc
                    secondaryHeroIndex = i
                }
            }
            if (secondaryHeroIndex == -1) editorialVariant = 0
        } else if (editorialVariant == 3) {
            editorialVariant = 0
        } else if (editorialVariant == 4 && segments.size < 2) {
            editorialVariant = 2
        }

        val maxW = width * 0.82
        val maxH = height * 0.82

        val boxes = ArrayList<LayoutBox>(segments.size + 4)
        for (i in segments.indices) {
            val seg = segments[i]
            val isHero = (i in heroIndices) ||
                (i == secondaryHeroIndex && shotKind == SonnetShotKind.EDITORIAL_COLUMN && editorialVariant == 3)
            val isSemiHero = (i in semiHeroIndices) && !isHero
            val isEmphasized = isHero || isSemiHero

            var heroScale = 1.0
            var supportScale = 1.0
            var vertical = false
            var rotation = 0.0

            when (shotKind) {
                SonnetShotKind.EDITORIAL_COLUMN -> when (editorialVariant) {
                    3 -> {
                        heroScale = 3.8
                        supportScale = 1.3
                        vertical = false
                    }
                    4 -> {
                        heroScale = 4.2
                        supportScale = 1.25
                        vertical = isEmphasized
                    }
                    else -> {
                        heroScale = if (editorialVariant == 2) 3.2 else 4.0
                        supportScale = 1.2
                        vertical = isEmphasized && editorialVariant != 2
                    }
                }
                SonnetShotKind.TYPE_IMPACT -> {
                    heroScale = 5.5
                    supportScale = 1.5
                }
                SonnetShotKind.FRAGMENT_COLLAGE -> {
                    heroScale = 3.2
                    supportScale = 1.35
                    vertical = isSemiHero || (i % 4 == 0)
                }
                SonnetShotKind.TRACKING_RIBBON -> {
                    heroScale = 3.5
                    supportScale = 1.5
                }
                SonnetShotKind.MASK_REVEAL -> {
                    heroScale = 4.5
                    supportScale = 1.6
                    vertical = isEmphasized
                }
                SonnetShotKind.POSTER_BLOCKS -> {
                    heroScale = 4.4
                    supportScale = 1.15
                }
                SonnetShotKind.QUIET_TABLEAU -> {
                    heroScale = 3.0
                    supportScale = 1.15
                    vertical = isEmphasized && (tableauVariant == 0 || tableauVariant == 1)
                }
            }

            var fontScale = when {
                isHero -> heroScale
                isSemiHero -> max(supportScale * 1.35, heroScale * 0.72)
                else -> supportScale
            }

            val rotatesNonCjk = shouldRotateNonCjkSegment(seg, vertical)
            if (rotatesNonCjk) {
                vertical = false
                rotation += PI / 2.0
            }

            val displayText = if (vertical) verticalText(seg) else seg.text
            var targetFontSize = baseFontSize * fontScale

            val horizontalAdvance = if (rotatesNonCjk) {
                seg.graphemes.sumOf { item ->
                    if (item.char.trim().isNotEmpty()) {
                        max(targetFontSize * 0.2, measureText(item.char, targetFontSize, isEmphasized))
                    } else {
                        0.0
                    }
                }
            } else {
                measureText(displayText, targetFontSize, isEmphasized)
            }

            var measuredW = if (rotatesNonCjk) targetFontSize * 1.2 else horizontalAdvance
            var measuredH = if (rotatesNonCjk) horizontalAdvance else targetFontSize * 1.2

            if (vertical) {
                val colChars = if (seg.graphemes.isNotEmpty()) {
                    seg.graphemes.map { it.char }
                } else {
                    SonnetProgramCompiler.splitGraphemes(seg.text)
                }
                var maxAdv = 0.0
                for (ch in colChars) {
                    if (ch.trim().isNotEmpty()) {
                        maxAdv = max(maxAdv, max(targetFontSize * 0.2, measureText(ch, targetFontSize, isEmphasized)))
                    }
                }
                measuredW = if (maxAdv > 0.0) maxAdv else targetFontSize
                measuredH = max(1, colChars.size) * targetFontSize * 0.9
            }

            // Instrumental staff placeholder reserves centered horizontal space.
            if (seg.text == "♪") {
                measuredW = max(300.0, width * 0.6)
                measuredH = baseFontSize * 1.6
                vertical = false
                rotation = 0.0
            }

            var fitScale = 1.0
            if (measuredW > maxW && measuredW > 0.0) fitScale = min(fitScale, maxW / measuredW)
            if (measuredH > maxH && measuredH > 0.0) fitScale = min(fitScale, maxH / measuredH)
            if (fitScale < 1.0) {
                targetFontSize *= fitScale
                fontScale *= fitScale
                measuredW *= fitScale
                measuredH *= fitScale
            }

            var posterVertText: String? = null
            var posterVertW: Double? = null
            var posterVertH: Double? = null
            var posterVertScale: Double? = null
            if (shotKind == SonnetShotKind.POSTER_BLOCKS && isCjkText(seg.text)) {
                val colChars = if (seg.graphemes.isNotEmpty()) {
                    seg.graphemes.map { it.char }
                } else {
                    SonnetProgramCompiler.splitGraphemes(seg.text)
                }
                var maxAdv = 0.0
                for (ch in colChars) {
                    if (ch.trim().isNotEmpty()) {
                        maxAdv = max(maxAdv, max(targetFontSize * 0.2, measureText(ch, targetFontSize, isEmphasized)))
                    }
                }
                var cw = if (maxAdv > 0.0) maxAdv else targetFontSize
                var ch = max(1, colChars.size) * targetFontSize * 0.9
                val vf = min(1.0, min(maxW / max(1.0, cw), maxH / max(1.0, ch)))
                cw *= vf
                ch *= vf
                posterVertText = verticalText(seg)
                posterVertW = cw
                posterVertH = ch
                posterVertScale = fontScale * vf
            }

            boxes.add(
                LayoutBox(
                    index = i,
                    isHero = isHero,
                    isSemiHero = isSemiHero,
                    displayText = displayText,
                    verticalDisplayText = posterVertText,
                    verticalMeasuredWidth = posterVertW,
                    verticalMeasuredHeight = posterVertH,
                    verticalFontScale = posterVertScale,
                    fontScale = fontScale,
                    vertical = vertical,
                    layoutDirection = SonnetLayoutDirection.HORIZONTAL,
                    rotation = rotation,
                    measuredWidth = max(1.0, measuredW),
                    measuredHeight = max(1.0, measuredH),
                    timingPhase = phases[i],
                )
            )
        }

        val heroBox = boxes.getOrNull(heroIndex)
        if (heroBox != null) {
            if (shotKind == SonnetShotKind.POSTER_BLOCKS) {
                layoutPosterBlocks(boxes, width, height, baseFontSize, posterLayoutSeed)
            } else {
                val flowGap = SonnetMotion.clamp(baseFontSize * 0.35, 16.0, 40.0)
                val stackGap = max(24.0, flowGap * 1.35)
                when (shotKind) {
                    SonnetShotKind.QUIET_TABLEAU -> layoutQuietTableau(boxes, heroIndex, width, height, stackGap, tableauVariant)
                    SonnetShotKind.TRACKING_RIBBON -> layoutTrackingRibbon(boxes, heroIndex, width, height, flowGap, ribbonVariant)
                    SonnetShotKind.EDITORIAL_COLUMN -> layoutEditorialColumn(boxes, heroIndex, width, height, flowGap, stackGap, editorialVariant, secondaryHeroIndex)
                    SonnetShotKind.FRAGMENT_COLLAGE -> layoutFragmentCollage(boxes, heroIndex, width, height, flowGap, stackGap, collageVariant)
                    else -> layoutCrossStack(boxes, heroIndex, width, height, flowGap, stackGap)
                }
            }

            heroBox.enterX = 0.0
            heroBox.enterY = height * 0.15

            // Giant hollow decorative echoes behind active kinetic shots (skip quiet-tableau, poster-blocks, and ♪).
            val isInstrumental = segments.all { it.text == "♪" }
            if (!isInstrumental && shotKind != SonnetShotKind.QUIET_TABLEAU && shotKind != SonnetShotKind.POSTER_BLOCKS) {
                val decorations = ArrayList<LayoutBox>()
                val allHeroes = boxes.filter { it.isHero }
                allHeroes.forEachIndexed { idx, hBox ->
                    decorations.add(
                        hBox.copyForDecoration(
                            fontScale = max(2.8, min(hBox.fontScale * 3.5, 5.5)),
                            x = hBox.x - width * (0.1 - idx * 0.03),
                            y = hBox.y - height * (0.05 - idx * 0.02),
                            rotation = -0.15 + if (idx % 2 == 0) 0.0 else 0.05,
                            enterX = -width * 0.05,
                            enterY = -height * 0.05,
                        )
                    )
                }
                if (boxes.size > 1 && allHeroes.isNotEmpty()) {
                    val dec2 = if (boxes.last().isHero) boxes.first() else boxes.last()
                    decorations.add(
                        dec2.copyForDecoration(
                            fontScale = max(1.8, min(allHeroes[0].fontScale * 2.2, 3.5)),
                            x = allHeroes[0].x + width * 0.25,
                            y = allHeroes[0].y + height * 0.15,
                            rotation = 0.08,
                            enterX = width * 0.05,
                            enterY = height * 0.05,
                        )
                    )
                }
                boxes.addAll(0, decorations)
            }
        }

        return boxes.map { b ->
            SonnetTypographyPlacement(
                segmentIndex = b.index,
                displayText = b.displayText,
                role = b.roleOverride ?: when {
                    b.isHero -> SonnetSegmentRole.HERO
                    b.isSemiHero -> SonnetSegmentRole.SEMI_HERO
                    else -> SonnetSegmentRole.SUPPORT
                },
                fontScale = b.fontScale,
                measuredWidth = b.measuredWidth,
                measuredHeight = b.measuredHeight,
                x = b.x,
                y = b.y,
                rotation = b.rotation,
                enterX = b.enterX,
                enterY = b.enterY,
                vertical = b.vertical,
                layoutDirection = b.layoutDirection,
                timingPhase = b.timingPhase,
            )
        }
    }

    // --------------------------------------------------- shared global-fit pass

    private fun placeWithGlobalFit(
        boxes: List<LayoutBox>,
        width: Double,
        height: Double,
        place: (Double) -> Unit,
    ) {
        val snapScale = DoubleArray(boxes.size) { boxes[it].fontScale }
        val snapW = DoubleArray(boxes.size) { boxes[it].measuredWidth }
        val snapH = DoubleArray(boxes.size) { boxes[it].measuredHeight }
        val safeHalfW = width * 0.48
        val safeHalfH = height * 0.46
        for (gs in SCALE_LADDER) {
            for (i in boxes.indices) {
                boxes[i].fontScale = snapScale[i] * gs
                boxes[i].measuredWidth = snapW[i] * gs
                boxes[i].measuredHeight = snapH[i] * gs
            }
            place(gs)
            val fits = boxes.all { b ->
                abs(b.x) + b.measuredWidth * 0.5 <= safeHalfW + 0.5 &&
                    abs(b.y) + b.measuredHeight * 0.5 <= safeHalfH + 0.5
            }
            if (fits) return
        }
    }

    // --------------------------------------------------------- quiet-tableau

    private fun layoutQuietTableau(
        boxes: List<LayoutBox>,
        heroIndex: Int,
        width: Double,
        height: Double,
        stackGap: Double,
        variant: Int,
    ) {
        val heroBox = boxes[heroIndex]
        val horizontalCard = variant == 2 || variant == 3
        val dir = if (horizontalCard) SonnetLayoutDirection.HORIZONTAL else SonnetLayoutDirection.VERTICAL
        for (b in boxes) b.layoutDirection = dir
        val safeHalfH = height * 0.46
        placeWithGlobalFit(boxes, width, height) {
            heroBox.x = 0.0
            heroBox.y = if (horizontalCard) 0.0 else -height * 0.1
            val stagger = if (variant == 3) 70.0 else 0.0
            val colStep = (boxes.maxOfOrNull { it.measuredWidth } ?: 0.0) + stackGap + stagger
            fun xFor(box: LayoutBox, idx: Int): Double = when (variant) {
                1 -> heroBox.x - heroBox.measuredWidth * 0.5 + box.measuredWidth * 0.5
                3 -> heroBox.x + (if (idx % 2 == 0) 1.0 else -1.0) * 35.0
                else -> heroBox.x
            }
            var column = 0
            var curY = heroBox.y - heroBox.measuredHeight * 0.5 - stackGap
            for (i in heroIndex - 1 downTo 0) {
                val b = boxes[i]
                if (curY - b.measuredHeight < -safeHalfH) {
                    column += 1
                    curY = safeHalfH
                }
                b.x = xFor(b, i) + column * colStep
                b.y = curY - b.measuredHeight * 0.5
                curY -= b.measuredHeight + stackGap
                when (variant) {
                    1 -> { b.enterX = 20.0; b.enterY = 0.0 }
                    3 -> { b.enterX = if (b.x > heroBox.x) 30.0 else -30.0; b.enterY = 0.0 }
                    else -> { b.enterX = 0.0; b.enterY = 20.0 }
                }
            }
            column = 0
            curY = heroBox.y + heroBox.measuredHeight * 0.5 + stackGap
            for (i in heroIndex + 1 until boxes.size) {
                val b = boxes[i]
                if (curY + b.measuredHeight > safeHalfH) {
                    column += 1
                    curY = -safeHalfH
                }
                b.x = xFor(b, i) - column * colStep
                b.y = curY + b.measuredHeight * 0.5
                curY += b.measuredHeight + stackGap
                when (variant) {
                    1 -> { b.enterX = -20.0; b.enterY = 0.0 }
                    3 -> { b.enterX = if (b.x > heroBox.x) 30.0 else -30.0; b.enterY = 0.0 }
                    else -> { b.enterX = 0.0; b.enterY = -20.0 }
                }
            }
        }
    }

    // -------------------------------------------------------- tracking-ribbon

    private fun layoutTrackingRibbon(
        boxes: List<LayoutBox>,
        heroIndex: Int,
        width: Double,
        height: Double,
        flowGap: Double,
        variant: Int,
    ) {
        val heroBox = boxes[heroIndex]
        for (b in boxes) b.layoutDirection = SonnetLayoutDirection.HORIZONTAL
        placeWithGlobalFit(boxes, width, height) {
            heroBox.x = 0.0
            heroBox.y = 0.0
            fun alignY(box: LayoutBox, idx: Int): Double = when (variant) {
                1 -> heroBox.y + heroBox.measuredHeight * 0.5 - box.measuredHeight * 0.5
                2 -> heroBox.y - heroBox.measuredHeight * 0.5 + box.measuredHeight * 0.5
                else -> heroBox.y + if (idx % 2 == 0) 10.0 else -10.0
            }
            val enter = if (variant == 2) 20.0 else 30.0
            var curX = heroBox.x - heroBox.measuredWidth * 0.5 - flowGap
            for (i in heroIndex - 1 downTo 0) {
                val b = boxes[i]
                b.x = curX - b.measuredWidth * 0.5
                b.y = alignY(b, i)
                curX -= b.measuredWidth + flowGap
                b.enterX = enter
                b.enterY = 0.0
            }
            curX = heroBox.x + heroBox.measuredWidth * 0.5 + flowGap
            for (i in heroIndex + 1 until boxes.size) {
                val b = boxes[i]
                b.x = curX + b.measuredWidth * 0.5
                b.y = alignY(b, i)
                curX += b.measuredWidth + flowGap
                b.enterX = -enter
                b.enterY = 0.0
            }
        }
    }

    // ------------------------------------------------------- editorial-column

    private fun layoutEditorialColumn(
        boxes: List<LayoutBox>,
        heroIndex: Int,
        width: Double,
        height: Double,
        flowGap: Double,
        stackGap: Double,
        variant: Int,
        secondaryHeroIndex: Int,
    ) {
        val heroBox = boxes[heroIndex]
        when (variant) {
            0 -> {
                for (b in boxes) b.layoutDirection = SonnetLayoutDirection.VERTICAL
                placeWithGlobalFit(boxes, width, height) {
                    heroBox.x = -width * 0.15
                    heroBox.y = 0.0
                    var curY = heroBox.y - heroBox.measuredHeight * 0.5 + stackGap * 0.5
                    for (i in 0 until heroIndex) {
                        val b = boxes[i]
                        b.x = heroBox.x + heroBox.measuredWidth * 0.5 + flowGap + b.measuredWidth * 0.5
                        b.y = curY + b.measuredHeight * 0.5
                        curY += b.measuredHeight + stackGap
                        b.enterX = -20.0
                        b.enterY = 0.0
                    }
                    curY = heroBox.y - heroBox.measuredHeight * 0.5 + stackGap * 0.5
                    for (i in heroIndex + 1 until boxes.size) {
                        val b = boxes[i]
                        b.x = heroBox.x - heroBox.measuredWidth * 0.5 - flowGap - b.measuredWidth * 0.5
                        b.y = curY + b.measuredHeight * 0.5
                        curY += b.measuredHeight + stackGap
                        b.enterX = 20.0
                        b.enterY = 0.0
                    }
                }
            }
            1 -> {
                for (b in boxes) b.layoutDirection = SonnetLayoutDirection.VERTICAL
                placeWithGlobalFit(boxes, width, height) {
                    val rightEdge = width * 0.28
                    val safeHalfH = height * 0.46
                    val railStep = (boxes.maxOfOrNull { it.measuredWidth } ?: 0.0) + stackGap
                    val sumH = boxes.sumOf { it.measuredHeight }
                    val totalH = sumH + stackGap * (boxes.size - 1)
                    val fitsSingle = sumH * 0.52 + stackGap * (boxes.size - 1) <= safeHalfH * 2.0
                    if (fitsSingle) {
                        var curY = -totalH * 0.5
                        for (b in boxes) {
                            b.x = rightEdge - b.measuredWidth * 0.5
                            b.y = curY + b.measuredHeight * 0.5
                            curY += b.measuredHeight + stackGap
                            b.enterX = 20.0
                            b.enterY = 0.0
                        }
                        return@placeWithGlobalFit
                    }
                    var rail = 0
                    var curY = -safeHalfH
                    for (b in boxes) {
                        if (curY + b.measuredHeight > safeHalfH) {
                            rail += 1
                            curY = -safeHalfH
                        }
                        b.x = (rightEdge - rail * railStep) - b.measuredWidth * 0.5
                        b.y = curY + b.measuredHeight * 0.5
                        curY += b.measuredHeight + stackGap
                        b.enterX = 20.0
                        b.enterY = 0.0
                    }
                }
            }
            2 -> {
                for (b in boxes) b.layoutDirection = SonnetLayoutDirection.HORIZONTAL
                placeWithGlobalFit(boxes, width, height) {
                    heroBox.x = 0.0
                    heroBox.y = -height * 0.25
                    val before = boxes.subList(0, heroIndex)
                    val after = boxes.subList(heroIndex + 1, boxes.size)
                    if (before.isNotEmpty()) {
                        val kickerH = before.maxOf { it.measuredHeight }
                        val kickerW = before.sumOf { it.measuredWidth } + flowGap * (before.size - 1)
                        val kickerY = heroBox.y - heroBox.measuredHeight * 0.5 - stackGap - kickerH * 0.5
                        var curX = heroBox.x - kickerW * 0.5
                        for (b in before) {
                            b.x = curX + b.measuredWidth * 0.5
                            b.y = kickerY
                            curX += b.measuredWidth + flowGap
                            b.enterX = 0.0
                            b.enterY = -20.0
                        }
                    }
                    val leftAnchor = heroBox.x - heroBox.measuredWidth * 0.25 - flowGap
                    val rightAnchor = heroBox.x + heroBox.measuredWidth * 0.25 + flowGap
                    var curY = heroBox.y + heroBox.measuredHeight * 0.5 + stackGap
                    var pair = 0
                    while (pair < after.size) {
                        val left = after[pair]
                        val right = after.getOrNull(pair + 1)
                        val rowH = max(left.measuredHeight, right?.measuredHeight ?: 0.0)
                        left.x = leftAnchor - left.measuredWidth * 0.5
                        left.y = curY + left.measuredHeight * 0.5
                        left.enterX = -20.0
                        left.enterY = 0.0
                        if (right != null) {
                            right.x = rightAnchor + right.measuredWidth * 0.5
                            right.y = curY + right.measuredHeight * 0.5
                            right.enterX = 20.0
                            right.enterY = 0.0
                        }
                        curY += rowH + stackGap
                        pair += 2
                    }
                }
            }
            3 -> {
                for (b in boxes) b.layoutDirection = SonnetLayoutDirection.HORIZONTAL
                placeWithGlobalFit(boxes, width, height) {
                    heroBox.x = 0.0
                    heroBox.y = 0.0
                    val firstHero = min(heroIndex, max(0, secondaryHeroIndex)).coerceIn(0, boxes.lastIndex)
                    val line1 = boxes.subList(0, firstHero + 1)
                    val line2 = boxes.subList(firstHero + 1, boxes.size)
                    val l1H = line1.maxOfOrNull { it.measuredHeight } ?: 0.0
                    val l2H = line2.maxOfOrNull { it.measuredHeight } ?: 0.0
                    val totalH = l1H + (if (line2.isNotEmpty()) stackGap + l2H else 0.0)
                    val l1Y = heroBox.y - totalH * 0.5 + l1H * 0.5
                    val l2Y = l1Y + l1H * 0.5 + stackGap + l2H * 0.5
                    fun layLine(line: List<LayoutBox>, ly: Double, ex: Double): Double {
                        if (line.isEmpty()) return 0.0
                        val lw = line.sumOf { it.measuredWidth } + flowGap * (line.size - 1)
                        var cx = -lw * 0.5
                        for (b in line) {
                            b.x = cx + b.measuredWidth * 0.5
                            b.y = ly
                            cx += b.measuredWidth + flowGap
                            b.enterX = ex
                            b.enterY = 0.0
                        }
                        return lw
                    }
                    val l1W = layLine(line1, l1Y, 30.0)
                    val l2W = layLine(line2, l2Y, -30.0)
                    val offsetAmt = max(l1W, l2W) * 0.12
                    for (b in line1) b.x -= offsetAmt
                    for (b in line2) b.x += offsetAmt
                }
            }
            else -> {
                // Variant 4: Logo badge with zone-float pillar.
                boxes.forEachIndexed { idx, b ->
                    b.layoutDirection = if (idx == heroIndex) SonnetLayoutDirection.VERTICAL else SonnetLayoutDirection.HORIZONTAL
                }
                placeWithGlobalFit(boxes, width, height) {
                    val heroOnRight = heroIndex == boxes.lastIndex
                    val blockLeft = -width * 0.40
                    val blockRight = width * 0.40
                    var curY = -height * 0.34

                    fun flowWords(sub: List<LayoutBox>, regionFor: (Double) -> Pair<Double, Double>) {
                        var (left, right) = regionFor(curY)
                        var curX = left
                        var rowH = 0.0
                        for (b in sub) {
                            if (curX > left && curX + b.measuredWidth > right) {
                                curY += rowH + stackGap
                                val nr = regionFor(curY)
                                left = nr.first
                                right = nr.second
                                curX = left
                                rowH = 0.0
                            }
                            b.x = curX + b.measuredWidth * 0.5
                            b.y = curY + b.measuredHeight * 0.5
                            b.enterX = if (heroOnRight) -25.0 else 25.0
                            b.enterY = 0.0
                            curX += b.measuredWidth + flowGap
                            rowH = max(rowH, b.measuredHeight)
                        }
                        if (sub.isNotEmpty()) curY += rowH
                    }

                    val before = boxes.subList(0, heroIndex)
                    val after = boxes.subList(heroIndex + 1, boxes.size)
                    flowWords(before) { blockLeft to blockRight }
                    curY += stackGap

                    val pillarLeft = if (heroOnRight) blockRight - heroBox.measuredWidth else blockLeft
                    heroBox.x = pillarLeft + heroBox.measuredWidth * 0.5
                    heroBox.y = curY + heroBox.measuredHeight * 0.5
                    val pillarBottom = curY + heroBox.measuredHeight + stackGap
                    val besideLeft = if (heroOnRight) blockLeft else pillarLeft + heroBox.measuredWidth + flowGap
                    val besideRight = if (heroOnRight) pillarLeft - flowGap else blockRight
                    flowWords(after) { rowTop ->
                        if (rowTop < pillarBottom - 0.5) besideLeft to besideRight else blockLeft to blockRight
                    }
                }
            }
        }
    }

    // ------------------------------------------------------- fragment-collage

    private class PlacedRect(val left: Double, val right: Double, val top: Double, val bottom: Double)

    private fun rectSeparation(a: PlacedRect, b: PlacedRect): Double = max(
        max(a.left - b.right, b.left - a.right),
        max(a.top - b.bottom, b.top - a.bottom),
    )

    private fun layoutFragmentCollage(
        boxes: List<LayoutBox>,
        heroIndex: Int,
        width: Double,
        height: Double,
        flowGap: Double,
        stackGap: Double,
        variant: Int,
    ) {
        val heroBox = boxes[heroIndex]
        // Flatten rotated non-CJK support blocks back to horizontal before global-fit snapshots.
        boxes.forEachIndexed { idx, b ->
            if (idx == heroIndex) return@forEachIndexed
            if (abs((b.rotation / (PI * 0.5)).roundToInt() % 2) == 1) {
                val tmp = b.measuredHeight
                b.measuredHeight = b.measuredWidth
                b.measuredWidth = tmp
            }
            b.rotation = 0.0
        }
        placeWithGlobalFit(boxes, width, height) { gs ->
            heroBox.x = 0.0
            heroBox.y = 0.0
            val baseRadius = hypot(heroBox.measuredWidth, heroBox.measuredHeight) * 0.5 + stackGap
            val count = max(1, boxes.size - 1)
            val squash = 0.65
            val placed = ArrayList<PlacedRect>(boxes.size)
            placed.add(
                PlacedRect(
                    heroBox.x - heroBox.measuredWidth * 0.5,
                    heroBox.x + heroBox.measuredWidth * 0.5,
                    heroBox.y - heroBox.measuredHeight * 0.5,
                    heroBox.y + heroBox.measuredHeight * 0.5,
                )
            )
            var angle = PI * 0.25
            var supportIdx = 0
            for (i in boxes.indices) {
                if (i == heroIndex) continue
                val b = boxes[i]
                var radius = baseRadius
                radius += when (variant) {
                    1 -> (35.0 + (supportIdx.toDouble() / count) * 150.0) * gs
                    2 -> (if (supportIdx % 2 == 1) 140.0 else 50.0) * gs
                    else -> (45.0 + ((supportIdx * 23) % 90)) * gs
                }
                supportIdx += 1
                var candidate = angle
                var rect = PlacedRect(0.0, 0.0, 0.0, 0.0)
                var resolvedR = radius
                var clear = false
                for (ring in 0 until 14) {
                    if (clear) break
                    for (attempt in 0 until 400) {
                        val cx = cos(candidate) * resolvedR
                        val cy = sin(candidate) * resolvedR * squash
                        rect = PlacedRect(
                            cx - b.measuredWidth * 0.5,
                            cx + b.measuredWidth * 0.5,
                            cy - b.measuredHeight * 0.5,
                            cy + b.measuredHeight * 0.5,
                        )
                        if (placed.all { rectSeparation(it, rect) >= flowGap }) {
                            clear = true
                            break
                        }
                        candidate += 0.07
                    }
                    if (!clear) resolvedR += (36.0 + ring * 12.0) * gs
                }
                angle = candidate + 0.02
                placed.add(rect)
                b.x = heroBox.x + cos(candidate) * resolvedR
                b.y = heroBox.y + sin(candidate) * resolvedR * squash
                b.layoutDirection = if (abs(cos(candidate)) >= abs(sin(candidate))) {
                    SonnetLayoutDirection.VERTICAL
                } else {
                    SonnetLayoutDirection.HORIZONTAL
                }
                b.enterX = cos(candidate) * -60.0
                b.enterY = sin(candidate) * -60.0
            }
        }
    }

    // ------------------------------------------------------------ cross-stack

    private fun layoutCrossStack(
        boxes: List<LayoutBox>,
        heroIndex: Int,
        width: Double,
        height: Double,
        flowGap: Double,
        stackGap: Double,
    ) {
        val heroBox = boxes[heroIndex]
        val topCount = floor(heroIndex / 2.0).toInt()
        val afterCount = boxes.size - 1 - heroIndex
        val rightCount = ceil(afterCount / 2.0).toInt()

        fun fillColumn(column: List<LayoutBox>): Double {
            if (column.isEmpty()) return 0.0
            val available = max(0.0, height * 0.46 - heroBox.measuredHeight * 0.5 - stackGap)
            if (available <= 0.0) return 0.0
            val gaps = stackGap * (column.size - 1)
            val contentH = column.sumOf { it.measuredHeight }
            val target = available * 0.72
            if (contentH + gaps < target) {
                val boost = min(2.2, (target - gaps) / max(1.0, contentH))
                for (b in column) {
                    val capped = min(boost, (heroBox.fontScale * 0.6) / max(0.001, b.fontScale))
                    if (capped > 1.05) {
                        b.fontScale *= capped
                        b.measuredWidth *= capped
                        b.measuredHeight *= capped
                    }
                }
            }
            if (column.size < 2) return 0.0
            val grown = column.sumOf { it.measuredHeight }
            val pitch = (available * 0.95 - grown) / (column.size - 1)
            return max(0.0, min(stackGap * 2.0, pitch - stackGap))
        }

        placeWithGlobalFit(boxes, width, height) {
            heroBox.x = 0.0
            heroBox.y = 0.0
            val topStretch = fillColumn(boxes.subList(0, topCount))
            val bottomStart = min(boxes.size, heroIndex + rightCount + 1)
            val bottomStretch = fillColumn(boxes.subList(bottomStart, boxes.size))

            var curX = heroBox.x - heroBox.measuredWidth * 0.5 - stackGap
            for (i in heroIndex - 1 downTo topCount) {
                val b = boxes[i]
                b.layoutDirection = SonnetLayoutDirection.HORIZONTAL
                b.x = curX - b.measuredWidth * 0.5
                b.y = heroBox.y + if (i % 2 == 0) 10.0 else -10.0
                curX -= b.measuredWidth + flowGap
                b.enterX = -30.0
                b.enterY = 0.0
            }

            var curY = heroBox.y - heroBox.measuredHeight * 0.5 - stackGap
            for (i in topCount - 1 downTo 0) {
                val b = boxes[i]
                b.layoutDirection = SonnetLayoutDirection.VERTICAL
                b.x = heroBox.x + if (i % 2 == 0) 15.0 else -15.0
                b.y = curY - b.measuredHeight * 0.5
                curY -= b.measuredHeight + stackGap + topStretch
                b.enterX = 0.0
                b.enterY = -30.0
            }

            curX = heroBox.x + heroBox.measuredWidth * 0.5 + stackGap
            val rightEnd = min(boxes.lastIndex, heroIndex + rightCount)
            for (i in heroIndex + 1..rightEnd) {
                val b = boxes[i]
                b.layoutDirection = SonnetLayoutDirection.HORIZONTAL
                b.x = curX + b.measuredWidth * 0.5
                b.y = heroBox.y + if (i % 2 == 0) 10.0 else -10.0
                curX += b.measuredWidth + flowGap
                b.enterX = 30.0
                b.enterY = 0.0
            }

            curY = heroBox.y + heroBox.measuredHeight * 0.5 + stackGap
            for (i in bottomStart until boxes.size) {
                val b = boxes[i]
                b.layoutDirection = SonnetLayoutDirection.VERTICAL
                b.x = heroBox.x + if (i % 2 == 0) 15.0 else -15.0
                b.y = curY + b.measuredHeight * 0.5
                curY += b.measuredHeight + stackGap + bottomStretch
                b.enterX = 0.0
                b.enterY = 30.0
            }
        }
    }

    // ---------------------------------------------------------- poster-blocks

    private class FlowItem(val zone: LayoutBox?, val group: List<LayoutBox>?)
    private class FlowRect(var u: Double, var v: Double, var uSize: Double, var vSize: Double)
    private class FlowPlacement(val box: LayoutBox, val rect: FlowRect, var scale: Double, val vertical: Boolean)
    private class ZoneFloat(val extent: Double, val vBottom: Double)
    private class FlowAttempt(val placements: List<FlowPlacement>, var vTotal: Double)
    private class Chip(val box: LayoutBox, val useVert: Boolean, val baseScale: Double, val uSize: Double, val vSize: Double, var shrink: Double = 1.0)

    private fun layoutPosterBlocks(
        boxes: List<LayoutBox>,
        width: Double,
        height: Double,
        baseFontSize: Double,
        seed: Long,
    ) {
        if (boxes.isEmpty()) return
        val gap = SonnetMotion.clamp(baseFontSize * 0.35, 16.0, 40.0)
        val chipGap = gap
        val lineGap = gap * 1.15
        val canvasX = -width * 0.42
        val canvasY = -height * 0.40
        val canvasW = width * 0.84
        val canvasH = height * 0.80
        val isVerticalFlow = (seed % 2L) != 0L
        val spaceU = if (isVerticalFlow) canvasH else canvasW
        val spaceV = if (isVerticalFlow) canvasW else canvasH

        val items = ArrayList<FlowItem>()
        var group = ArrayList<LayoutBox>()
        for (b in boxes) {
            if (b.isHero || b.isSemiHero) {
                if (group.isNotEmpty()) {
                    items.add(FlowItem(null, group))
                    group = ArrayList()
                }
                items.add(FlowItem(b, null))
            } else {
                group.add(b)
            }
        }
        if (group.isNotEmpty()) items.add(FlowItem(null, group))

        fun attempt(globalScale: Double): FlowAttempt {
            val placements = ArrayList<FlowPlacement>(boxes.size)
            val floats = ArrayList<ZoneFloat>()
            var vCursor = 0.0
            var ownBandOnEnd = ((seed shr 1) and 1L) == 1L

            fun pruneFloats() {
                for (idx in floats.indices.reversed()) {
                    if (floats[idx].vBottom <= vCursor) floats.removeAt(idx)
                }
            }

            items.forEachIndexed { itemIdx, item ->
                pruneFloats()
                if (item.group != null) {
                    val reservedU = floats.sumOf { it.extent }
                    val capacity = max(chipGap * 2.0, spaceU - reservedU)
                    val uStart = reservedU
                    val chips = item.group.map { b ->
                        val useV = isVerticalFlow && b.verticalMeasuredWidth != null && b.verticalMeasuredHeight != null && b.verticalFontScale != null
                        val bs = if (useV) b.verticalFontScale!! else b.fontScale
                        val bw = (if (useV) b.verticalMeasuredWidth!! else b.measuredWidth) * globalScale
                        val bh = (if (useV) b.verticalMeasuredHeight!! else b.measuredHeight) * globalScale
                        Chip(b, useV, bs, if (isVerticalFlow) bh else bw, if (isVerticalFlow) bw else bh)
                    }
                    val line = ArrayList<Chip>()
                    var lineUsedU = 0.0

                    fun flushLine() {
                        if (line.isEmpty()) return
                        val lineV = line.maxOf { it.vSize * it.shrink }
                        val leftover = capacity - lineUsedU
                        val spread = if (line.size > 1 && leftover > 0.0) {
                            min(leftover / (line.size - 1), chipGap * 2.5)
                        } else {
                            0.0
                        }
                        var uCursor = uStart
                        for (c in line) {
                            placements.add(
                                FlowPlacement(
                                    box = c.box,
                                    rect = FlowRect(uCursor, vCursor, c.uSize * c.shrink, c.vSize * c.shrink),
                                    scale = c.baseScale * globalScale * c.shrink,
                                    vertical = c.useVert,
                                )
                            )
                            uCursor += c.uSize * c.shrink + chipGap + spread
                        }
                        vCursor += lineV + lineGap
                        pruneFloats()
                        line.clear()
                        lineUsedU = 0.0
                    }

                    for (c in chips) {
                        val needed = lineUsedU + (if (line.isNotEmpty()) chipGap else 0.0) + c.uSize
                        if (needed > capacity && line.isNotEmpty()) flushLine()
                        if (c.uSize > capacity) {
                            c.shrink = max(0.5, capacity / max(1.0, c.uSize))
                            lineUsedU = 0.0
                            line.add(c)
                            flushLine()
                            continue
                        }
                        lineUsedU += (if (line.isNotEmpty()) chipGap else 0.0) + c.uSize
                        line.add(c)
                    }
                    flushLine()
                } else {
                    val z = item.zone!!
                    var maxFloatBottom = vCursor
                    for (f in floats) maxFloatBottom = max(maxFloatBottom, f.vBottom)
                    vCursor = max(0.0, maxFloatBottom)
                    floats.clear()

                    val useV = isVerticalFlow && z.verticalMeasuredWidth != null && z.verticalMeasuredHeight != null && z.verticalFontScale != null
                    val bs = if (useV) z.verticalFontScale!! else z.fontScale
                    val bw = (if (useV) z.verticalMeasuredWidth!! else z.measuredWidth) * globalScale
                    val bh = (if (useV) z.verticalMeasuredHeight!! else z.measuredHeight) * globalScale
                    val fu = if (isVerticalFlow) bh else bw
                    val fv = if (isVerticalFlow) bw else bh
                    val followedByGroup = items.getOrNull(itemIdx + 1)?.group != null
                    val zShrink = min(
                        1.0,
                        min(
                            (spaceU * (if (followedByGroup) 0.62 else 0.90)) / max(1.0, fu),
                            (spaceV * 0.66) / max(1.0, fv),
                        )
                    )
                    val uSize = fu * zShrink
                    val vSize = fv * zShrink
                    val onlyZone = items.size == 1
                    val u = when {
                        onlyZone -> (spaceU - uSize) * 0.5
                        followedByGroup -> 0.0
                        ownBandOnEnd -> spaceU - uSize
                        else -> 0.0
                    }
                    placements.add(FlowPlacement(z, FlowRect(u, vCursor, uSize, vSize), bs * globalScale * zShrink, useV))
                    if (followedByGroup) {
                        floats.add(ZoneFloat(uSize + chipGap, vCursor + vSize + lineGap))
                    } else {
                        vCursor += vSize + lineGap
                        ownBandOnEnd = !ownBandOnEnd
                    }
                }
            }

            val vTotal = placements.maxOfOrNull { it.rect.v + it.rect.vSize } ?: 0.0
            return FlowAttempt(placements, vTotal)
        }

        var result = attempt(1.0)
        for (i in 1 until SCALE_LADDER.size) {
            if (result.vTotal <= spaceV + 0.5) break
            result = attempt(SCALE_LADDER[i])
        }
        if (result.vTotal > spaceV && result.vTotal > 0.0) {
            val fit = spaceV / result.vTotal
            for (p in result.placements) {
                p.rect.u *= fit
                p.rect.v *= fit
                p.rect.uSize *= fit
                p.rect.vSize *= fit
                p.scale *= fit
            }
            result.vTotal = spaceV
        }

        val vShift = max(0.0, (spaceV - result.vTotal) * 0.5)
        for (p in result.placements) {
            val b = p.box
            val rv = p.rect.v + vShift
            val sx: Double
            val sy: Double
            val sw: Double
            val sh: Double
            if (!isVerticalFlow) {
                sx = canvasX + p.rect.u
                sy = canvasY + rv
                sw = p.rect.uSize
                sh = p.rect.vSize
            } else {
                // Columns flow right-to-left (traditional Japanese vertical typesetting).
                sx = canvasX + canvasW - rv - p.rect.vSize
                sy = canvasY + p.rect.u
                sw = p.rect.vSize
                sh = p.rect.uSize
            }
            b.fontScale = p.scale
            b.measuredWidth = sw
            b.measuredHeight = sh
            b.x = sx + sw * 0.5
            b.y = sy + sh * 0.5
            b.rotation = 0.0
            b.vertical = p.vertical
            if (p.vertical && b.verticalDisplayText != null) b.displayText = b.verticalDisplayText
            b.layoutDirection = if (isVerticalFlow) SonnetLayoutDirection.VERTICAL else SonnetLayoutDirection.HORIZONTAL
            if (!isVerticalFlow) {
                b.enterX = (if (b.x < 0.0) -1.0 else 1.0) * min(28.0, baseFontSize * 0.45)
                b.enterY = min(18.0, baseFontSize * 0.25)
            } else {
                b.enterX = min(18.0, baseFontSize * 0.25)
                b.enterY = (if (b.y < 0.0) -1.0 else 1.0) * min(28.0, baseFontSize * 0.45)
            }
        }
    }

    // ---------------------------------------------------------- glyph layout

    fun resolveGlyphMotionDuration(shotStartTime: Double, shotEndTime: Double): Double {
        val shotDuration = max(0.001, shotEndTime - shotStartTime)
        val preferred = min(1.8, max(0.65, shotDuration * 0.42))
        return min(preferred, shotDuration * 0.72)
    }

    fun buildGlyphLayout(
        segment: SonnetSemanticSegment,
        placement: SonnetTypographyPlacement,
        fontSize: Double,
        shotStartTime: Double,
        shotEndTime: Double,
        measureGlyph: (String) -> Double,
    ): List<SonnetGlyphPlacement> {
        val graphemes = if (segment.graphemes.isNotEmpty()) {
            segment.graphemes
        } else {
            val chars = SonnetProgramCompiler.splitGraphemes(segment.text)
            val denom = max(1, chars.size)
            List(chars.size) { i ->
                SonnetGraphemeTiming(
                    char = chars[i],
                    startTime = segment.startTime + (segment.endTime - segment.startTime) * i / denom,
                    endTime = segment.startTime + (segment.endTime - segment.startTime) * (i + 1) / denom,
                )
            }
        }
        val advances = DoubleArray(graphemes.size) { i ->
            if (placement.vertical) fontSize * 0.9 else max(fontSize * 0.2, measureGlyph(graphemes[i].char))
        }
        val totalAdvance = advances.sum()
        val motionDuration = resolveGlyphMotionDuration(shotStartTime, shotEndTime)
        val cosR = cos(placement.rotation)
        val sinR = sin(placement.rotation)
        var cursor = -totalAdvance * 0.5

        return List(graphemes.size) { i ->
            val g = graphemes[i]
            val adv = advances[i]
            val localX = if (placement.vertical) 0.0 else cursor + adv * 0.5
            val localY = if (placement.vertical) cursor + adv * 0.5 else 0.0
            cursor += adv
            val stagger = if (i % 2 == 0) -1.0 else 1.0
            val st = g.startTime
            SonnetGlyphPlacement(
                char = g.char,
                baseX = placement.x + localX * cosR - localY * sinR,
                baseY = placement.y + localX * sinR + localY * cosR,
                enterX = placement.enterX + (if (placement.vertical) stagger * fontSize * 0.28 else 0.0),
                enterY = placement.enterY + (if (placement.vertical) 0.0 else stagger * fontSize * 0.24),
                entryRotation = stagger * (if (isEmphasisRole(placement.role)) 0.055 else 0.035),
                startTime = st,
                settleTime = max(st, st + motionDuration),
            )
        }
    }
}
