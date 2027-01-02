/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 *
 * LiquidBounce is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * LiquidBounce is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LiquidBounce. If not, see <https://www.gnu.org/licenses/>.
 */
@file:Suppress("TooManyFunctions", "MagicNumber", "LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth", "LargeClass")

package net.ccbluex.liquidbounce.ui.vangogh

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.config.ConfigSystem
import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleClickGui
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.ui.clickgui.world3d.Surface3D
import net.ccbluex.liquidbounce.ui.clickgui.world3d.World3dCamera
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.events.GuiEventListener
import net.minecraft.client.gui.narration.NarratableEntry
import net.minecraft.client.gui.narration.NarrationElementOutput
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.input.PreeditEvent
import net.minecraft.network.chat.Component
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 3D Impasto *Starry Night* ("星月夜") ClickGUI screen recreating `video梵高ui.mp4`:
 * - Multi-plane hardware perspective-correct 3D projection (`World3dCamera` + `Surface3D`)
 * - Detached sculpted 3D Crescent Moon Dock with gliding Swirling Golden Impasto Halo Ring
 * - Real-time GPU impasto brushstroke flow, multi-depth relief parallax, twinkling stars,
 *   moon halo, Saint-Rémy village candlelight flicker, 3 palettes (`Starry Cobalt`,
 *   `Midnight Cypress`, `Iris Twilight`), and `⏻` Nocturne night-dimming
 * - All 4 signature transitions: `👁` Zen Artwork Preview, `⤡` Dock Collapse,
 *   `↺` Clockwise Impasto Vortex Unfurl, and `—` Comet-Ribbon + Starlight Iris Portal
 *   to/from the Draggable Golden Star Medallion Orb.
 */
class VanGoghClickGuiScreen : Screen(Component.literal("VanGogh Starry Night")) {

    companion object {
        // Canonical design resolution matching extracted Starry Night RGBA assets (1243x631 + 246x583)
        private const val DESIGN_CANVAS_W = 1243f
        private const val DESIGN_CANVAS_H = 631f
        private const val DESIGN_CRESCENT_W = 246f
        private const val DESIGN_CRESCENT_H = 583f

        // Relative offset of Detached Crescent Moon top-left from Main Canvas top-left in docked state
        private const val DOCKED_REL_X = -66f
        private const val DOCKED_REL_Y = 25f

        // Exact 7 Crescent Moon Dock Slot UVs measured along the crescent spine
        private val DOCK_SLOT_UV = arrayOf(
            floatArrayOf(0.510f, 0.155f), // 0: 🔍 Search
            floatArrayOf(0.374f, 0.270f), // 1: ⊞ All
            floatArrayOf(0.307f, 0.385f), // 2: 📈 Stats
            floatArrayOf(0.293f, 0.500f), // 3: 🖼️ Scene
            floatArrayOf(0.266f, 0.615f), // 4: 🌊 Motion
            floatArrayOf(0.352f, 0.730f), // 5: 🎵 Audio
            floatArrayOf(0.459f, 0.845f), // 6: 🎨 Palette
        )
    }

    private data class UiHitRegion(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val button: Int = -1, // -1=any, 0=left, 1=right
        val action: (Int, Float, Float) -> Unit,
    ) {
        fun contains(px: Float, py: Float): Boolean = px >= x && px <= x + w && py >= y && py <= y + h
    }

    private val particles = VanGoghShaderDraw.SkyParticleSystem()
    private val settingsDrawer = VanGoghSettingsDrawer()

    private var lastFrameNs: Long = System.nanoTime()
    private var animClockSec: Float = 0f

    // Smooth 3D cursor tilt
    private var smoothTiltX: Float = 0f
    private var smoothTiltY: Float = 0f
    private var prevMouseX: Float = -1f
    private var prevMouseY: Float = -1f

    // Gliding active ring along Crescent Moon spine (continuous slot index 0f..6f)
    private var ringSlotPos: Float = VanGoghState.activeTab.dockSlot.toFloat()

    // Smooth mode transitions
    private var zenAnim: Float = if (VanGoghState.zenMode) 1f else 0f          // 0=normal, 1=Zen pure artwork
    private var collapseAnim: Float = if (VanGoghState.dockCollapsed) 1f else 0f // 0=docked, 1=crescent tucked

    // Impasto Vortex Unfurl (`↺`): phase 0=idle(open), 1=collapsing to seed, 2=unfurling outward
    private var vortexPhase: Int = 2
    private var vortexProgress: Float = 0.04f

    // Minimize / Restore Portal (`—`):
    // portalAnim: 1f = full window open, 0f = minimized into Draggable Golden Star Medallion Orb
    private var portalAnim: Float = if (VanGoghState.minimizedToOrb) 0f else 1f

    // Search overlay state
    private var searchOpen: Boolean = false
    private var searchFocused: Boolean = false
    private var searchAnim: Float = 0f
    private var searchQuery: String = ""
    private var preeditText: String = ""
    private var textInputRegistered: Boolean = false

    // Pagination & smooth page transition per tab
    private val pageByTab = HashMap<VanGoghState.Tab, Int>()
    private var pageFadeAnim: Float = 1f

    // Animated impasto toggle progress per item key
    private val toggleAnims = HashMap<String, Float>()

    // Interactive dragging state
    private var draggingVolume: Boolean = false
    private var volumeTrackX0: Float = 0f
    private var volumeTrackW: Float = 1f
    private var draggingScrollbar: Boolean = false
    private var scrollBarTopY: Float = 0f
    private var scrollBarH: Float = 1f
    private var draggingWindow: Boolean = false
    private var dragWinStartMouseX: Float = 0f
    private var dragWinStartMouseY: Float = 0f
    private var dragWinStartOffX: Float = 0f
    private var dragWinStartOffY: Float = 0f

    // Draggable Minimized Golden Star Medallion Orb state
    private var draggingOrb: Boolean = false
    private var orbPressX: Float = 0f
    private var orbPressY: Float = 0f
    private var orbMovedDist: Float = 0f
    private var orbHoverAnim: Float = 0f

    // Cached per-frame 3D surfaces & hit regions for exact raycast mouse picking
    private var lastCanvasSurface: Surface3D? = null
    private var lastUiSurface: Surface3D? = null
    private var lastCrescentSurface: Surface3D? = null
    private val uiHits = ArrayList<UiHitRegion>(96)
    private val dockHits = ArrayList<UiHitRegion>(12)

    fun isTyping(): Boolean = searchFocused || settingsDrawer.isListeningKey

    private val textAnchor = object : GuiEventListener, NarratableEntry {
        override fun setFocused(focused: Boolean) {}
        override fun isFocused(): Boolean = searchFocused
        override fun capturesInput(): Boolean = searchFocused
        override fun narrationPriority(): NarratableEntry.NarrationPriority = NarratableEntry.NarrationPriority.NONE
        override fun updateNarration(output: NarrationElementOutput) {}
    }

    private fun syncTextInputFocus() {
        if (!searchFocused) preeditText = ""
        if (searchFocused != textInputRegistered) {
            textInputRegistered = searchFocused
            mc.onTextInputFocusChange(textAnchor, searchFocused)
        }
    }

    override fun init() {
        super.init()
        addWidget(textAnchor)
        lastFrameNs = System.nanoTime()
        if (!VanGoghState.orbInitialized) {
            VanGoghState.orbInitialized = true
            VanGoghState.orbNormX = 0.62f
            VanGoghState.orbNormY = 0.16f
        }
        if (!VanGoghState.minimizedToOrb) {
            vortexPhase = 2
            vortexProgress = 0.02f
            portalAnim = 1f
        } else {
            vortexPhase = 0
            vortexProgress = 1f
            portalAnim = 0f
        }
        syncTextInputFocus()
    }

    override fun removed() {
        searchFocused = false
        preeditText = ""
        if (textInputRegistered) {
            textInputRegistered = false
            mc.onTextInputFocusChange(textAnchor, false)
        }
        ConfigSystem.store(ModuleManager.modulesConfig)
        super.removed()
    }

