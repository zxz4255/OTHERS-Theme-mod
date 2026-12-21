/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.module.modules.misc.music.LyricLine

/**
 * Renderer-independent contracts and deterministic seed hashing for the Sonnet ("商籁")
 * kinetic-typography MG lyric-PV world renderer.
 */

enum class SonnetParagraphKind {
    BREATH,
    VERSE,
    LIFT,
    CHORUS,
    BREAK,
    OUTRO,
}

enum class SonnetParagraphBoundary {
    SONG_START,
    TIME_GAP,
    METADATA,
    DURATION_CAP,
    LINE_CAP,
}

enum class SonnetShotKind(val id: String) {
    EDITORIAL_COLUMN("editorial-column"),
    TYPE_IMPACT("type-impact"),
    FRAGMENT_COLLAGE("fragment-collage"),
    TRACKING_RIBBON("tracking-ribbon"),
    MASK_REVEAL("mask-reveal"),
    POSTER_BLOCKS("poster-blocks"),
    QUIET_TABLEAU("quiet-tableau"),
}

enum class SonnetTransitionKind(val id: String) {
    FAST_BLUR("fast-blur"),
    MONO_GLITCH("mono-glitch"),
    CAMERA_PULL("camera-pull"),
}

enum class SonnetOuterFrameMode(override val tag: String) : Tagged {
    NONE("None"),
    FRAME("Frame"),
    FULL("Full"),
}

enum class SonnetSegmentRole {
    HERO,
    SEMI_HERO,
    SUPPORT,
    DECORATION,
}

enum class SonnetLayoutDirection {
    HORIZONTAL,
    VERTICAL,
}

enum class SonnetAnimationIntensity {
    CALM,
    NORMAL,
    CHAOTIC,
}

data class SonnetGraphemeTiming(
    val char: String,
    val startTime: Double,
    val endTime: Double,
    val wordIndex: Int = -1,
)

data class SonnetSemanticSegment(
    val text: String,
    val startOffset: Int,
    val endOffset: Int,
    val startTime: Double,
    val endTime: Double,
    val wordIndices: IntArray,
    val graphemes: List<SonnetGraphemeTiming>,
    val isWordLike: Boolean,
)

data class SonnetCompiledLine(
    val sourceIndex: Int,
    val sourceLine: LyricLine?,
    val fullText: String,
    val translation: String,
    val startTime: Double,
    val endTime: Double,
    val renderEndTime: Double,
    val isChorus: Boolean,
    val isInstrumental: Boolean,
    val segments: List<SonnetSemanticSegment>,
)

data class SonnetAnimationCue(
    val at: Double,
    val duration: Double,
    val kind: String, // "enter" | "hold" | "exit" | "accent"
    val segmentStart: Int,
    val segmentEnd: Int,
)

data class SonnetShotCamera(
    val x: Double,
    val y: Double,
    val zoom: Double,
    val rotation: Double,
)

data class SonnetShot(
    val id: String,
    val kind: SonnetShotKind,
    val startTime: Double,
    val endTime: Double,
    val lineIndices: IntArray,
    val cues: List<SonnetAnimationCue>,
    val camera: SonnetShotCamera,
)

data class SonnetTransition(
    val kind: SonnetTransitionKind,
    val startTime: Double,
    val endTime: Double,
)

data class SonnetParagraph(
    val id: String,
    val kind: SonnetParagraphKind,
    val boundary: SonnetParagraphBoundary,
    val startTime: Double,
    val endTime: Double,
    val lines: List<SonnetCompiledLine>,
    val shots: List<SonnetShot>,
    val transitionOut: SonnetTransition?,
)

data class SonnetProgram(
    val version: Int = 1,
    val seed: String,
    val paragraphGapThreshold: Double,
    val paragraphs: List<SonnetParagraph>,
)

data class SonnetTheme(
    val name: String,
    val description: String,
    val backgroundColor: Int, // 0xRRGGBB
    val primaryColor: Int,    // 0xRRGGBB
    val accentColor: Int,     // 0xRRGGBB
    val secondaryColor: Int,  // 0xRRGGBB
    val animationIntensity: SonnetAnimationIntensity = SonnetAnimationIntensity.NORMAL,
)

