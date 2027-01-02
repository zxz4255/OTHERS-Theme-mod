/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.ccbluex.liquidbounce.features.module.modules.misc.music.worldlyrics.sonnet

import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.features.module.modules.misc.music.CoverCache
import net.ccbluex.liquidbounce.features.module.modules.misc.music.LyricLine
import net.ccbluex.liquidbounce.features.module.modules.misc.music.ModuleMusic
import net.ccbluex.liquidbounce.features.module.modules.misc.music.MusicManager
import net.ccbluex.liquidbounce.features.module.modules.misc.music.Song
import net.ccbluex.liquidbounce.utils.client.mc
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import java.awt.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Full 13-layer 3D world-space renderer for the `Sonnet` (`商籁`) kinetic-typography PV preset.
 *
 * Layer order (strict back-to-front FIFO inside a single MC 26.3 `RenderPass`):
 * 1. Optional translucent stage backdrop card (`tuning.backdrop`)
 * 2. Background geometric HUD frame (`mgBackgroundLayer`, 8 variants, additive/alpha strokes)
 * 3. Floating particle decor & vector icons (`mgParticleLayer`, 6 arrangements, 0.4x parallax, slow spin)
 * 4. Giant decorative background echo typography (`DECORATION` role, gated by `showGiantDecorativeText`)
 * 5. Upright counter-rotated fixed editorial framing (`mgFixedGeoLayer`, 8 variants + analytical hatching)
 * 6. Primary animated shot motion-graphics (`mgGeoLayer`, all 100 `geoVariant`s `0..99` + 3D spatial prisms)
 * 7. Behind-text fixed geometric print motifs (`textFixedGeo`, 7 variants)
 * 8. Unclosed animated corner-ornament frames (`frameDecor`, 4 variants, 40% deterministic rate)
 * 9. Rhythm-game lead-in star trails, weaving silk threads & burst shapes (`guides`)
 * 10. Additive soft glyph glow halos (`haloLayer`, `SonnetAdditiveQuads`, flared on downbeats)
 * 11. Hero chromatic aberration split (`#00FFFF` / `#FF2A6D`) & semi-hero normal-axis echo ghosts
 * 12. Crisp core kinetic glyphs + 22-note D-minor 3/4 `La Folia` looping musical staff
 * 13. Non-tracked outer editorial frame overlay (`✦`), translation subtitle bar, end-credits poster & optional post-process
 */
object SonnetWorldLyrics {

    private const val STAGE_W = SonnetCanvas.STAGE_W
    private const val STAGE_H = SonnetCanvas.STAGE_H
    private const val HALF_W = STAGE_W * 0.5
    private const val HALF_H = STAGE_H * 0.5
    private const val MAX_CACHED_SCENES = 6
    private const val TRACK_FADE_SEC = 0.45

    private val canvas = SonnetCanvas()
    private val billboardMat = Matrix4f()
    private val billboardQuat = Quaternionf()