    override fun isPauseScreen(): Boolean = false

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        // Intentional no-op: feathered Starry Night brushstrokes float directly over the live 3D world!
    }

    override fun extractRenderState(ctx: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        val now = System.nanoTime()
        val dt = ((now - lastFrameNs) * 1e-9f).coerceIn(0.001f, 0.08f)
        lastFrameNs = now
        animClockSec += dt
        VanGoghState.recordFrameDelta(dt)

        val mx = mouseX.toFloat()
        val my = mouseY.toFloat()
        if (prevMouseX >= 0f) {
            particles.spawnCursorStardust(mx, my, mx - prevMouseX, my - prevMouseY, force = draggingOrb)
        }
        prevMouseX = mx
        prevMouseY = my

        val sw = width.coerceAtLeast(1)
        val sh = height.coerceAtLeast(1)

        // Resolve bundled RGBA textures
        val canvasSetup = VanGoghShaderDraw.canvasSetup() ?: return
        val crescentSetup = VanGoghShaderDraw.crescentSetup() ?: canvasSetup
        val ringSetup = VanGoghShaderDraw.haloRingSetup() ?: canvasSetup

        // Advance transition animations
        zenAnim = approach(zenAnim, if (VanGoghState.zenMode) 1f else 0f, 7.5f, dt)
        collapseAnim = approach(collapseAnim, if (VanGoghState.dockCollapsed) 1f else 0f, 8.5f, dt)
        searchAnim = approach(searchAnim, if (searchOpen && !VanGoghState.zenMode) 1f else 0f, 11f, dt)
        pageFadeAnim = min(1f, pageFadeAnim + dt * 5.2f)

        val targetPortal = if (VanGoghState.minimizedToOrb) 0f else 1f
        if (portalAnim != targetPortal) {
            val speed = if (targetPortal < portalAnim) 2.15f else 1.75f
            portalAnim = if (portalAnim < targetPortal) {
                min(1f, portalAnim + dt * speed)
            } else {
                max(0f, portalAnim - dt * speed)
            }
        }

        // Advance Impasto Vortex Unfurl (`↺`)
        when (vortexPhase) {
            1 -> { // Swift inward spiral collapse to Golden Star Seed
                vortexProgress -= dt * 3.2f
                if (vortexProgress <= 0.02f) {
                    vortexProgress = 0.02f
                    vortexPhase = 2
                    VanGoghState.playChime(1.22f)
                }
            }
            2 -> { // Organic clockwise brushstroke unfurl
                val speed = 0.52f + 0.36f * (1f - vortexProgress)
                vortexProgress += dt * speed
                if (vortexProgress >= 1f) {
                    vortexProgress = 1f
                    vortexPhase = 0
                }
            }
        }

        // Compute responsive layout scale fitting any resolution (desktop 1080p/1440p or Pojav mobile!)
        val fitW = (sw * 0.84f) / (DESIGN_CANVAS_W + 66f)
        val fitH = (sh * 0.80f) / DESIGN_CANVAS_H
        val scale = min(fitW, fitH).coerceIn(0.32f, 1.15f)

        val canvasScreenW = DESIGN_CANVAS_W * scale
        val canvasScreenH = DESIGN_CANVAS_H * scale

        val orbCx = (VanGoghState.orbNormX * sw).coerceIn(32f, sw - 32f)
        val orbCy = (VanGoghState.orbNormY * sh).coerceIn(32f, sh - 32f)

        // Center composition on screen + user window drag offset
        val dockVisualShift = (1f - max(zenAnim, collapseAnim)) * 28f * scale
        val baseCenterX = sw * 0.5f + dockVisualShift + VanGoghState.windowOffsetX
        val baseCenterY = sh * 0.5f + VanGoghState.windowOffsetY

        // During minimize/restore portal, smoothly pull canvas center partway toward the Golden Star Orb!
        val portalEase = easeInOutCubic(portalAnim)
        val canvasCx = orbCx + (baseCenterX - orbCx) * (0.28f + 0.72f * portalEase)
        val canvasCy = orbCy + (baseCenterY - orbCy) * (0.28f + 0.72f * portalEase)

        // Build 3D perspective camera (at worldZ = camera.focal / scale, 1 design unit == `scale` GUI px!)
        val camera = World3dCamera(viewportW = sw.toFloat(), viewportH = sh.toFloat(), fovDegrees = 48f)
        val baseWorldZ = max(160f, camera.focal / scale)

        val normMx = ((mx - canvasCx) / max(120f, canvasScreenW * 0.55f)).coerceIn(-1f, 1f)
        val normMy = ((my - canvasCy) / max(90f, canvasScreenH * 0.55f)).coerceIn(-1f, 1f)
        val tiltActive = if (VanGoghState.toolParallax.enabled) 1f else 0.25f
        smoothTiltX = approach(smoothTiltX, normMx * tiltActive, 6.5f, dt)
        smoothTiltY = approach(smoothTiltY, normMy * tiltActive, 6.5f, dt)

        val breathYawDeg = 0.65f * sin(animClockSec * 0.95f)
        val breathPitchDeg = 0.55f * cos(animClockSec * 0.78f)
        val breathFloatDesignY = sin(animClockSec * 1.15f) * 2.6f

        val yawDeg = (-smoothTiltX * 6.8f + breathYawDeg) * portalEase
        val pitchDeg = (smoothTiltY * 5.6f + breathPitchDeg) * portalEase

        uiHits.clear()
        dockHits.clear()

        // 1. Render Main Feathered Canvas + Detached Crescent Moon + Floating 3D UI when portalAnim > 0.01f
        if (portalAnim > 0.008f) {
            val animCode = when {
                portalAnim < 0.995f -> -(easeOutCubic(portalAnim) * 9998f).roundToInt().coerceIn(1, 9998)
                vortexPhase != 0 -> (easeOutQuart(vortexProgress) * 9998f).roundToInt().coerceIn(1, 9998)
                else -> 0
            }

            val worldCanvasX = (canvasCx - camera.halfW) / scale
            val worldCanvasY = (canvasCy - camera.halfH) / scale + breathFloatDesignY

            val canvasSurf = Surface3D(
                worldCenterX = worldCanvasX,
                worldCenterY = worldCanvasY,
                worldCenterZ = baseWorldZ,
                width = DESIGN_CANVAS_W,
                height = DESIGN_CANVAS_H,
                yawDeg = yawDeg,
                pitchDeg = pitchDeg,
                camera = camera,
            )
            lastCanvasSurface = canvasSurf

            // Floating UI plane sits slightly closer (-14 design Z) for subtle 3D parallax over the mountains!
            val uiZ = max(130f, baseWorldZ - 14f)
            val uiRatio = uiZ / baseWorldZ
            val uiSurf = Surface3D(
                worldCenterX = worldCanvasX * uiRatio,
                worldCenterY = worldCanvasY * uiRatio,
                worldCenterZ = uiZ,
                width = DESIGN_CANVAS_W * uiRatio,
                height = DESIGN_CANVAS_H * uiRatio,
                yawDeg = yawDeg,
                pitchDeg = pitchDeg,
                camera = camera,
            )
            lastUiSurface = uiSurf

            val fxFlags = VanGoghState.computeFxFlags()
            val masterCanvasAlpha = portalEase.coerceIn(0f, 1f)

            // Draw Main Starry Night Feathered Oil Canvas
            VanGoghShaderDraw.drawPerspectiveSubQuad(
                ctx = ctx,
                surface = canvasSurf,
                setup = canvasSetup,
                lx0 = 0f,
                ly0 = 0f,
                lx1 = DESIGN_CANVAS_W,
                ly1 = DESIGN_CANVAS_H,
                mode = VanGoghShaderDraw.MODE_CANVAS,
                fxFlags = fxFlags,
                alpha = masterCanvasAlpha,
                animCode = animCode,
            )

            // Optional 3D Constellations overlay on the upper-right sky
            if (VanGoghState.toolConstellations.enabled) {
                val constAlpha = masterCanvasAlpha * (if (vortexPhase != 0) smoothStep(0.45f, 0.9f, vortexProgress) else 1f)
                VanGoghShaderDraw.drawConstellationsOnSurface(ctx, canvasSurf, animClockSec, constAlpha)
            }

            // Detached 3D Crescent Moon Dock (floats closer at baseWorldZ - 32f in front of left cypress edge!)
            val unfurlDockFactor = if (vortexPhase != 0) smoothStep(0.36f, 0.86f, vortexProgress) else 1f
            val dockVisible = (1f - zenAnim) * (1f - collapseAnim) * unfurlDockFactor * masterCanvasAlpha
            if (dockVisible > 0.01f) {
                val tuckSlide = collapseAnim * 78f + zenAnim * 42f + (1f - unfurlDockFactor) * 54f
                val cresDesignCx = worldCanvasX - DESIGN_CANVAS_W * 0.5f + DOCKED_REL_X + tuckSlide + DESIGN_CRESCENT_W * 0.5f
                val cresDesignCy = worldCanvasY - DESIGN_CANVAS_H * 0.5f + DOCKED_REL_Y + DESIGN_CRESCENT_H * 0.5f
                val cresZ = max(125f, baseWorldZ - 30f + 42f * max(collapseAnim, zenAnim))
                val cresRatio = cresZ / baseWorldZ

                val cresSurf = Surface3D(
                    worldCenterX = cresDesignCx * cresRatio,
                    worldCenterY = cresDesignCy * cresRatio,
                    worldCenterZ = cresZ,
                    width = DESIGN_CRESCENT_W * cresRatio,
                    height = DESIGN_CRESCENT_H * cresRatio,
                    yawDeg = yawDeg * 1.12f + 1.8f * (1f - collapseAnim),
                    pitchDeg = pitchDeg * 1.08f,
                    camera = camera,
                )
                lastCrescentSurface = cresSurf

                VanGoghShaderDraw.drawPerspectiveSubQuad(
                    ctx = ctx,
                    surface = cresSurf,
                    setup = crescentSetup,
                    lx0 = 0f,
                    ly0 = 0f,
                    lx1 = cresSurf.width,
                    ly1 = cresSurf.height,
                    mode = VanGoghShaderDraw.MODE_CRESCENT,
                    fxFlags = fxFlags,
                    alpha = dockVisible,
                    animCode = if (portalAnim < 0.995f) animCode else 0,
                )

                renderCrescentDockIcons(ctx, cresSurf, cresRatio, ringSetup, mx, my, dt, dockVisible)
            } else {
                lastCrescentSurface = null
            }

            // Floating 3D UI Chrome + Grid + Search Pill + Live Stats HUD (own stratum above 3D oil canvas!)
            ctx.nextStratum()
            val unfurlUiFactor = if (vortexPhase != 0) smoothStep(0.50f, 0.98f, vortexProgress) else 1f
            val uiAlpha = (1f - zenAnim) * unfurlUiFactor * masterCanvasAlpha
            if (uiAlpha > 0.01f) {
                renderCanvasUiLayer(ctx, uiSurf, uiRatio, canvasSetup, mx, my, dt, uiAlpha, vortexProgress)
            }

            // Live poetic Stats HUD stays visible even in Zen Preview if user enabled Stats items!
            renderLiveStatsOverlay(ctx, uiSurf, uiRatio, masterCanvasAlpha * unfurlUiFactor)
        } else {
            lastCanvasSurface = null
            lastUiSurface = null
            lastCrescentSurface = null
        }

        // 2. Tapered Brushstroke Comet-Ribbon during `—` Minimize / Restore!
        if (portalAnim in 0.03f..0.94f && VanGoghState.minimizedToOrb) {
            VanGoghShaderDraw.drawCometRibbon(
                ctx = ctx,
                fromX = baseCenterX,
                fromY = baseCenterY,
                toX = orbCx,
                toY = orbCy,
                progress = 1f - portalAnim,
                screenW = sw,
                screenH = sh,
            )
        }

        // 3. Draggable Golden Star Medallion Orb (`—` minimized state + smooth bloom transition!)
        val orbAlpha = (1f - smoothStep(0.32f, 0.78f, portalAnim)).coerceIn(0f, 1f)
        if (orbAlpha > 0.01f) {
            val orbR = 28f
            val hov = hypot(mx - orbCx, my - orbCy) <= orbR
            orbHoverAnim = approach(orbHoverAnim, if (hov || draggingOrb) 1f else 0f, 12f, dt)
            val drawR = orbR * (0.85f + 0.15f * orbAlpha + 0.08f * orbHoverAnim)
            VanGoghShaderDraw.drawShaderRect2D(
                ctx = ctx,
                setup = canvasSetup,
                x = orbCx - drawR,
                y = orbCy - drawR,
                w = drawR * 2f,
                h = drawR * 2f,
                mode = VanGoghShaderDraw.MODE_MEDALLION_ORB,
                stateOrNocturne = orbHoverAnim,
                alpha = orbAlpha,
            )
        }

        // 4. Sky Shooting Stars, Stardust Comet Trail, & Oil-Paint Click Ripples
        ctx.nextStratum()
        particles.tickAndRender(
            ctx = ctx,
            canvasSurface = lastCanvasSurface,
            dt = dt,
            canvasAlpha = portalEase,
            screenW = sw,
            screenH = sh,
        )

        // 5. Module Settings Drawer (dedicated top stratum so canvas glyphs never bleed through!)
        if (settingsDrawer.isOpen && portalAnim > 0.5f && zenAnim < 0.5f) {
            ctx.nextStratum()
            val dw = min(360f, sw * 0.42f)
            val dh = min(370f, sh * 0.68f)
            val dx = (canvasCx + canvasScreenW * 0.06f).coerceIn(16f, sw - dw - 16f)
            val dy = (canvasCy - dh * 0.5f).coerceIn(16f, sh - dh - 16f)
            settingsDrawer.render(ctx, canvasSetup, dx, dy, dw, dh, mx, my, dt, portalEase * (1f - zenAnim))
        }
    }

    /**
     * Pushes a 3D tangent-plane pose centered at design coordinate `(dx, dy)` on [surf] (which is scaled by [zRatio])
     * so local `(0, 0)` inside [block] maps to `(dx, dy)` in `1243x631` design space with exact 3D perspective!
     */
    private inline fun withDesignPose(
        ctx: GuiGraphicsExtractor,
        surf: Surface3D,
        zRatio: Float,
        dx: Float,
        dy: Float,
        block: () -> Unit,
    ) {
        val su = dx * zRatio
        val sv = dy * zRatio
        val pose = surf.tangentPoseAt(su, sv)
        ctx.pose().withPush {
            mul(pose)
            translate(su, sv)
            scale(zRatio, zRatio)
            block()
        }
    }

    // =========================================================================
    // Crescent Moon 7 Dock Icons + Gliding Swirling Golden Impasto Halo Ring
    // =========================================================================

    private fun renderCrescentDockIcons(
        ctx: GuiGraphicsExtractor,
        cresSurf: Surface3D,
        cresRatio: Float,
        ringSetup: TextureSetup,
        mx: Float,
        my: Float,
        dt: Float,
        alpha: Float,
    ) {
        val hitLocal = cresSurf.raycast(mx, my)
        val hdx = if (hitLocal != null) hitLocal.u / cresRatio else -9999f
        val hdy = if (hitLocal != null) hitLocal.v / cresRatio else -9999f

        val targetSlot = if (searchOpen) 0f else VanGoghState.activeTab.dockSlot.toFloat()
        ringSlotPos = approach(ringSlotPos, targetSlot, 11f, dt)

        // Interpolate (u, v) along the 7 spline points of the Crescent Moon arc!
        val idx0 = ringSlotPos.toInt().coerceIn(0, 6)
        val idx1 = min(6, idx0 + 1)
        val frac = (ringSlotPos - idx0).coerceIn(0f, 1f)
        val ringU = DOCK_SLOT_UV[idx0][0] + (DOCK_SLOT_UV[idx1][0] - DOCK_SLOT_UV[idx0][0]) * frac
        val ringV = DOCK_SLOT_UV[idx0][1] + (DOCK_SLOT_UV[idx1][1] - DOCK_SLOT_UV[idx0][1]) * frac
        val ringSx = ringU * cresSurf.width
        val ringSy = ringV * cresSurf.height
        val ringHalf = 31f * cresRatio

        // Render Swirling Golden Impasto Halo Brushstroke Ring in true 3D perspective on the Crescent Moon!
        VanGoghShaderDraw.drawPerspectiveSubQuad(
            ctx = ctx,
            surface = cresSurf,
            setup = ringSetup,
            lx0 = ringSx - ringHalf,
            ly0 = ringSy - ringHalf,
            lx1 = ringSx + ringHalf,
            ly1 = ringSy + ringHalf,
            mode = VanGoghShaderDraw.MODE_HALO_RING,
            fxFlags = 0,
            alpha = alpha,
        )

        // Render all 7 crisp vector icons tangent-projected onto the 3D Crescent Moon!
        for (slot in 0 until 7) {
            val lx = DOCK_SLOT_UV[slot][0] * DESIGN_CRESCENT_W
            val ly = DOCK_SLOT_UV[slot][1] * DESIGN_CRESCENT_H
            val isActive = (slot == 0 && searchOpen) || (!searchOpen && slot == VanGoghState.activeTab.dockSlot)
            val isHov = hypot(hdx - lx, hdy - ly) <= 24f

            withDesignPose(ctx, cresSurf, cresRatio, lx, ly) {
                val col = when {
                    isActive -> VanGoghShaderDraw.withAlpha(0xFFF6CF, 0.98f * alpha)
                    isHov -> VanGoghShaderDraw.withAlpha(0xFFE99E, 0.94f * alpha)
                    else -> VanGoghShaderDraw.withAlpha(0xDCE6FA, 0.78f * alpha)
                }
                VanGoghShaderDraw.drawDockIcon(ctx, slot, 0f, 0f, if (isActive) 12.2f else 11.2f, col)
            }

            dockHits.add(UiHitRegion(lx - 24f, ly - 24f, 48f, 48f, 0) { _, _, _ ->
                handleDockSlotClick(slot)
            })
        }
    }

    private fun handleDockSlotClick(slot: Int) {
        when (slot) {
            0 -> { // 🔍 Toggle Floating Search Pill
                searchOpen = !searchOpen
                searchFocused = searchOpen
                if (!searchOpen) {
                    searchQuery = ""
                    preeditText = ""
                }
                syncTextInputFocus()
                VanGoghState.playChime(if (searchOpen) 1.20f else 0.92f)
            }
            1 -> switchTab(VanGoghState.Tab.ALL)
            2 -> switchTab(VanGoghState.Tab.STATS)
            3 -> switchTab(VanGoghState.Tab.SCENE)
            4 -> switchTab(VanGoghState.Tab.MOTION)
            5 -> switchTab(VanGoghState.Tab.AUDIO)
            6 -> VanGoghState.cyclePalette()
        }
    }

    private fun switchTab(tab: VanGoghState.Tab) {
        if (VanGoghState.activeTab != tab || searchOpen) {
            VanGoghState.activeTab = tab
            searchOpen = false
            searchFocused = false
            searchQuery = ""
            preeditText = ""
            pageFadeAnim = 0.2f
            syncTextInputFocus()
            VanGoghState.playChime(1.06f + tab.dockSlot * 0.04f)
        }
    }

    // =========================================================================
    // Main Canvas 3D Tangent-Projected UI Layer
    // =========================================================================

    private fun renderCanvasUiLayer(
        ctx: GuiGraphicsExtractor,
        uiSurf: Surface3D,
        uiRatio: Float,
        setup: TextureSetup,
        mx: Float,
        my: Float,
        dt: Float,
        alpha: Float,
        unfurlProgress: Float,
    ) {
        val localMouse = uiSurf.raycast(mx, my)
        val lmx = if (localMouse != null) localMouse.u / uiRatio else -9999f
        val lmy = if (localMouse != null) localMouse.v / uiRatio else -9999f

        // 1. Top-Right 4 Utility Icons: `👁` Zen, `⤡` Dock Collapse, `↺` Vortex Unfurl, `—` Minimize
        // Exact video ruler coords in 1243x631 design space: x = 785, 837, 889, 941, y = 114
        val utilStartX = 785f
        val utilStepX = 52f
        val utilY = 114f
        for (i in 0 until 4) {
            val ux = utilStartX + i * utilStepX
            val hov = hypot(lmx - ux, lmy - utilY) <= 18f
            withDesignPose(ctx, uiSurf, uiRatio, ux, utilY) {
                val col = VanGoghShaderDraw.withAlpha(
                    if (hov) 0xFFE894 else 0xEEF3FC,
                    (if (hov) 0.99f else 0.88f) * alpha,
                )
                VanGoghShaderDraw.drawUtilityIcon(
                    ctx,
                    kind = i,
                    cx = 0f,
                    cy = 0f,
                    size = 10.6f,
                    argb = col,
                    toggled = (i == 1 && VanGoghState.dockCollapsed),
                )
            }
            uiHits.add(UiHitRegion(ux - 20f, utilY - 18f, 40f, 36f, 0) { _, _, _ ->
                when (i) {
                    0 -> { // 👁 Zen Artwork Preview
                        VanGoghState.zenMode = true
                        searchFocused = false
                        syncTextInputFocus()
                        VanGoghState.playChime(1.24f)
                    }
                    1 -> { // ⤡ Collapse / Expand Crescent Moon Dock
                        VanGoghState.dockCollapsed = !VanGoghState.dockCollapsed
                        VanGoghState.playChime(if (VanGoghState.dockCollapsed) 0.94f else 1.14f)
                    }
                    2 -> { // ↺ Replay Impasto Vortex Unfurl
                        vortexPhase = 1
                        vortexProgress = 0.98f
                        VanGoghState.playChime(0.86f)
                    }
                    3 -> { // — Minimize into Draggable Golden Star Medallion Orb
                        VanGoghState.minimizedToOrb = true
                        searchFocused = false
                        settingsDrawer.close()
                        syncTextInputFocus()
                        VanGoghState.playChime(0.82f)
                    }
                }
            })
        }

        // 2. Floating `🔍 Search` Brushstroke Pill at Top-Center (`searchAnim > 0.01f`)
        if (searchAnim > 0.01f) {
            val pillCx = 596f
            val pillCy = 114f - (1f - searchAnim) * 14f
            val pillW = 304f
            val pillH = 40f
            val sAlpha = alpha * searchAnim
            withDesignPose(ctx, uiSurf, uiRatio, pillCx, pillCy) {
                val aspectParam = ((pillW / pillH - 1.5f) / 8.0f).coerceIn(0f, 1f)
                VanGoghShaderDraw.drawShaderRect2D(
                    ctx, setup, -pillW * 0.5f, -pillH * 0.5f, pillW, pillH,
                    mode = VanGoghShaderDraw.MODE_BRUSH_PILL,
                    stateOrNocturne = aspectParam,
                    alpha = sAlpha,
                )
                VanGoghShaderDraw.drawDockIcon(
                    ctx, 0, -pillW * 0.5f + 24f, 0f, 8.2f,
                    VanGoghShaderDraw.withAlpha(0xEAD286, 0.92f * sAlpha),
                )
                val shownText = searchQuery + preeditText
                val caret = if (searchFocused && ((System.currentTimeMillis() / 520L) % 2L == 0L)) "|" else ""
                val placeholder = if (UiLocalization.isChinese) "搜索" else "Search"
                if (shownText.isEmpty()) {
                    VanGoghState.drawText(
                        ctx, "$placeholder$caret",
                        -pillW * 0.5f + 40f, -9.5f, 18.5f,
                        VanGoghShaderDraw.withAlpha(0xA9BCE2, 0.78f * sAlpha),
                    )
                } else {
                    val clippedInput = VanGoghState.fitText(shownText + caret, pillW - 76f, 18.5f)
                    VanGoghState.drawText(
                        ctx, clippedInput,
                        -pillW * 0.5f + 40f, -9.5f, 18.5f,
                        VanGoghShaderDraw.withAlpha(0xF7F4E8, 0.98f * sAlpha),
                    )
                }
                val xHov = hypot(lmx - (pillCx + pillW * 0.5f - 22f), lmy - pillCy) <= 13f
                VanGoghShaderDraw.drawSmallChromeGlyph(
                    ctx, 'X', pillW * 0.5f - 22f, 0f, 6.0f,
                    VanGoghShaderDraw.withAlpha(if (xHov) 0xFFE68A else 0xC6D4F4, 0.90f * sAlpha),
                )
            }
            if (searchOpen) {
                uiHits.add(UiHitRegion(pillCx + pillW * 0.5f - 36f, pillCy - 19f, 34f, 38f, 0) { _, _, _ ->
                    if (searchQuery.isNotEmpty() || preeditText.isNotEmpty()) {
                        searchQuery = ""
                        preeditText = ""
                    } else {
                        searchOpen = false
                        searchFocused = false
                    }
                    syncTextInputFocus()
                    VanGoghState.playChime(0.92f)
                })
                uiHits.add(UiHitRegion(pillCx - pillW * 0.5f, pillCy - 19f, pillW - 38f, 38f, 0) { _, _, _ ->
                    searchFocused = true
                    syncTextInputFocus()
                })
            }
        }

        // 3. Grid Entries (`All` = 3x5, Category Tabs = 2x4) — exact 1243x631 ruler alignment!
        val effectiveSearch = if (searchOpen) (searchQuery + preeditText) else ""
        val entries = VanGoghState.entriesFor(VanGoghState.activeTab, effectiveSearch)
        val isThreeCol = VanGoghState.activeTab == VanGoghState.Tab.ALL && !(searchOpen && effectiveSearch.isNotBlank() && entries.size <= 8)
        val cols = if (isThreeCol) 3 else 2
        val rows = if (isThreeCol) 5 else 4
        val perPage = cols * rows
        val totalPages = max(1, (entries.size + perPage - 1) / perPage)
        val curPage = (pageByTab[VanGoghState.activeTab] ?: 0).coerceIn(0, totalPages - 1)
        pageByTab[VanGoghState.activeTab] = curPage

        val gridLeft = 334f
        val gridRight = 964f
        val gridTop = if (VanGoghState.activeTab == VanGoghState.Tab.AUDIO && curPage == 0 && effectiveSearch.isBlank()) 192f else 194f
        val gridSpanW = gridRight - gridLeft
        val colGap = if (cols == 3) 24f else 44f
        val colW = (gridSpanW - colGap * (cols - 1)) / cols
        val rowPitch = if (cols == 3) 49f else if (VanGoghState.activeTab == VanGoghState.Tab.AUDIO && curPage == 0) 50f else 56f

        val gAlpha = alpha * pageFadeAnim.coerceIn(0f, 1f)

        if (entries.isEmpty()) {
            // Exact Empty State (`20.2s` in video梵高ui.mp4): `✦  No matching tools   Show all`
            val emptyCx = (gridLeft + gridRight) * 0.5f
            val emptyCy = 324f
            val emptyMsg = if (UiLocalization.isChinese) "未找到匹配项" else "No matching tools"
            val showAllMsg = if (UiLocalization.isChinese) "显示全部" else "Show all"
            val emptyW = VanGoghState.measureText(emptyMsg, 19f)
            val showW = VanGoghState.measureText(showAllMsg, 19f)
            val totalW = 20f + emptyW + 20f + showW
            val startLocalX = -totalW * 0.5f
            val showLocalX = startLocalX + 20f + emptyW + 20f
            val showAllHov = lmx in (emptyCx + showLocalX - 6f)..(emptyCx + showLocalX + showW + 8f) &&
                lmy in (emptyCy - 16f)..(emptyCy + 16f)
            withDesignPose(ctx, uiSurf, uiRatio, emptyCx, emptyCy) {
                VanGoghShaderDraw.drawSparkle4(ctx, startLocalX + 6f, 0f, 6.8f, VanGoghShaderDraw.withAlpha(0xF6D36B, 0.94f * gAlpha))
                VanGoghState.drawText(
                    ctx, emptyMsg, startLocalX + 20f, -10f, 19f,
                    VanGoghShaderDraw.withAlpha(0xE4ECFC, 0.92f * gAlpha),
                    shadow = true,
                )
                VanGoghState.drawText(
                    ctx, showAllMsg, showLocalX, -10f, 19f,
                    VanGoghShaderDraw.withAlpha(if (showAllHov) 0xFFF3B8 else 0xF3CF6E, 0.98f * gAlpha),
                    shadow = true,
                    underline = showAllHov,
                )
            }
            uiHits.add(UiHitRegion(emptyCx + showLocalX - 6f, emptyCy - 16f, showW + 16f, 32f, 0) { _, _, _ ->
                searchQuery = ""
                preeditText = ""
                VanGoghState.favoritesOnly = false
                VanGoghState.playChime(1.12f)
            })
        } else {
            val startIdx = curPage * perPage
            val endIdx = min(entries.size, startIdx + perPage)
            for (localIdx in 0 until (endIdx - startIdx)) {
                val entry = entries[startIdx + localIdx]
                val r = localIdx / cols
                val c = localIdx % cols
                val cellX = gridLeft + c * (colW + colGap)
                val cellY = gridTop + r * rowPitch
                val cellCy = cellY + 18f

                // Staggered column+row unfurl reveal matching `strip_vortex.jpg`!
                val staggerDelay = 0.52f + c * 0.08f + r * 0.045f
                val rowReveal = if (vortexPhase != 0) smoothStep(staggerDelay, min(1f, staggerDelay + 0.22f), unfurlProgress) else 1f
                val rowAlpha = gAlpha * rowReveal
                if (rowAlpha <= 0.01f) continue

                val rowLift = (1f - rowReveal) * 10f
                val enabled = entry.isEnabled
                val animVal = approach(toggleAnims[entry.key] ?: if (enabled) 1f else 0f, if (enabled) 1f else 0f, 13f, dt)
                toggleAnims[entry.key] = animVal

                val starHov = hypot(lmx - (cellX + 7f), lmy - cellCy) <= 13f
                val rowHov = lmx in (cellX + 18f)..(cellX + colW) && lmy in (cellY + 2f)..(cellY + 34f)

                withDesignPose(ctx, uiSurf, uiRatio, cellX + colW * 0.5f, cellCy + rowLift) {
                    val ox = -colW * 0.5f

                    // 1. Favorite Star `★` / `☆`
                    val fav = entry.isFavorite
                    val starCol = when {
                        fav -> VanGoghShaderDraw.withAlpha(0xF8D264, 0.98f * rowAlpha)
                        starHov -> VanGoghShaderDraw.withAlpha(0xFFE799, 0.90f * rowAlpha)
                        else -> VanGoghShaderDraw.withAlpha(0xB4C6EC, 0.74f * rowAlpha)
                    }
                    VanGoghShaderDraw.drawStar5(ctx, ox + 7f, 0f, 6.8f, filled = fav, argb = starCol)

                    // 2. Calligraphic EB Garamond Italic / metric-matched CJK label
                    val swW = 47f
                    val swH = 23f
                    val maxTextW = colW - swW - 28f
                    val textCol = when {
                        enabled -> VanGoghShaderDraw.withAlpha(0xFBF8EE, 0.99f * rowAlpha)
                        rowHov -> VanGoghShaderDraw.withAlpha(0xF2F5FD, 0.96f * rowAlpha)
                        else -> VanGoghShaderDraw.withAlpha(0xE4ECFA, 0.90f * rowAlpha)
                    }
                    val labelStr = VanGoghState.fitText(entry.displayLabel, maxTextW, 19f)
                    VanGoghState.drawText(
                        ctx, labelStr, ox + 22f, -10f, 19f, textCol,
                        shadow = true,
                    )

                    // 3. Hand-painted Impasto Oil-Capsule Switch (`☾` Cobalt Moon OFF <-> `✦` Golden Starlight ON)
                    VanGoghShaderDraw.drawShaderRect2D(
                        ctx = ctx,
                        setup = setup,
                        x = colW * 0.5f - swW,
                        y = -swH * 0.5f,
                        w = swW,
                        h = swH,
                        mode = VanGoghShaderDraw.MODE_TOGGLE,
                        stateOrNocturne = animVal,
                        alpha = rowAlpha,
                    )
                }

                // Hit regions in 1243x631 design coordinates
                uiHits.add(UiHitRegion(cellX - 5f, cellY + 1f, 24f, 34f, 0) { _, _, _ ->
                    entry.isFavorite = !entry.isFavorite
                    VanGoghState.playChime(if (entry.isFavorite) 1.30f else 0.95f)
                })
                uiHits.add(UiHitRegion(cellX + 20f, cellY + 1f, colW - 18f, 34f, -1) { btn, _, _ ->
                    val mod = entry.clientModule
                    if (mod != null && (btn == 1 || mod === ModuleClickGui || mod.disableActivation)) {
                        settingsDrawer.open(mod)
                    } else if (btn == 0) {
                        val next = !entry.isEnabled
                        entry.isEnabled = next
                        if (mod != null) {
                            ConfigSystem.store(ModuleManager.modulesConfig)
                        }
                        VanGoghState.playChime(if (next) 1.16f else 0.90f)
                    }
                })
            }
        }

        // 4. Audio Tab Bottom Golden Starlight Volume Slider (`🔊  Volume   ━━━━━●────   46%`)
        if (VanGoghState.activeTab == VanGoghState.Tab.AUDIO && curPage == 0 && (!searchOpen || effectiveSearch.isBlank())) {
            val volCy = 414f
            val volCenterX = (gridLeft + gridRight) * 0.5f
            val span = gridRight - gridLeft
            val trLeftLocal = -span * 0.5f + 108f
            val trW = span - 174f
            volumeTrackX0 = gridLeft + 108f
            volumeTrackW = trW
            val hovVol = (lmx in (volumeTrackX0 - 10f)..(volumeTrackX0 + volumeTrackW + 10f) && lmy in (volCy - 14f)..(volCy + 14f)) || draggingVolume
            val volLabel = if (UiLocalization.isChinese) "音量" else "Volume"

            withDesignPose(ctx, uiSurf, uiRatio, volCenterX, volCy) {
                val ox = -span * 0.5f
                VanGoghShaderDraw.drawSmallChromeGlyph(
                    ctx, 'S', ox + 12f, 0f, 8.2f,
                    VanGoghShaderDraw.withAlpha(0xEAD284, 0.92f * gAlpha),
                )
                VanGoghState.drawText(
                    ctx, volLabel, ox + 32f, -10f, 18.5f,
                    VanGoghShaderDraw.withAlpha(0xEEF2FA, 0.94f * gAlpha),
                    shadow = true,
                )
                VanGoghShaderDraw.drawGoldenStarlightSlider(
                    ctx, trLeftLocal, 0f, trW,
                    ratio = VanGoghState.audioVolume,
                    hover = if (hovVol) 1f else 0f,
                    alpha = gAlpha,
                )
                val pctText = "${(VanGoghState.audioVolume * 100f).roundToInt()}%"
                VanGoghState.drawText(
                    ctx, pctText, trLeftLocal + trW + 18f, -10f, 18.5f,
                    VanGoghShaderDraw.withAlpha(0xF6E6B4, 0.96f * gAlpha),
                    shadow = true,
                )
            }
            uiHits.add(UiHitRegion(volumeTrackX0 - 10f, volCy - 14f, volumeTrackW + 20f, 28f, 0) { _, lx, _ ->
                draggingVolume = true
                VanGoghState.audioVolume = ((lx - volumeTrackX0) / max(1f, volumeTrackW)).coerceIn(0f, 1f)
            })
        }

        // 5. Bottom-Left `☆` Favorites-Only Filter + `⏻` Nocturne Night-Dim Power Button (`x=355, 406, y=464`!)
        val botY = 464f
        val favBtnX = 355f
        val nocBtnX = 406f

        val favHov = hypot(lmx - favBtnX, lmy - botY) <= 17f
        withDesignPose(ctx, uiSurf, uiRatio, favBtnX, botY) {
            val col = when {
                VanGoghState.favoritesOnly -> VanGoghShaderDraw.withAlpha(0xFFD86B, 0.99f * alpha)
                favHov -> VanGoghShaderDraw.withAlpha(0xFFEAA0, 0.94f * alpha)
                else -> VanGoghShaderDraw.withAlpha(0xDCE6FA, 0.86f * alpha)
            }
            VanGoghShaderDraw.drawStar5(ctx, 0f, 0f, 9.2f, filled = VanGoghState.favoritesOnly, argb = col)
        }
        uiHits.add(UiHitRegion(favBtnX - 18f, botY - 18f, 36f, 36f, 0) { _, _, _ ->
            VanGoghState.favoritesOnly = !VanGoghState.favoritesOnly
            pageFadeAnim = 0.25f
            VanGoghState.playChime(if (VanGoghState.favoritesOnly) 1.25f else 0.95f)
        })

        val nocHov = hypot(lmx - nocBtnX, lmy - botY) <= 17f
        withDesignPose(ctx, uiSurf, uiRatio, nocBtnX, botY) {
            val col = when {
                VanGoghState.nocturneEnabled -> VanGoghShaderDraw.withAlpha(0xFFD86B, 0.99f * alpha)
                nocHov -> VanGoghShaderDraw.withAlpha(0xFFEAA0, 0.94f * alpha)
                else -> VanGoghShaderDraw.withAlpha(0xDCE6FA, 0.86f * alpha)
            }
            VanGoghShaderDraw.drawSmallChromeGlyph(ctx, 'P', 0f, 0f, 9.4f, col)
        }
        uiHits.add(UiHitRegion(nocBtnX - 18f, botY - 18f, 36f, 36f, 0) { _, _, _ ->
            VanGoghState.nocturneEnabled = !VanGoghState.nocturneEnabled
            VanGoghState.playChime(if (VanGoghState.nocturneEnabled) 0.80f else 1.15f)
        })

        // 6. Right-Edge Vertical Tapered Golden Scrollbar (`cx=981, y=190..326`)
        val sbX = 981f
        val sbTop = 190f
        val sbH = 136f
        scrollBarTopY = sbTop
        scrollBarH = sbH
        val thumbRatio = (1f / totalPages.toFloat()).coerceIn(0.24f, 1f)
        val scrollProg = if (totalPages > 1) curPage.toFloat() / (totalPages - 1).toFloat() else 0f

        withDesignPose(ctx, uiSurf, uiRatio, sbX, sbTop + sbH * 0.5f) {
            VanGoghShaderDraw.drawTaperedGoldenScrollbar(ctx, 0f, -sbH * 0.5f, sbH, thumbRatio, scrollProg, alpha)
        }
        uiHits.add(UiHitRegion(sbX - 12f, sbTop - 4f, 24f, sbH + 8f, 0) { _, _, ly ->
            draggingScrollbar = true
            val p = ((ly - sbTop) / sbH).coerceIn(0f, 1f)
            pageByTab[VanGoghState.activeTab] = (p * (totalPages - 1)).roundToInt().coerceIn(0, totalPages - 1)
            pageFadeAnim = 0.35f
        })

        // 7. Bottom-Right Horizontal Star Pager (`^   ✦   ·   ·   v` at `y = 466` matching exact_ruler_1243x631.jpg!)
        val pagerY = 466f
        val visibleDots = min(4, totalPages)
        val windowStart = (curPage - visibleDots / 2).coerceIn(0, max(0, totalPages - visibleDots))
        val upX = 796f
        val dotStartX = 836f
        val dotStepX = 32f
        val downX = dotStartX + (visibleDots - 1) * dotStepX + 40f

        withDesignPose(ctx, uiSurf, uiRatio, upX, pagerY) {
            val upHov = hypot(lmx - upX, lmy - pagerY) <= 13f
            VanGoghShaderDraw.drawSmallChromeGlyph(
                ctx, '^', 0f, 0f, 6.2f,
                VanGoghShaderDraw.withAlpha(if (upHov) 0xFFE68A else 0xDCE6FA, (if (curPage > 0) 0.90f else 0.42f) * alpha),
            )
        }
        uiHits.add(UiHitRegion(upX - 15f, pagerY - 14f, 30f, 28f, 0) { _, _, _ ->
            if (curPage > 0) {
                pageByTab[VanGoghState.activeTab] = curPage - 1
                pageFadeAnim = 0.25f
                VanGoghState.playChime(1.08f)
            }
        })

        for (di in 0 until visibleDots) {
            val pageIdx = windowStart + di
            val dx = dotStartX + di * dotStepX
            val isCur = pageIdx == curPage
            val dHov = hypot(lmx - dx, lmy - pagerY) <= 12f
            withDesignPose(ctx, uiSurf, uiRatio, dx, pagerY) {
                if (isCur) {
                    VanGoghShaderDraw.drawSparkle4(
                        ctx, 0f, 0f, 7.2f,
                        VanGoghShaderDraw.withAlpha(0xFFE484, 0.99f * alpha),
                    )
                } else {
                    VanGoghShaderDraw.drawSmallChromeGlyph(
                        ctx, '.', 0f, 0f, if (dHov) 8.2f else 6.8f,
                        VanGoghShaderDraw.withAlpha(if (dHov) 0xFFE694 else 0xB6C8EA, 0.78f * alpha),
                    )
                }
            }
            uiHits.add(UiHitRegion(dx - 13f, pagerY - 13f, 26f, 26f, 0) { _, _, _ ->
                if (pageIdx != curPage) {
                    pageByTab[VanGoghState.activeTab] = pageIdx
                    pageFadeAnim = 0.25f
                    VanGoghState.playChime(1.04f + pageIdx * 0.03f)
                }
            })
        }

        withDesignPose(ctx, uiSurf, uiRatio, downX, pagerY) {
            val dnHov = hypot(lmx - downX, lmy - pagerY) <= 13f
            VanGoghShaderDraw.drawSmallChromeGlyph(
                ctx, 'v', 0f, 0f, 6.2f,
                VanGoghShaderDraw.withAlpha(if (dnHov) 0xFFE68A else 0xDCE6FA, (if (curPage < totalPages - 1) 0.90f else 0.42f) * alpha),
            )
        }
        uiHits.add(UiHitRegion(downX - 15f, pagerY - 14f, 30f, 28f, 0) { _, _, _ ->
            if (curPage < totalPages - 1) {
                pageByTab[VanGoghState.activeTab] = curPage + 1
                pageFadeAnim = 0.25f
                VanGoghState.playChime(0.96f)
            }
        })
    }

    // =========================================================================
    // Live Poetic EB Garamond Italic Telemetry Overlay (`Stats` items!)
    // =========================================================================

    private fun renderLiveStatsOverlay(
        ctx: GuiGraphicsExtractor,
        uiSurf: Surface3D,
        uiRatio: Float,
        alpha: Float,
    ) {
        if (alpha <= 0.02f) return
        val lines = VanGoghState.activeTelemetryLines()
        val showGraph = VanGoghState.toolFrameGraph.enabled
        if (lines.isEmpty() && !showGraph) return

        var curX = 480f
        val baseY = 104f
        for ((k, v) in lines.take(4)) {
            val txt = "$k: $v"
            val tw = VanGoghState.measureText(txt, 13.5f)
            withDesignPose(ctx, uiSurf, uiRatio, curX + tw * 0.5f, baseY) {
                VanGoghState.drawText(
                    ctx, txt, -tw * 0.5f, -7f, 13.5f,
                    VanGoghShaderDraw.withAlpha(0xF6E8BE, 0.88f * alpha),
                    shadow = true,
                )
            }
            curX += tw + 22f
            if (curX > 855f) break
        }

        if (showGraph) {
            withDesignPose(ctx, uiSurf, uiRatio, 830f, 124f) {
                val gw = 76f
                val gh = 16f
                val bounds = ctx.getBounds(-gw * 0.5f - 4f, -gh * 0.5f - 4f, gw * 0.5f + 4f, gh * 0.5f + 4f)
                if (bounds.width > 0 && bounds.height > 0) {
                    ctx.drawCustomElement(
                        pipeline = ClientRenderPipelines.GUI.triangles(false),
                        bounds = bounds,
                    ) { pose ->
                        val hist = VanGoghState.frameMsHistory
                        var px = -gw * 0.5f
                        var py = 0f
                        val col = VanGoghShaderDraw.withAlpha(0xFFD96B, 0.85f * alpha)
                        for (i in hist.indices) {
                            val nx = -gw * 0.5f + (i.toFloat() / (hist.size - 1)) * gw
                            val norm = ((hist[i] - 4f) / 36f).coerceIn(0f, 1f)
                            val ny = gh * 0.5f - norm * gh
                            if (i > 0) {
                                addVertexWith2DPose(pose, px, py - 0.65f).setColor(col)
                                addVertexWith2DPose(pose, nx, ny - 0.65f).setColor(col)
                                addVertexWith2DPose(pose, nx, ny + 0.65f).setColor(col)
                                addVertexWith2DPose(pose, px, py - 0.65f).setColor(col)
                                addVertexWith2DPose(pose, nx, ny + 0.65f).setColor(col)
                                addVertexWith2DPose(pose, px, py + 0.65f).setColor(col)
                            }
                            px = nx
                            py = ny
                        }
                    }
                }
            }
        }
    }

    // =========================================================================
    // Input Handling (3D Raycast Picking, Dragging, Scroll, & CJK/IME Typing)
    // =========================================================================

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mx = event.x().toFloat()
        val my = event.y().toFloat()
        val btn = when (event.button()) {
            InputConstants.MOUSE_BUTTON_LEFT -> 0
            InputConstants.MOUSE_BUTTON_RIGHT -> 1
            InputConstants.MOUSE_BUTTON_MIDDLE -> 2
            else -> -99
        }
        if (btn == -99) return false

        VanGoghState.tapCount++
        particles.spawnClickRipple(mx, my)

        // 1. Minimized Golden Star Medallion Orb interaction
        if (VanGoghState.minimizedToOrb && portalAnim < 0.35f) {
            val orbCx = (VanGoghState.orbNormX * width).coerceIn(32f, width - 32f)
            val orbCy = (VanGoghState.orbNormY * height).coerceIn(32f, height - 32f)
            if (hypot(mx - orbCx, my - orbCy) <= 32f && btn == 0) {
                draggingOrb = true
                orbPressX = mx
                orbPressY = my
                orbMovedDist = 0f
                return true
            }
            return false
        }

        // 2. Zen Artwork Preview: clicking anywhere smoothly restores the UI chrome & Crescent Moon!
        if (VanGoghState.zenMode) {
            VanGoghState.zenMode = false
            VanGoghState.playChime(1.12f)
            return true
        }

        // 3. Module Settings Drawer (if open)
        if (settingsDrawer.isOpen && settingsDrawer.mouseClicked(mx, my, btn)) {
            return true
        }

        val prevSearchFocused = searchFocused
        searchFocused = false

        // 4. Detached 3D Crescent Moon Dock raycast hit-testing (closer Z-plane has priority!)
        lastCrescentSurface?.let { cres ->
            cres.raycast(mx, my)?.let { local ->
                val zRatio = cres.width / DESIGN_CRESCENT_W
                val dx = local.u / zRatio
                val dy = local.v / zRatio
                for (h in dockHits) {
                    if ((h.button == -1 || h.button == btn) && h.contains(dx, dy)) {
                        h.action(btn, dx, dy)
                        return true
                    }
                }
            }
        }

        // 5. Main Canvas 3D UI Surface raycast hit-testing
        lastUiSurface?.let { ui ->
            ui.raycast(mx, my)?.let { local ->
                val zRatio = ui.width / DESIGN_CANVAS_W
                val dx = local.u / zRatio
                val dy = local.v / zRatio
                for (i in uiHits.indices.reversed()) {
                    val h = uiHits[i]
                    if ((h.button == -1 || h.button == btn) && h.contains(dx, dy)) {
                        h.action(btn, dx, dy)
                        return true
                    }
                }
                if (btn == 0 && dx in 40f..(DESIGN_CANVAS_W - 40f) && dy in 40f..(DESIGN_CANVAS_H - 40f)) {
                    draggingWindow = true
                    dragWinStartMouseX = mx
                    dragWinStartMouseY = my
                    dragWinStartOffX = VanGoghState.windowOffsetX
                    dragWinStartOffY = VanGoghState.windowOffsetY
                    if (prevSearchFocused) syncTextInputFocus()
                    return true
                }
            }
        }

        if (prevSearchFocused) syncTextInputFocus()
        return false
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val mx = event.x().toFloat()
        val my = event.y().toFloat()

        if (draggingOrb) {
            orbMovedDist = max(orbMovedDist, hypot(mx - orbPressX, my - orbPressY))
            VanGoghState.orbNormX = (mx / max(1, width)).coerceIn(0.03f, 0.97f)
            VanGoghState.orbNormY = (my / max(1, height)).coerceIn(0.04f, 0.96f)
            VanGoghState.windowOffsetX = ((mx - width * 0.5f) * 0.36f).coerceIn(-width * 0.25f, width * 0.25f)
            VanGoghState.windowOffsetY = ((my - height * 0.5f) * 0.36f).coerceIn(-height * 0.22f, height * 0.22f)
            return true
        }

        if (settingsDrawer.mouseDragged(mx)) return true

        if (draggingVolume) {
            lastUiSurface?.let { ui ->
                ui.raycast(mx, my, requireInside = false)?.let { local ->
                    val zRatio = ui.width / DESIGN_CANVAS_W
                    val ldx = local.u / zRatio
                    VanGoghState.audioVolume = ((ldx - volumeTrackX0) / max(1f, volumeTrackW)).coerceIn(0f, 1f)
                }
            }
            return true
        }

        if (draggingScrollbar) {
            lastUiSurface?.let { ui ->
                ui.raycast(mx, my, requireInside = false)?.let { local ->
                    val zRatio = ui.width / DESIGN_CANVAS_W
                    val ldy = local.v / zRatio
                    val entries = VanGoghState.entriesFor(VanGoghState.activeTab, if (searchOpen) searchQuery else "")
                    val perPage = if (VanGoghState.activeTab == VanGoghState.Tab.ALL) 15 else 8
                    val totalPages = max(1, (entries.size + perPage - 1) / perPage)
                    val p = ((ldy - scrollBarTopY) / max(1f, scrollBarH)).coerceIn(0f, 1f)
                    pageByTab[VanGoghState.activeTab] = (p * (totalPages - 1)).roundToInt().coerceIn(0, totalPages - 1)
                }
            }
            return true
        }

        if (draggingWindow) {
            VanGoghState.windowOffsetX = (dragWinStartOffX + (mx - dragWinStartMouseX)).coerceIn(-width * 0.35f, width * 0.35f)
            VanGoghState.windowOffsetY = (dragWinStartOffY + (my - dragWinStartMouseY)).coerceIn(-height * 0.32f, height * 0.32f)
            return true
        }

        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (draggingOrb) {
            draggingOrb = false
            if (orbMovedDist <= 5f) {
                VanGoghState.minimizedToOrb = false
                VanGoghState.playChime(1.22f)
            }
            return true
        }
        draggingVolume = false
        draggingScrollbar = false
        draggingWindow = false
        if (settingsDrawer.mouseReleased()) return true
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (VanGoghState.minimizedToOrb || VanGoghState.zenMode) return false
        if (settingsDrawer.mouseScrolled(mouseX.toFloat(), mouseY.toFloat(), scrollY)) return true

        if (abs(scrollY) > 0.01) {
            val effectiveSearch = if (searchOpen) (searchQuery + preeditText) else ""
            val entries = VanGoghState.entriesFor(VanGoghState.activeTab, effectiveSearch)
            val isThreeCol = VanGoghState.activeTab == VanGoghState.Tab.ALL && !(searchOpen && effectiveSearch.isNotBlank() && entries.size <= 8)
            val perPage = if (isThreeCol) 15 else 8
            val totalPages = max(1, (entries.size + perPage - 1) / perPage)
            val cur = (pageByTab[VanGoghState.activeTab] ?: 0).coerceIn(0, totalPages - 1)
            val next = if (scrollY < 0.0) min(totalPages - 1, cur + 1) else max(0, cur - 1)
            if (next != cur) {
                pageByTab[VanGoghState.activeTab] = next
                pageFadeAnim = 0.25f
                VanGoghState.playChime(if (scrollY < 0.0) 0.96f else 1.08f)
            }
            return true
        }
        return false
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val key = event.key()
        if (settingsDrawer.keyPressed(event)) {
            return true
        }

        if (searchFocused) {
            when (key) {
                InputConstants.KEY_ESCAPE -> {
                    if (searchQuery.isNotEmpty()) {
                        searchQuery = ""
                        preeditText = ""
                    } else {
                        searchFocused = false
                        searchOpen = false
                    }
                    syncTextInputFocus()
                    return true
                }
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    searchFocused = false
                    syncTextInputFocus()
                    return true
                }
                InputConstants.KEY_BACKSPACE -> {
                    if (preeditText.isEmpty() && searchQuery.isNotEmpty()) {
                        val cpCount = searchQuery.codePointCount(0, searchQuery.length)
                        val endOff = searchQuery.offsetByCodePoints(0, cpCount - 1)
                        searchQuery = searchQuery.substring(0, endOff)
                        pageByTab[VanGoghState.activeTab] = 0
                    }
                    return true
                }
            }
            if (event.hasControlDown() && key == InputConstants.KEY_V) {
                val clip = mc.keyboardHandler.clipboard.replace("\n", "").replace("\r", "")
                if (clip.isNotEmpty()) {
                    searchQuery = (searchQuery + clip).take(36)
                    pageByTab[VanGoghState.activeTab] = 0
                }
                return true
            }
            return true
        }

        if (key == InputConstants.KEY_ESCAPE) {
            when {
                settingsDrawer.isOpen -> {
                    settingsDrawer.close()
                    return true
                }
                VanGoghState.zenMode -> {
                    VanGoghState.zenMode = false
                    return true
                }
                VanGoghState.minimizedToOrb -> {
                    VanGoghState.minimizedToOrb = false
                    onClose()
                    return true
                }
                else -> {
                    onClose()
                    return true
                }
            }
        }

        if (event.hasControlDown() && key == InputConstants.KEY_F && !VanGoghState.zenMode && !VanGoghState.minimizedToOrb) {
            searchOpen = true
            searchFocused = true
            syncTextInputFocus()
            VanGoghState.playChime(1.20f)
            return true
        }

        return super.keyPressed(event)
    }

    override fun preeditUpdated(event: PreeditEvent?): Boolean {
        if (!searchFocused) return false
        preeditText = event?.fullText() ?: ""
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (!searchFocused) return super.charTyped(event)
        val ch = event.codepointAsString()
        if (ch.isNotEmpty() && ch[0].code >= 32) {
            preeditText = ""
            if (searchQuery.length < 36) {
                searchQuery += ch
                pageByTab[VanGoghState.activeTab] = 0
            }
            return true
        }
        return true
    }

    override fun onClose() {
        searchFocused = false
        syncTextInputFocus()
        if (ModuleClickGui.enabled) {
            ModuleClickGui.enabled = false
        }
        super.onClose()
    }

    // =========================================================================
    // Math & Text Fit Helpers
    // =========================================================================

    private fun approach(cur: Float, target: Float, speed: Float, dt: Float): Float =
        cur + (target - cur) * (1f - exp(-speed * dt))

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / max(1e-5f, edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun easeOutCubic(x: Float): Float {
        val u = 1f - x.coerceIn(0f, 1f)
        return 1f - u * u * u
    }

    private fun easeOutQuart(x: Float): Float {
        val u = 1f - x.coerceIn(0f, 1f)
        return 1f - u * u * u * u
    }

    private fun easeInOutCubic(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).let { it * it * it } * 0.5f
    }
}