data class SonnetTuning(
    val stageScale: Float = 1.0f,
    val cameraIntensity: Float = 1.0f,
    val typographyMotion: Float = 1.0f,
    val mgDensity: Float = 1.0f,
    val smartBeat: Boolean = true,
    val showOnlyText: Boolean = false,
    val showGuide: Boolean = true,
    val showBackgroundMg: Boolean = true,
    val showFixedGeo: Boolean = true,
    val showGiantDecorativeText: Boolean = true,
    val showBackgroundDecor: Boolean = true,
    val enableTransitions: Boolean = true,
    val outerFrameMode: SonnetOuterFrameMode = SonnetOuterFrameMode.FULL,
    val backdrop: Boolean = false,
    val translation: Boolean = true,
    val endCredits: Boolean = true,
    val depthParallax: Float = 1.0f,
    val postProcessEnabled: Boolean = false,
    val postProcessGrain: Float = 0.2f,
    val postProcessContrast: Float = 0.0f,
    val postProcessRgbShift: Float = 0.0f,
    val postProcessHalftone: Float = 0.0f,
    val postProcessVignette: Float = 0.85f,
    val postProcessLensDistortion: Float = 0.3f,
    val postProcessLensDispersion: Float = 0.6f,
)

data class SonnetTypographyPlacement(
    val segmentIndex: Int,
    val displayText: String,
    val role: SonnetSegmentRole,
    val fontScale: Double,
    val measuredWidth: Double,
    val measuredHeight: Double,
    val x: Double,
    val y: Double,
    val rotation: Double,
    val enterX: Double,
    val enterY: Double,
    val vertical: Boolean,
    val layoutDirection: SonnetLayoutDirection,
    val timingPhase: Double,
)

data class SonnetGlyphPlacement(
    val char: String,
    val baseX: Double,
    val baseY: Double,
    val enterX: Double,
    val enterY: Double,
    val entryRotation: Double,
    val startTime: Double,
    val settleTime: Double,
)

data class SonnetShotMotionFrame(
    var x: Double,
    var y: Double,
    var scale: Double,
    var rotation: Double,
)

data class SonnetSceneTransitionFrame(
    val x: Double,
    val y: Double,
    val scale: Double,
    val rotation: Double,
    val alpha: Double,
    val blur: Double,
    val glitch: Double,
    val glitchSeed: Double,
)

data class SonnetFocusTimeRange(
    val startTime: Double,
    val endTime: Double,
)

data class SonnetPoint2D(
    val x: Double,
    val y: Double,
)

data class SonnetCreditsMetadata(
    val title: String,
    val artist: String,
    val album: String,
)

data class SonnetCreditsFrame(
    val active: Boolean,
    val lyricAlpha: Double,
    val lyricBlur: Double,
    val posterAlpha: Double,
    val posterOffsetY: Double,
    val posterScale: Double,
)

/**
 * Deterministic unsigned 32-bit FNV-1a and mulberry32 hashing matching JavaScript's
 * `Math.imul` and `>>> 0` bit-for-bit so seeks and rebuilds always produce the exact same frame.
 */
object SonnetRandom {
    private const val FNV_OFFSET = 2166136261u
    private const val FNV_PRIME = 16777619u
    private const val KNUTH_MULT = 2654435761u

    /** FNV-1a 32-bit unsigned string hash returned as non-negative Long in [0, 2^32 - 1]. */
    fun hashSeed(value: String): Long {
        var hash = FNV_OFFSET
        for (i in value.indices) {
            hash = hash xor value[i].code.toUInt()
            hash *= FNV_PRIME
        }
        return hash.toLong()
    }

    /** Mixes a numeric seed with a 32-bit salt so sub-systems remain decorrelated. */
    fun mixSeed(seed: Long, salt: Long): Long {
        val mixed = (seed.toUInt() xor salt.toUInt()) * KNUTH_MULT
        return mixed.toLong()
    }

    /** Deterministic 0..1 jitter per element index; seek-safe and rebuild-stable. */
    fun hash01(seed: Long, index: Int, salt: Long = 0x9e3779b9L): Double {
        val step = ((index + 1).toUInt() * 97u).toInt()
        val combined = (seed.toInt() + step).toLong()
        return mixSeed(combined, salt).toDouble() / 4294967296.0
    }

    /** Positive modulo matching `((a % m) + m) % m`. */
    fun posMod(value: Long, modulus: Int): Int {
        val m = modulus.toLong()
        return (((value % m) + m) % m).toInt()
    }

    fun posMod(value: Int, modulus: Int): Int = ((value % modulus) + modulus) % modulus

    fun posMod(value: Double, divisor: Double): Double = ((value % divisor) + divisor) % divisor

    /** Mulberry32 deterministic PRNG stream seeded from a 32-bit unsigned value. */
    class Rng(seed: Long) {
        private var state: Int = seed.toInt()

        fun next(): Double {
            state += 0x6d2b79f5
            var t = state
            t = (t xor (t ushr 15)) * (1 or t)
            t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
            return ((t xor (t ushr 14)).toUInt().toDouble()) / 4294967296.0
        }

        fun nextInt(bound: Int): Int =
            if (bound <= 1) 0 else (next() * bound).toInt().coerceIn(0, bound - 1)
    }
}