    // Compiled program & LRU scene cache
    private var cachedTrackKey: String = ""
    private var cachedLyricHash: Int = 0
    private var cachedPaletteHash: Int = 0
    private var cachedFontScale: Double = 1.0
    private var program: SonnetProgram? = null
    private var currentTheme: SonnetTheme = defaultTheme()
    private val sceneCache = object : LinkedHashMap<Int, BuiltScene>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, BuiltScene>?): Boolean =
            size > MAX_CACHED_SCENES
    }

    // Track-swap cross-dissolve alpha & smooth stage orientation
    private var trackFadeStartNs: Long = 0L
    private var lastLevel: Any? = null
    private var smoothedYaw = 0f
    private var smoothedPitch = 0f
    private var hasOrientation = false
    private var lastFrameNs = 0L

    // --------------------------------------------------- Scene data models

    private class EchoGhost(
        val dirX: Double,
        val dirY: Double,
        val alphaBase: Double,
        val color: Int,
    )

    private class BuiltGlyph(
        val char: String,
        val fontSize: Double,
        val style: SonnetGlyphStyle,
        val glowStyle: SonnetGlyphStyle?,
        val color: Int,
        val glowColor: Int,
        val baseAlpha: Double,
        val baseX: Double,
        val baseY: Double,
        val enterX: Double,
        val enterY: Double,
        val entryRotation: Double,
        val finalRotation: Double,
        val startTime: Double,
        val settleTime: Double,
        val zDepth: Double,
        val caOffset: Double,
        val caCyanColor: Int,
        val caRedColor: Int,
        val ghosts: List<EchoGhost>,
        val ghostDuration: Double,
        val isStaff: Boolean = false,
        val isStrokeDecor: Boolean = false,
    )

    private class BuiltSegment(
        val role: SonnetSegmentRole,
        val isGiantDecor: Boolean,
        val glyphs: List<BuiltGlyph>,
        val trackBaseX: DoubleArray,
        val trackBaseY: DoubleArray,
        val trackStartTimes: DoubleArray,
        val guide: SonnetDecorAndOverlays.GuidePlan?,
        val frameDecor: SonnetDecorAndOverlays.FrameDecorPlan?,
        val textFixedGeo: SonnetDecorAndOverlays.TextFixedGeoItem?,
    )

    private class BuiltShot(
        val shot: SonnetShot,
        val seed: Long,
        val geoVariant: Int,
        val geoRotation: Double,
        val geoGraphics: SonnetAnimatedGraphics,
        val bgHudGraphics: SonnetAnimatedGraphics,
        val fixedGeoParts: List<SonnetAnimatedGraphics>,
        val decorParticles: List<SonnetDecorAndOverlays.DecorParticle>,
        val segments: List<BuiltSegment>,
        val trackSegments: List<BuiltSegment>,
        val focusRanges: List<SonnetFocusTimeRange>,
        val revealDoneTime: Double,
        val haloBaseAlpha: Double,
        val isChorus: Boolean,
        val breathPhase: Double,
    )

    private class BuiltScene(
        val paragraphIndex: Int,
        val paragraph: SonnetParagraph,
        val shots: List<BuiltShot>,
        val transitionSeed: Long,
    )

    // --------------------------------------------------- Public lifecycle

    fun clear() {
        sceneCache.clear()
        program = null
        cachedTrackKey = ""
        cachedLyricHash = 0
        cachedPaletteHash = 0
        hasOrientation = false
        lastFrameNs = 0L
        SonnetBeatFx.reset()
    }

    fun releaseGpu() {
        clear()
        SonnetAtlas.release()
    }

    fun render(
        event: WorldRenderEvent,
        distance: Float,
        size: Float,
        colorMode: ModuleMusic.LyricColorMode,
        customColorArgb: Int,
        activeColorArgb: Int,
        activeHighlight: Boolean,
        shadow: Float,
        tuning: SonnetTuning,
    ) {
        val level = mc.level ?: run {
            clear()
            return
        }
        if (mc.player == null) {
            clear()
            return
        }
        if (lastLevel !== level) {
            lastLevel = level
            hasOrientation = false
        }

        val song = MusicManager.current ?: run {
            clear()
            return
        }
        val lines = MusicManager.lyrics()
        if (MusicManager.lyricsSongId() != song.id || lines.isEmpty()) {
            return
        }

        val nowNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((nowNs - lastFrameNs) / 1_000_000_000.0f).coerceIn(0.001f, 0.1f)
        lastFrameNs = nowNs

        val timeSec = MusicManager.positionMs() / 1000.0
        val trackKey = "${song.provider}:${song.id}:${song.providerHash}"
        val lyricHash = computeLyricHash(lines)
        val coverDom = CoverCache.dominant(song.coverUrl)
        val paletteHash = computePaletteHash(coverDom, colorMode, customColorArgb, activeColorArgb, activeHighlight)
        val fontScale = MusicManager.lyricScale().toDouble().coerceIn(0.25, 4.0)

        val trackChanged = trackKey != cachedTrackKey
        if (trackChanged || lyricHash != cachedLyricHash || program == null) {
            cachedTrackKey = trackKey
            cachedLyricHash = lyricHash
            sceneCache.clear()
            program = SonnetProgramCompiler.compile(lines, seed = "$trackKey:${song.name}")
            if (trackChanged) {
                trackFadeStartNs = nowNs
                SonnetBeatFx.reset()
            }
        }
        if (paletteHash != cachedPaletteHash || abs(fontScale - cachedFontScale) > 0.005) {
            cachedPaletteHash = paletteHash
            cachedFontScale = fontScale
            currentTheme = deriveTheme(song, coverDom, colorMode, customColorArgb, activeColorArgb, activeHighlight)
            sceneCache.clear()
        }

        val prog = program ?: return
        if (prog.paragraphs.isEmpty()) return

        // Resolve final lyric end time for outro credits poster
        val lastParagraph = prog.paragraphs.last()
        val creditsMeta = SonnetCreditsMetadata(song.name, song.artist, song.album)
        val hasCredits = tuning.endCredits && (creditsMeta.title.isNotEmpty() || creditsMeta.artist.isNotEmpty() || creditsMeta.album.isNotEmpty())
        val creditsFrame = if (hasCredits) {
            SonnetMotion.resolveCreditsFrame(timeSec, lastParagraph.endTime)
        } else {
            SonnetCreditsFrame(false, 1.0, 0.0, 0.0, 0.04, 0.965)
        }

        // Wait until first paragraph is within 0.35s lead-in
        val firstPara = prog.paragraphs.first()
        if (timeSec < firstPara.startTime - 0.35) return

        // Active paragraph index
        var activeParaIdx = 0
        for (i in prog.paragraphs.indices.reversed()) {
            if (timeSec >= prog.paragraphs[i].startTime) {
                activeParaIdx = i
                break
            }
        }

        // Track-swap fade-in alpha + intro lead-in fade
        val trackFade = SonnetMotion.clamp01((nowNs - trackFadeStartNs) / (TRACK_FADE_SEC * 1_000_000_000.0))
        val leadFade = if (timeSec < firstPara.startTime) {
            SonnetMotion.clamp01(1.0 - (firstPara.startTime - timeSec) / 0.35)
        } else {
            1.0
        }
        val masterAlpha = SonnetMotion.easeInOut(trackFade) * leadFade
        if (masterAlpha <= 0.003) return

        // Sample live 48-band FFT Beat FX
        val beatFx = SonnetBeatFx.sample(tuning.smartBeat, tuning.cameraIntensity.toDouble())

        // Compute world-space floating 16:9 PV stage anchored comfortably in front of camera
        val camera = event.camera
        val camYaw = camera.yRot()
        val camPitch = camera.xRot().coerceIn(-38f, 38f)
        if (!hasOrientation) {
            smoothedYaw = camYaw
            smoothedPitch = camPitch
            hasOrientation = true
        } else {
            val follow = 1f - exp(-dt * 4.2f)
            smoothedYaw += wrapDegrees(camYaw - smoothedYaw) * follow
            smoothedPitch += (camPitch - smoothedPitch) * follow
        }

        val yawRad = Math.toRadians(smoothedYaw.toDouble()).toFloat()
        val pitchRad = Math.toRadians(smoothedPitch.toDouble()).toFloat()
        billboardQuat.identity()
            .rotateY(-yawRad)
            .rotateX(pitchRad)
        val forward = Vector3f(0f, 0f, 1f).rotate(billboardQuat)
        val stageDist = distance.coerceIn(2.0f, 80.0f)
        val combinedSize = (size.coerceIn(0.15f, 16.0f) * tuning.stageScale.coerceIn(0.2f, 8.0f))
            .coerceIn(0.08f, 48.0f)
        val worldWidth = (10.5f * combinedSize) * (stageDist / 11.0f).coerceIn(0.35f, 6.0f)

        billboardMat.set(event.poseStack.last().pose())
        billboardMat.translate(forward.x * stageDist, forward.y * stageDist + 0.35f, forward.z * stageDist)
        // Orient billboard quad to face camera (+X right, +Y up, facing -forward)
        billboardQuat.identity()
            .rotateY(-yawRad + PI.toFloat())
            .rotateX(-pitchRad)
        billboardMat.rotate(billboardQuat)

        // Prepare canvas
        SonnetAtlas.beginFrame()
        canvas.begin(billboardMat, worldWidth)
        canvas.contrast = if (tuning.postProcessEnabled) tuning.postProcessContrast.toDouble() else 0.0
        canvas.lensDistortion = if (tuning.postProcessEnabled) tuning.postProcessLensDistortion.toDouble() else 0.0
        canvas.clipToStage = false

        val theme = currentTheme

        // Layer 1: Optional translucent editorial backdrop card
        if (tuning.backdrop && !tuning.showOnlyText) {
            val bgAlpha = (0.48 + shadow.coerceIn(0f, 1f) * 0.28) * masterAlpha
            canvas.fillRect(0.0, 0.0, STAGE_W, STAGE_H, theme.backgroundColor, bgAlpha)
            // Soft radial accent bloom in upper corner
            canvas.withBlend(SonnetBlendMode.ADDITIVE) {
                canvas.drawGlowDisc(STAGE_W * 0.22, STAGE_H * 0.26, STAGE_W * 0.42, theme.primaryColor, 0.07 * masterAlpha)
                canvas.drawGlowDisc(STAGE_W * 0.78, STAGE_H * 0.72, STAGE_W * 0.46, theme.accentColor, 0.06 * masterAlpha)
            }
        } else if (shadow > 0.05f) {
            // Subtle dark halo backing behind center so lyrics pop effortlessly against bright Minecraft sky!
            canvas.drawGlowDisc(HALF_W, HALF_H, STAGE_W * 0.48, theme.backgroundColor, shadow.toDouble().coerceIn(0.0, 1.0) * 0.22 * masterAlpha)
        }

        // Render active paragraph scene (with optional cross-paragraph overlap during exit transition)
        val scene = getOrBuildScene(prog, activeParaIdx, theme, fontScale)
        val visibleShotIdx = findActiveShotIndex(scene, timeSec)
        val transFrame = resolveSceneTransitionFrame(prog, scene, activeParaIdx, visibleShotIdx, timeSec, tuning.enableTransitions)

        val totalGlitch = max(transFrame.glitch, if (beatFx.active) beatFx.tear else 0.0)
        val totalGlitchSeed = if (beatFx.active && beatFx.tear > transFrame.glitch) beatFx.tearSeed else transFrame.glitchSeed
        val lyricAlpha = masterAlpha * transFrame.alpha * creditsFrame.lyricAlpha
        val totalBlur = transFrame.blur + creditsFrame.lyricBlur

        if (lyricAlpha > 0.003) {
            val activeShot = scene.shots[visibleShotIdx]
            canvas.glitchStrength = totalGlitch
            canvas.glitchSeed = totalGlitchSeed
            canvas.push()
            canvas.translate(HALF_W + transFrame.x * STAGE_W, HALF_H + transFrame.y * STAGE_H)
            canvas.rotate(transFrame.rotation)
            canvas.scale(transFrame.scale)
            canvas.translate(-HALF_W, -HALF_H)
            canvas.multiplyAlpha(lyricAlpha)

            if (totalBlur > 1.2) {
                canvas.drawBlurred(totalBlur.coerceAtMost(24.0)) { tapAlpha ->
                    canvas.push()
                    canvas.multiplyAlpha(tapAlpha)
                    renderShot(activeShot, timeSec, theme, tuning, beatFx, prog.paragraphs[activeParaIdx].kind)
                    canvas.pop()
                }
            } else {
                renderShot(activeShot, timeSec, theme, tuning, beatFx, prog.paragraphs[activeParaIdx].kind)
            }

            canvas.pop()
            canvas.glitchStrength = 0.0
        }

        // Layer 13a: Non-tracked asymmetric outer frame overlay (stays crisp during beat punch)
        SonnetDecorAndOverlays.renderFrameOverlay(canvas, STAGE_W, STAGE_H, tuning, theme, masterAlpha * (0.4 + 0.6 * creditsFrame.lyricAlpha))

        // Layer 13b: Optional translation subtitle bar pinned neatly along lower edge
        if (tuning.translation && creditsFrame.lyricAlpha > 0.05) {
            renderTranslationSubtitle(lines, timeSec, theme, masterAlpha * creditsFrame.lyricAlpha, fontScale)
        }

        // Layer 13c: End-credits editorial poster after final lyric
        if (creditsFrame.active) {
            canvas.push()
            canvas.multiplyAlpha(masterAlpha)
            SonnetDecorAndOverlays.renderCreditsPoster(
                canvas, STAGE_W, STAGE_H, theme,
                creditsMeta.title, creditsMeta.artist, creditsMeta.album,
                fontScale, creditsFrame,
            )
            canvas.pop()
        }

        // Layer 13d: Optional zero-shader PostProcess (vignette, grain, halftone)
        SonnetDecorAndOverlays.renderPostProcessOverlay(canvas, STAGE_W, STAGE_H, tuning, theme, timeSec, masterAlpha)

        // Single-RenderPass FIFO GPU upload & draw
        canvas.flush(event.renderTarget)
    }

    // --------------------------------------------------- Per-shot rendering

    private fun renderShot(
        view: BuiltShot,
        time: Double,
        theme: SonnetTheme,
        tuning: SonnetTuning,
        beatFx: SonnetBeatFx.Frame,
        paraKind: SonnetParagraphKind,
    ) {
        val shot = view.shot
        val progress = SonnetMotion.shotProgress(shot, time)
        val animScale = SonnetMotion.animationScale(theme)
        val motion = tuning.typographyMotion.toDouble() * animScale
        val camera = tuning.cameraIntensity.toDouble() * animScale
        val parallaxMult = tuning.depthParallax.toDouble().coerceIn(0.0, 2.0)

        val camFrame = SonnetMotion.shotMotionFrame(shot.kind, progress)

        // Smooth gap-tail momentum drift so long pauses stay alive
        val gapTime = max(0.0, time - shot.endTime)
        if (gapTime > 0.0) {
            val tailStart = SonnetMotion.shotMotionFrame(shot.kind, 0.8)
            val drift = (1.0 - exp(-gapTime * 0.4)) * 2.0
            camFrame.x += (camFrame.x - tailStart.x) * drift
            camFrame.y += (camFrame.y - tailStart.y) * drift
            camFrame.scale += (camFrame.scale - tailStart.scale) * drift
            camFrame.rotation += (camFrame.rotation - tailStart.rotation) * drift
        }

        // Subtle shake on energetic chorus / impact paragraphs
        val shakeInt = when {
            paraKind == SonnetParagraphKind.CHORUS || shot.kind == SonnetShotKind.TYPE_IMPACT -> 0.28
            paraKind == SonnetParagraphKind.LIFT || paraKind == SonnetParagraphKind.BREAK -> 0.14
            else -> 0.06
        } * tuning.cameraIntensity.toDouble()
        val shake = SonnetMotion.timelineShake(time, shakeInt)

        // Continuous breathing once reveal completes
        val bw = SonnetMotion.breathWeight(time, view.revealDoneTime)
        if (bw > 0.0) {
            val br = SonnetMotion.cameraBreath(time, view.breathPhase)
            camFrame.x += br.x * bw
            camFrame.y += br.y * bw
            camFrame.scale += br.scale * bw
            camFrame.rotation += br.rotation * bw
        }

        // Smoothed weighted camera focus following sung graphemes
        var focusX = HALF_W
        var focusY = HALF_H
        if (view.trackSegments.isNotEmpty()) {
            val focusTime = time.coerceIn(shot.startTime, shot.endTime)
            val smoothed = SonnetMotion.smoothedCameraFocus(focusTime, shot.startTime, shot.endTime) { ft ->
                val weights = SonnetMotion.focusWeights(view.focusRanges, ft)
                var fx = 0.0; var fy = 0.0
                for (i in view.trackSegments.indices) {
                    val seg = view.trackSegments[i]
                    val w = weights[i]
                    if (w <= 0.0001 || seg.trackBaseX.isEmpty()) continue
                    val p = SonnetMotion.segmentCameraFocus(seg.trackBaseX, seg.trackBaseY, seg.trackStartTimes, ft)
                    fx += p.x * w
                    fy += p.y * w
                }
                SonnetPoint2D(fx, fy)
            }
            focusX = smoothed.x
            focusY = smoothed.y
        }

        val pivotX = HALF_W + (focusX - HALF_W) * camera
        val pivotY = HALF_H + (focusY - HALF_H) * camera
        val baseCamScale = shot.camera.zoom * (1.0 + (camFrame.scale - 1.0) * camera)
        val camScale = if (beatFx.active) baseCamScale * beatFx.zoom else baseCamScale
        val camRot = (shot.camera.rotation + camFrame.rotation + shake.rotation) * camera + (if (beatFx.active) beatFx.rotation else 0.0)
        val camTx = HALF_W + (camFrame.x * STAGE_W + shake.x * STAGE_W) * camera
        val camTy = HALF_H + (camFrame.y * STAGE_H + shake.y * STAGE_H) * camera

        val mgLineAlpha = if (beatFx.active) SonnetBeatFx.resolveLineFlashAlpha(beatFx.lineLift) else 1.0
        val density = tuning.mgDensity.toDouble().coerceIn(0.0, 2.0)
        val mgAlpha = min(1.0, density) * mgLineAlpha

        // Compute MG enter & exit progress (mirrors sonnetShotMg.ts cue timing)
        val shotDur = max(0.05, shot.endTime - shot.startTime)
        val mgEnterDur = min(max(0.55, shotDur * 0.42), 1.45)
        val mgEnterP = SonnetMotion.easeExpoOut(SonnetMotion.clamp01((time - shot.startTime) / mgEnterDur))
        val mgExitStart = shot.endTime - min(0.32, shotDur * 0.18)
        val mgExitP = if (time > mgExitStart) SonnetMotion.clamp01((time - mgExitStart) / 0.38) else 0.0
        val mgMode = if (mgExitP > 0.01 && time < shot.endTime + 0.35) SonnetDrawMode.EXIT else SonnetDrawMode.ENTER
        val mgProg = if (mgMode == SonnetDrawMode.EXIT) mgExitP else mgEnterP

        canvas.push()
        canvas.translate(camTx, camTy)
        canvas.rotate(camRot)
        canvas.scale(camScale)
        canvas.translate(-pivotX, -pivotY)

        val showVisuals = !tuning.showOnlyText && density > 0.01

        // Layer 2: Background geometric HUD frame (8 variants)
        if (showVisuals && tuning.showBackgroundMg && !view.bgHudGraphics.isEmpty()) {
            canvas.push()
            canvas.translate(HALF_W, HALF_H)
            view.bgHudGraphics.render(canvas, mgProg, mgMode, mgAlpha * 0.85)
            canvas.pop()
        }

        // Layer 3: Floating particle decor & vector icons (0.4x depth parallax + gentle swim spin)
        if (showVisuals && tuning.showBackgroundDecor && view.decorParticles.isNotEmpty()) {
            val px = (camFrame.x * STAGE_W + shake.x * STAGE_W) * camera * 0.4 * parallaxMult
            val py = (camFrame.y * STAGE_H + shake.y * STAGE_H) * camera * 0.4 * parallaxMult
            val onsetK = if (beatFx.active) SonnetBeatFx.resolveIconOnsetPop(time, shot.cues) else 0.0
            canvas.push()
            canvas.translate(HALF_W + px, HALF_H + py)
            canvas.rotate((time - shot.startTime) * 0.05)
            canvas.scale(1.0 + (camFrame.scale - 1.0) * 0.3)
            SonnetDecorAndOverlays.renderBackgroundDecor(
                canvas, view.decorParticles, time, shot.startTime, shot.endTime,
                density = density,
                onsetPopActive = beatFx.active,
                onsetK = onsetK,
                smoothedAudio = SonnetBeatFx.currentSmoothedIconAudio(),
            )
            canvas.pop()
        }

        // Layer 4: Giant decorative echo typography
        if (tuning.showGiantDecorativeText) {
            for (seg in view.segments) {
                if (!seg.isGiantDecor) continue
                for (g in seg.glyphs) {
                    if (time < g.startTime) continue
                    val gp = SonnetMotion.segmentProgress(g.startTime, g.settleTime, time)
                    val off = (1.0 - gp) * motion
                    val sc = 0.88 + gp * 0.12
                    val gx = g.baseX + g.enterX * off
                    val gy = g.baseY + g.enterY * off
                    val px = (camFrame.x * STAGE_W + shake.x * STAGE_W) * camera * g.zDepth * 2.5 * parallaxMult
                    val py = (camFrame.y * STAGE_H + shake.y * STAGE_H) * camera * g.zDepth * 2.5 * parallaxMult
                    val ds = 1.0 + g.zDepth * 0.45 * parallaxMult
                    canvas.push()
                    canvas.translate(gx + px, gy + py)
                    canvas.rotate(g.finalRotation + g.entryRotation * off)
                    canvas.scale(sc * ds)
                    canvas.drawGlyphCentered(g.char, 0.0, 0.0, g.fontSize, g.style, g.color, g.baseAlpha * (0.16 + gp * 0.84))
                    canvas.pop()
                }
            }
        }

        // Layer 5: Upright counter-rotated fixed editorial geometry (8 variants + analytical hatching)
        if (showVisuals && tuning.showFixedGeo && view.fixedGeoParts.isNotEmpty()) {
            canvas.push()
            canvas.translate(HALF_W, HALF_H)
            canvas.rotate(-camRot) // Stay strictly upright regardless of camera tilt!
            for (part in view.fixedGeoParts) {
                part.render(canvas, mgProg, mgMode, mgAlpha * 0.9)
            }
            canvas.pop()
        }

        // Layer 6: Primary animated shot motion-graphics (all 100 geoVariants 0..99!)
        if (showVisuals && tuning.showBackgroundMg && !view.geoGraphics.isEmpty()) {
            canvas.push()
            canvas.translate(HALF_W, HALF_H)
            canvas.rotate(view.geoRotation)
            view.geoGraphics.render(canvas, mgProg, mgMode, mgAlpha * 0.92)
            canvas.pop()
        }

        // Layer 7: Behind-text fixed geometric print motifs (7 variants)
        if (showVisuals && tuning.showFixedGeo) {
            for (seg in view.segments) {
                val tfg = seg.textFixedGeo ?: continue
                if (time < tfg.startTime) continue
                val p = SonnetMotion.segmentProgress(tfg.startTime, tfg.settleTime, time)
                SonnetDecorAndOverlays.renderTextFixedGeo(canvas, tfg, p * mgLineAlpha)
            }
        }

        // Layer 8: Unclosed animated corner-ornament frames (4 variants)
        if (showVisuals && tuning.showFixedGeo) {
            for (seg in view.segments) {
                val fd = seg.frameDecor ?: continue
                SonnetDecorAndOverlays.renderFrameDecor(canvas, fd, time, mgLineAlpha)
            }
        }

        // Layer 9: Rhythm-game lead-in star trails & silk threads
        if (showVisuals && tuning.showGuide) {
            canvas.withBlend(SonnetBlendMode.ADDITIVE) {
                for (seg in view.segments) {
                    val gd = seg.guide ?: continue
                    SonnetDecorAndOverlays.renderGuide(canvas, gd, time, 0.92)
                }
            }
        }

        // Layer 10: Additive soft glyph glow halos (flared on downbeats!)
        val haloLayerAlpha = if (beatFx.active) {
            min(1.0, view.haloBaseAlpha + (1.0 - view.haloBaseAlpha) * beatFx.flare)
        } else {
            view.haloBaseAlpha
        }
        if (haloLayerAlpha > 0.01 && !tuning.showOnlyText) {
            canvas.withBlend(SonnetBlendMode.ADDITIVE) {
                for (seg in view.segments) {
                    if (seg.isGiantDecor) continue
                    val isImpactEmph = SonnetTypography.isEmphasisRole(seg.role) && shot.kind == SonnetShotKind.TYPE_IMPACT
                    for (g in seg.glyphs) {
                        if (g.isStaff || g.glowStyle == null || time < g.startTime) continue
                        val gp = SonnetMotion.segmentProgress(g.startTime, g.settleTime, time)
                        val off = (1.0 - gp) * motion
                        val sc = if (isImpactEmph) 0.52 + gp * 0.48 else 0.86 + gp * 0.14
                        val ha = (1.0 - gp * 0.28) * haloLayerAlpha * g.baseAlpha
                        if (ha <= 0.004) continue
                        canvas.push()
                        canvas.translate(g.baseX + g.enterX * off, g.baseY + g.enterY * off)
                        canvas.rotate(g.finalRotation + g.entryRotation * off)
                        canvas.scale(sc * (1.08 - gp * 0.08))
                        canvas.drawGlyphCentered(g.char, 0.0, 0.0, g.fontSize, g.glowStyle, g.glowColor, ha)
                        canvas.pop()
                    }
                }
            }
        }

        // Layer 11: Hero chromatic aberration split & semi-hero echo ghosts
        if (!tuning.showOnlyText) {
            val rgbShiftBoost = if (tuning.postProcessEnabled) tuning.postProcessRgbShift.toDouble() * 4.5 else 0.0
            canvas.withBlend(SonnetBlendMode.ADDITIVE) {
                for (seg in view.segments) {
                    if (seg.isGiantDecor) continue
                    val isImpactEmph = SonnetTypography.isEmphasisRole(seg.role) && shot.kind == SonnetShotKind.TYPE_IMPACT
                    for (g in seg.glyphs) {
                        if (g.isStaff || time < g.startTime) continue
                        val gp = SonnetMotion.segmentProgress(g.startTime, g.settleTime, time)
                        val off = (1.0 - gp) * motion
                        val sc = if (isImpactEmph) 0.52 + gp * 0.48 else 0.86 + gp * 0.14
                        val coreA = (0.16 + gp * 0.84) * g.baseAlpha
                        val px = (camFrame.x * STAGE_W + shake.x * STAGE_W) * camera * g.zDepth * 2.5 * parallaxMult
                        val py = (camFrame.y * STAGE_H + shake.y * STAGE_H) * camera * g.zDepth * 2.5 * parallaxMult
                        val ds = 1.0 + g.zDepth * 0.45 * parallaxMult
                        val gx = g.baseX + g.enterX * off + px
                        val gy = g.baseY + g.enterY * off + py
                        val rot = g.finalRotation + g.entryRotation * off

                        // Chromatic aberration split (starts wide on impact, merges 1.0 -> 0.2)
                        val caBase = g.caOffset + rgbShiftBoost
                        if (caBase > 0.2) {
                            val mergeEased = SonnetMotion.easeInOut(gp)
                            val curOff = caBase * (1.0 - mergeEased * 0.8)
                            canvas.push()
                            canvas.translate(gx, gy)
                            canvas.rotate(rot)
                            canvas.scale(sc * ds)
                            canvas.drawGlyphCentered(g.char, -curOff, curOff * 0.5, g.fontSize, g.style, g.caCyanColor, coreA * 0.34)
                            canvas.drawGlyphCentered(g.char, curOff, -curOff * 0.5, g.fontSize, g.style, g.caRedColor, coreA * 0.34)
                            canvas.pop()
                        }

                        // Semi-hero echo ghosts (normal-axis one-shot split)
                        if (g.ghosts.isNotEmpty() && g.ghostDuration > 0.0) {
                            val ep = SonnetMotion.clamp01((time - g.startTime) / g.ghostDuration)
                            if (ep > 0.0 && ep < 1.0) {
                                val env = if (ep <= 0.2) ep / 0.2 else (1.0 - (ep - 0.2) / 0.8).pow(2.0)
                                val spread = 1.0 - (1.0 - ep).pow(3.0)
                                canvas.push()
                                canvas.translate(gx, gy)
                                canvas.rotate(rot)
                                canvas.scale(sc * ds)
                                for (gh in g.ghosts) {
                                    canvas.drawGlyphCentered(g.char, gh.dirX * spread, gh.dirY * spread, g.fontSize, g.style, gh.color, env * gh.alphaBase)
                                }
                                canvas.pop()
                            }
                        }
                    }
                }
            }
        }

        // Layer 12: Core kinetic typography glyphs + La Folia 22-note musical staff
        for (seg in view.segments) {
            if (seg.isGiantDecor) continue
            val isImpactEmph = SonnetTypography.isEmphasisRole(seg.role) && shot.kind == SonnetShotKind.TYPE_IMPACT
            for (g in seg.glyphs) {
                if (time < g.startTime) continue
                val gp = SonnetMotion.segmentProgress(g.startTime, g.settleTime, time)
                val off = (1.0 - gp) * motion
                val sc = if (isImpactEmph) 0.52 + gp * 0.48 else 0.86 + gp * 0.14
                val coreA = (0.16 + gp * 0.84) * g.baseAlpha
                val px = (camFrame.x * STAGE_W + shake.x * STAGE_W) * camera * g.zDepth * 2.5 * parallaxMult
                val py = (camFrame.y * STAGE_H + shake.y * STAGE_H) * camera * g.zDepth * 2.5 * parallaxMult
                val ds = 1.0 + g.zDepth * 0.45 * parallaxMult
                val gx = g.baseX + g.enterX * off + px
                val gy = g.baseY + g.enterY * off + py
                val rot = g.finalRotation + g.entryRotation * off

                if (g.isStaff) {
                    if (!tuning.showOnlyText) {
                        SonnetDecorAndOverlays.renderLaFoliaStaff(
                            canvas, gx, gy, rot, STAGE_W, g.fontSize, theme, time, shot.startTime, coreA,
                        )
                    }
                } else {
                    canvas.push()
                    canvas.translate(gx, gy)
                    canvas.rotate(rot)
                    canvas.scale(sc * ds)
                    // Soft dark drop-outline offset so bright glyphs remain razor-legible against daylight skies
                    if (g.baseAlpha > 0.35) {
                        canvas.drawGlyphCentered(g.char, 2.2, 2.8, g.fontSize, g.style, theme.backgroundColor, coreA * 0.28)
                    }
                    canvas.drawGlyphCentered(g.char, 0.0, 0.0, g.fontSize, g.style, g.color, coreA)
                    canvas.pop()
                }
            }
        }

        canvas.pop()
    }

    // --------------------------------------------------- Translation subtitle bar

    private fun renderTranslationSubtitle(
        lines: List<LyricLine>,
        timeSec: Double,
        theme: SonnetTheme,
        alpha: Double,
        fontScale: Double,
    ) {
        val timeMs = (timeSec * 1000.0).toLong()
        var active: LyricLine? = null
        for (i in lines.indices.reversed()) {
            if (lines[i].timeMs <= timeMs) {
                active = lines[i]
                break
            }
        }
        val trans = active?.translation?.trim().orEmpty()
        if (trans.isEmpty()) return
        val subSize = SonnetMotion.clamp(28.0 * fontScale, 20.0, 42.0)
        val y = STAGE_H - 64.0
        val w = SonnetAtlas.measureText(trans, subSize, isHeavy = false)
        // Subtle pill wash behind translation text for legibility
        canvas.fillRect(HALF_W - w * 0.5 - 24.0, y - subSize * 0.68, w + 48.0, subSize * 1.36, theme.backgroundColor, 0.34 * alpha)
        canvas.drawText(trans, HALF_W, y, subSize, SonnetGlyphStyle.REGULAR, theme.secondaryColor, 0.90 * alpha, anchorX = 0.5, anchorY = 0.5)
    }

    // --------------------------------------------------- Scene builder (cached LRU)

    private fun getOrBuildScene(prog: SonnetProgram, index: Int, theme: SonnetTheme, fontScale: Double): BuiltScene {
        return sceneCache.getOrPut(index) {
            buildParagraphScene(prog, index, prog.paragraphs[index], theme, fontScale)
        }
    }

    private fun buildParagraphScene(
        prog: SonnetProgram,
        index: Int,
        paragraph: SonnetParagraph,
        theme: SonnetTheme,
        fontScale: Double,
    ): BuiltScene {
        val baseFontSize = SonnetMotion.clamp(min(STAGE_W, STAGE_H) * 0.088 * fontScale, 52.0, 132.0)
        val isChorus = paragraph.kind == SonnetParagraphKind.CHORUS
        val glowStrength = SonnetMotion.resolveGlowColorStrength(theme.accentColor)
        val haloBaseAlpha = (0.32 + glowStrength * 0.28).coerceIn(0.24, 0.62)

        val lineBySourceIndex = paragraph.lines.associateBy { it.sourceIndex }
        val builtShots = paragraph.shots.mapIndexed { shotIdx, shot ->
            val shotSeed = SonnetRandom.hashSeed("${prog.seed}:${paragraph.id}:${shot.id}:$shotIdx")
            val lineGroups = shot.lineIndices.asList().mapNotNull { li -> lineBySourceIndex[li]?.segments }
            val flatSegs = lineGroups.flatten()

            // Primary shot typography layout (all 7 shot kinds + sub-variants + giant echoes)
            val placements = SonnetTypography.resolveLayout(
                lines = lineGroups,
                shotKind = shot.kind,
                width = STAGE_W,
                height = STAGE_H,
                baseFontSize = baseFontSize,
                measureText = { text, fs, heavy -> SonnetAtlas.measureText(text, fs, heavy) },
            )

            // Primary shot MG graphics (all 100 geoVariants 0..99!)
            val geoVariant = SonnetMgCore.resolveGeoVariant(shotSeed)
            val geoRotation = SonnetMgCore.resolveGeoRotation(geoVariant, shotSeed)
            val radius = min(STAGE_W, STAGE_H) * (if (shot.kind == SonnetShotKind.TYPE_IMPACT) 0.42 else 0.34)
            val geoGfx = SonnetAnimatedGraphics(shotSeed xor 0x47454F31L)
            val mgCtx = SonnetMgContext(
                target = geoGfx,
                variant = geoVariant,
                radius = radius,
                width = STAGE_W,
                height = STAGE_H,
                seed = shotSeed,
                primary = theme.primaryColor,
                secondary = theme.secondaryColor,
            )
            SonnetMgCore.drawShotGeo(mgCtx)

            // Background HUD frame (8 variants)
            val bgHudGfx = SonnetAnimatedGraphics(shotSeed xor 0x48554430L)
            val hudVariant = SonnetMgCore.resolveBackgroundMgVariant(shotSeed)
            SonnetMgCore.drawBackgroundMgHud(bgHudGfx, hudVariant, STAGE_W, STAGE_H, shotSeed, theme.primaryColor, theme.secondaryColor)

            // Upright fixed editorial framing (8 variants + analytical hatching)
            val fixedVar = SonnetMgCore.resolveFixedGeoVariant(shotSeed)
            val fixedParts = SonnetMgCore.buildFixedGeo(fixedVar, radius * 0.96, shotSeed, theme.primaryColor, theme.secondaryColor)

            // Floating particle decor & vector icons (6 arrangements)
            val decorParticles = SonnetDecorAndOverlays.buildBackgroundDecor(
                shot.kind, STAGE_W, STAGE_H, shotSeed, theme.primaryColor, theme.secondaryColor,
            )

            // Segments, glyphs, guides, frameDecor & textFixedGeo
            val builtSegs = ArrayList<BuiltSegment>(placements.size)
            for ((pIdx, pl) in placements.withIndex()) {
                val seg = flatSegs.getOrNull(pl.segmentIndex) ?: continue
                val segSeed = SonnetRandom.hashSeed("${shot.id}:$pIdx:${seg.text}:${seg.startOffset}")
                val isDecor = pl.role == SonnetSegmentRole.DECORATION
                val isHero = pl.role == SonnetSegmentRole.HERO
                val isSemiHero = pl.role == SonnetSegmentRole.SEMI_HERO
                val isEmphasis = isHero || isSemiHero
                val fs = baseFontSize * pl.fontScale

                // Virtual interlude note `♪` -> La Folia 22-note D-minor 3/4 musical staff!
                if (seg.text == "♪" && !isDecor) {
                    val staffGlyph = BuiltGlyph(
                        char = "♪",
                        fontSize = baseFontSize,
                        style = SonnetGlyphStyle.REGULAR,
                        glowStyle = null,
                        color = theme.primaryColor,
                        glowColor = theme.accentColor,
                        baseAlpha = 0.95,
                        baseX = pl.x,
                        baseY = pl.y,
                        enterX = pl.enterX,
                        enterY = pl.enterY,
                        entryRotation = 0.0,
                        finalRotation = pl.rotation,
                        startTime = shot.startTime,
                        settleTime = shot.startTime + 0.55,
                        zDepth = 0.0,
                        caOffset = 0.0,
                        caCyanColor = 0x00FFFF,
                        caRedColor = 0xFF2A6D,
                        ghosts = emptyList(),
                        ghostDuration = 0.0,
                        isStaff = true,
                    )
                    builtSegs.add(
                        BuiltSegment(
                            role = pl.role,
                            isGiantDecor = false,
                            glyphs = listOf(staffGlyph),
                            trackBaseX = doubleArrayOf(pl.x),
                            trackBaseY = doubleArrayOf(pl.y),
                            trackStartTimes = doubleArrayOf(shot.startTime),
                            guide = null,
                            frameDecor = null,
                            textFixedGeo = null,
                        )
                    )
                    continue
                }

                val isHeavy = isEmphasis || isDecor
                val style = when {
                    isDecor -> if (SonnetRandom.posMod(segSeed, 2) == 0) SonnetGlyphStyle.OUTLINE else SonnetGlyphStyle.HEAVY
                    isHeavy -> SonnetGlyphStyle.HEAVY
                    else -> SonnetGlyphStyle.REGULAR
                }
                val glowStyle = if (isDecor) null else SonnetGlyphStyle.GLOW
                val glyphColor = when {
                    isDecor -> if (SonnetRandom.posMod(segSeed, 3) == 0) theme.accentColor else theme.secondaryColor
                    isHero -> if (isChorus || shot.kind == SonnetShotKind.TYPE_IMPACT) theme.accentColor else theme.primaryColor
                    isSemiHero -> SonnetMotion.mixRgb(theme.primaryColor, theme.accentColor, 0.42)
                    pl.role == SonnetSegmentRole.SUPPORT -> theme.primaryColor
                    else -> theme.secondaryColor
                }
                val glowColor = when {
                    isHero -> theme.accentColor
                    isSemiHero -> SonnetMotion.mixRgb(theme.accentColor, theme.primaryColor, 0.45)
                    else -> theme.primaryColor
                }
                val baseAlpha = when {
                    isDecor -> if (style == SonnetGlyphStyle.OUTLINE) 0.16 else 0.085
                    pl.role == SonnetSegmentRole.SUPPORT -> 0.90
                    else -> 0.98
                }

                val randA = SonnetRandom.hash01(segSeed, 1, 0x1337L)
                val randB = SonnetRandom.hash01(segSeed, 2, 0x7331L)
                val zDepth = SonnetMotion.segmentDepth(pl.role, randA, randB)

                val glyphPlacements = SonnetTypography.buildGlyphLayout(
                    segment = seg,
                    placement = pl,
                    fontSize = fs,
                    shotStartTime = shot.startTime,
                    shotEndTime = shot.endTime,
                    measureGlyph = { ch -> SonnetAtlas.measureText(ch, fs, isHeavy) },
                )

                val caOffset = if (isHero && !isDecor) {
                    SonnetMotion.clamp(fs * (if (isChorus || shot.kind == SonnetShotKind.TYPE_IMPACT) 0.095 else 0.06), 3.0, 12.0)
                } else {
                    0.0
                }
                val ghosts = if (isSemiHero && !isDecor) {
                    val dist = SonnetMotion.clamp(fs * 0.44, 16.0, 54.0)
                    val nAng = pl.rotation + (if (pl.layoutDirection == SonnetLayoutDirection.VERTICAL) 0.0 else PI * 0.5)
                    val nx = cos(nAng) * dist
                    val ny = sin(nAng) * dist
                    listOf(
                        EchoGhost(nx, ny, 0.34, theme.accentColor),
                        EchoGhost(-nx, -ny, 0.24, theme.secondaryColor),
                    )
                } else {
                    emptyList()
                }
                val ghostDur = if (ghosts.isNotEmpty()) 0.56 else 0.0

                val builtGlyphs = glyphPlacements.map { gp ->
                    BuiltGlyph(
                        char = gp.char,
                        fontSize = fs,
                        style = style,
                        glowStyle = glowStyle,
                        color = glyphColor,
                        glowColor = glowColor,
                        baseAlpha = baseAlpha,
                        baseX = gp.baseX,
                        baseY = gp.baseY,
                        enterX = gp.enterX,
                        enterY = gp.enterY,
                        entryRotation = gp.entryRotation,
                        finalRotation = pl.rotation,
                        startTime = gp.startTime,
                        settleTime = gp.settleTime,
                        zDepth = zDepth,
                        caOffset = caOffset,
                        caCyanColor = 0x22F5FF,
                        caRedColor = SonnetMotion.mixRgb(0xFF2A6D, theme.accentColor, 0.3),
                        ghosts = ghosts,
                        ghostDuration = ghostDur,
                        isStrokeDecor = isDecor && style == SonnetGlyphStyle.OUTLINE,
                    )
                }

                val firstGlyphStart = builtGlyphs.firstOrNull()?.startTime ?: seg.startTime
                val guide = if (!isDecor && (isEmphasis || SonnetRandom.posMod(segSeed, 3) == 0)) {
                    SonnetDecorAndOverlays.buildGuide(seg, pl, theme, fs, firstGlyphStart)
                } else null
                val frameDecor = SonnetDecorAndOverlays.buildFrameDecor(
                    seg, pl, theme, fs, shot.startTime, shot.endTime, firstGlyphStart,
                )
                val textFixedGeo = if (!isDecor && (isEmphasis || SonnetRandom.posMod(segSeed, 4) == 0)) {
                    SonnetDecorAndOverlays.buildTextFixedGeo(
                        segSeed, pl.x, pl.y, isChorus || isHero, fs, STAGE_W, theme,
                        firstGlyphStart, builtGlyphs.firstOrNull()?.settleTime ?: (firstGlyphStart + 0.5),
                    )
                } else null

                builtSegs.add(
                    BuiltSegment(
                        role = pl.role,
                        isGiantDecor = isDecor,
                        glyphs = builtGlyphs,
                        trackBaseX = DoubleArray(builtGlyphs.size) { builtGlyphs[it].baseX },
                        trackBaseY = DoubleArray(builtGlyphs.size) { builtGlyphs[it].baseY },
                        trackStartTimes = DoubleArray(builtGlyphs.size) { builtGlyphs[it].startTime },
                        guide = guide,
                        frameDecor = frameDecor,
                        textFixedGeo = textFixedGeo,
                    )
                )
            }

            var trackSegs = builtSegs.filter { !it.isGiantDecor && it.trackBaseX.isNotEmpty() }
            if (trackSegs.isEmpty()) trackSegs = builtSegs.filter { it.trackBaseX.isNotEmpty() }
            val focusRanges = trackSegs.map { s ->
                SonnetFocusTimeRange(
                    s.trackStartTimes.firstOrNull() ?: shot.startTime,
                    s.trackStartTimes.lastOrNull() ?: shot.endTime,
                )
            }
            val revealDone = trackSegs.maxOfOrNull { it.trackStartTimes.lastOrNull() ?: shot.endTime } ?: shot.endTime

            BuiltShot(
                shot = shot,
                seed = shotSeed,
                geoVariant = geoVariant,
                geoRotation = geoRotation,
                geoGraphics = geoGfx,
                bgHudGraphics = bgHudGfx,
                fixedGeoParts = fixedParts,
                decorParticles = decorParticles,
                segments = builtSegs,
                trackSegments = trackSegs,
                focusRanges = focusRanges,
                revealDoneTime = revealDone,
                haloBaseAlpha = haloBaseAlpha,
                isChorus = isChorus,
                breathPhase = (SonnetRandom.posMod(SonnetRandom.hashSeed(shot.id), 1024) / 1024.0) * PI * 2.0,
            )
        }

        return BuiltScene(
            paragraphIndex = index,
            paragraph = paragraph,
            shots = builtShots,
            transitionSeed = SonnetRandom.hashSeed("${prog.seed}:${paragraph.id}:transition-frame"),
        )
    }

    private fun findActiveShotIndex(scene: BuiltScene, time: Double): Int {
        for (i in scene.shots.indices.reversed()) {
            if (time >= scene.shots[i].shot.startTime) return i
        }
        return 0
    }

    private fun resolveSceneTransitionFrame(
        prog: SonnetProgram,
        scene: BuiltScene,
        index: Int,
        visibleShotIndex: Int,
        time: Double,
        enabled: Boolean,
    ): SonnetSceneTransitionFrame {
        val prevTrans = if (index > 0) prog.paragraphs[index - 1].transitionOut else null
        val enterDur = if (prevTrans != null) (prevTrans.endTime - prevTrans.startTime).coerceIn(0.16, 0.30) else 0.0
        val entering = enabled && prevTrans != null && time >= scene.paragraph.startTime && time <= scene.paragraph.startTime + enterDur
        val paraFrame = if (entering && prevTrans != null) {
            SonnetMotion.resolveEnterTransitionFrame(prevTrans.kind, time - scene.paragraph.startTime, enterDur, true, scene.transitionSeed)
        } else {
            SonnetMotion.resolveExitTransitionFrame(scene.paragraph, time, enabled, scene.transitionSeed)
        }
        val shotFrame = SonnetMotion.resolveShotTransitionFrame(scene.paragraph.shots, visibleShotIndex, time, enabled, scene.transitionSeed)
        return if (shotFrame !== SonnetMotion.IDLE_TRANSITION_FRAME) shotFrame else paraFrame
    }

    // --------------------------------------------------- Palette derivation

    private fun defaultTheme() = SonnetTheme(
        name = "Sonnet Ivory",
        description = "Editorial ivory, blossom accent, cool slate secondary",
        backgroundColor = 0x10131C,
        primaryColor = 0xF5F2EC,
        accentColor = 0xFF7EA8,
        secondaryColor = 0xB8C7E0,
    )

    private fun deriveTheme(
        song: Song,
        coverDominantArgb: Int,
        mode: ModuleMusic.LyricColorMode,
        customArgb: Int,
        activeArgb: Int,
        activeHighlight: Boolean,
    ): SonnetTheme {
        val domRgb = coverDominantArgb and 0xFFFFFF
        val hasCover = domRgb != 0 && domRgb != 0x1E1E24
        val presetAccent: Int
        val presetSecondary: Int
        val presetBg: Int
        val presetPrimary: Int

        if (hasCover) {
            val hsb = Color.RGBtoHSB((domRgb ushr 16) and 0xFF, (domRgb ushr 8) and 0xFF, domRgb and 0xFF, null)
            val hue = hsb[0]
            val sat = hsb[1].coerceIn(0.32f, 0.88f)
            presetAccent = Color.HSBtoRGB(hue, (sat * 1.12f).coerceIn(0.45f, 0.90f), 0.98f) and 0xFFFFFF
            presetSecondary = Color.HSBtoRGB((hue + 0.08f) % 1.0f, (sat * 0.42f).coerceIn(0.14f, 0.42f), 0.92f) and 0xFFFFFF
            presetPrimary = Color.HSBtoRGB(hue, (sat * 0.14f).coerceIn(0.03f, 0.14f), 0.98f) and 0xFFFFFF
            presetBg = Color.HSBtoRGB(hue, (sat * 0.55f).coerceIn(0.18f, 0.48f), 0.10f) and 0xFFFFFF
        } else {
            val seedHue = (SonnetRandom.posMod(SonnetRandom.hashSeed("${song.id}:${song.name}"), 360)) / 360.0f
            presetAccent = Color.HSBtoRGB(seedHue, 0.58f, 0.98f) and 0xFFFFFF
            presetSecondary = Color.HSBtoRGB((seedHue + 0.11f) % 1.0f, 0.28f, 0.91f) and 0xFFFFFF
            presetPrimary = 0xF7F4EE
            presetBg = Color.HSBtoRGB(seedHue, 0.30f, 0.10f) and 0xFFFFFF
        }

        val customRgb = customArgb and 0xFFFFFF
        val activeRgb = activeArgb and 0xFFFFFF
        val primary = when (mode) {
            ModuleMusic.LyricColorMode.PRESET -> presetPrimary
            ModuleMusic.LyricColorMode.BLEND -> SonnetMotion.mixRgb(presetPrimary, customRgb, 0.50)
            ModuleMusic.LyricColorMode.SOLID -> customRgb
        }
        val accent = when (mode) {
            ModuleMusic.LyricColorMode.PRESET -> if (activeHighlight) SonnetMotion.mixRgb(presetAccent, activeRgb, 0.35) else presetAccent
            ModuleMusic.LyricColorMode.BLEND -> SonnetMotion.mixRgb(presetAccent, activeRgb, 0.62)
            ModuleMusic.LyricColorMode.SOLID -> if (activeHighlight) activeRgb else customRgb
        }
        val secondary = when (mode) {
            ModuleMusic.LyricColorMode.PRESET -> presetSecondary
            ModuleMusic.LyricColorMode.BLEND -> SonnetMotion.mixRgb(presetSecondary, customRgb, 0.40)
            ModuleMusic.LyricColorMode.SOLID -> SonnetMotion.mixRgb(customRgb, accent, 0.35)
        }
        return SonnetTheme(
            name = "Sonnet Cover",
            description = "Derived from ${song.name}",
            backgroundColor = presetBg,
            primaryColor = primary,
            accentColor = accent,
            secondaryColor = secondary,
        )
    }

    // --------------------------------------------------- Helpers

    private fun computeLyricHash(lines: List<LyricLine>): Int {
        var h = lines.size * 31
        val step = max(1, lines.size / 12)
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            h = h * 31 + (l.timeMs xor (l.timeMs ushr 32)).toInt()
            h = h * 31 + l.text.hashCode()
            h = h * 31 + l.words.size
            i += step
        }
        return h
    }

    private fun computePaletteHash(
        coverDom: Int,
        mode: ModuleMusic.LyricColorMode,
        custom: Int,
        active: Int,
        highlight: Boolean,
    ): Int {
        var h = coverDom
        h = h * 31 + mode.ordinal
        h = h * 31 + custom
        h = h * 31 + active
        h = h * 31 + if (highlight) 1 else 0
        return h
    }

    private fun wrapDegrees(deg: Float): Float {
        var d = deg % 360f
        if (d >= 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }
}
