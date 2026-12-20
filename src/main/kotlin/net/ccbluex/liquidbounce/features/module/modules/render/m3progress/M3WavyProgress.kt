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
 *
 * Ported from Matr1ze/NeoRaven `M3WavyProgress` (Apache-2.0 / GPLv3):
 * https://github.com/Matr1ze/NeoRaven
 */

package net.ccbluex.liquidbounce.features.module.modules.render.m3progress

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawTexQuad
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.renderer.texture.DynamicTexture
import java.util.function.Supplier
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Stateful Material 3 circular wavy progress renderer with critically damped progress spring
 * (`omega = sqrt(50)`), 10%..90% wave amplitude envelope (`0.5s` ramp using M3 standard /
 * accelerate cubic Béziers), 60 Hz texture upload throttling, linear edge-clamped filtering,
 * and deferred `DynamicTexture` retirement safe for MC 26.3's deferred `GuiRenderer`.
 */
internal class M3WavyProgress(
    initialSize: Double = M3WavyShape.LOGICAL_SIZE,
    initialThickness: Double = M3WavyShape.DEFAULT_THICKNESS,
) {

    var size: Double = initialSize.coerceAtLeast(1.0)
    var primaryColor: Int = DEFAULT_PRIMARY
    var secondaryContainerColor: Int = DEFAULT_SECONDARY_CONTAINER
    var indeterminate: Boolean = true
    var motionEnabled: Boolean = true

    private var shape: M3WavyShape = M3WavyShape(initialThickness)

    private var targetProgress: Double = 0.0
    private var progress: Double = 0.0
    private var velocity: Double = 0.0
    private var amplitudePlayhead: Double = 0.0
    private var amplitude: Double = 0.0

    private var lastFrameNanos: Long = 0L
    private var animSeconds: Double = 0.0
    private var lastUploadNanos: Long = 0L

    private var lastRenderedSide: Int = 0
    private var lastRenderedIndeterminate: Boolean = false
    private var lastRenderedProgressQ: Int = Int.MIN_VALUE
    private var lastRenderedAmpQ: Int = Int.MIN_VALUE
    private var lastRenderedPrimary: Int = 0
    private var lastRenderedSecondary: Int = 0
    private var lastRenderedThickness: Double = Double.NaN
    private var dirty: Boolean = true

    private var texture: DynamicTexture? = null
    private var textureSide: Int = 0
    private var pendingClose: DynamicTexture? = null

    fun setThickness(thickness: Double) {
        val clamped = thickness.coerceIn(M3WavyShape.MIN_THICKNESS, M3WavyShape.MAX_THICKNESS)
        if (abs(clamped - shape.thickness) > 1e-4) {
            shape = M3WavyShape(clamped)
            dirty = true
        }
    }

    fun setColors(primaryArgb: Int, secondaryContainerArgb: Int) {
        if (primaryArgb != primaryColor || secondaryContainerArgb != secondaryContainerColor) {
            primaryColor = primaryArgb
            secondaryContainerColor = secondaryContainerArgb
            dirty = true
        }
    }

    fun setProgress(value: Double, animate: Boolean = true) {
        val clamped = value.coerceIn(0.0, 1.0)
        indeterminate = false
        targetProgress = clamped
        if (!animate || !motionEnabled) {
            progress = clamped
            velocity = 0.0
            val inBand = clamped in AMP_BAND_LOW..AMP_BAND_HIGH
            amplitudePlayhead = if (inBand) 1.0 else 0.0
            amplitude = if (inBand) 1.0 else 0.0
            dirty = true
        }
    }

    fun setIndeterminateMode(enabled: Boolean) {
        if (indeterminate != enabled) {
            indeterminate = enabled
            dirty = true
        }
    }

    fun draw(ctx: GuiGraphicsExtractor, centerX: Float, centerY: Float, drawSize: Float = size.toFloat()) {
        // Retire any texture replaced on a previous frame after GuiRenderer has flushed it
        flushPendingClose()

        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) {
            0.0
        } else {
            ((now - lastFrameNanos) / 1.0e9).coerceIn(0.0, MAX_DT_SECONDS)
        }
        lastFrameNanos = now

        stepSimulation(dt)

        val guiScale = mc.window.guiScale.toDouble().coerceAtLeast(1.0)
        // 2x physical supersampling, quantized to 16px steps & capped at 512px for Android/Pojav safety
        val rawSide = ceil(drawSize.toDouble() * guiScale * 2.0).toInt()
        val side = (((rawSide + 15) / 16) * 16).coerceIn(MIN_TEX_SIDE, MAX_TEX_SIDE)

        val resized = texture == null || textureSide != side
        val progressQ = (progress * 4096.0).toInt()
        val ampQ = (amplitude * 1024.0).toInt()
        val stateChanged = dirty ||
            resized ||
            indeterminate != lastRenderedIndeterminate ||
            primaryColor != lastRenderedPrimary ||
            secondaryContainerColor != lastRenderedSecondary ||
            shape.thickness != lastRenderedThickness ||
            (indeterminate && motionEnabled) ||
            progressQ != lastRenderedProgressQ ||
            ampQ != lastRenderedAmpQ

        if (stateChanged && (resized || now - lastUploadNanos >= UPLOAD_INTERVAL_NANOS)) {
            val tex = ensureTexture(side)
            val pixels = tex.pixels
            if (pixels != null) {
                shape.rasterize(
                    pixels = pixels,
                    side = side,
                    seconds = animSeconds,
                    progress = progress,
                    indeterminate = indeterminate,
                    amplitudeFraction = amplitude,
                    primaryArgb = primaryColor,
                    secondaryContainerArgb = secondaryContainerColor,
                )
                tex.upload()
                lastUploadNanos = now
                lastRenderedSide = side
                lastRenderedIndeterminate = indeterminate
                lastRenderedProgressQ = progressQ
                lastRenderedAmpQ = ampQ
                lastRenderedPrimary = primaryColor
                lastRenderedSecondary = secondaryContainerColor
                lastRenderedThickness = shape.thickness
                dirty = false
            }
        }

        val tex = texture ?: return
        val padScale = if (textureSide > 4) textureSide.toFloat() / (textureSide - 4).toFloat() else 1.0f
        val half = drawSize * 0.5f * padScale
        val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
        val setup = TextureSetup.singleTexture(tex.textureView, sampler)
        ctx.drawTexQuad(
            textureSetup = setup,
            x0 = centerX - half,
            y0 = centerY - half,
            x1 = centerX + half,
            y1 = centerY + half,
            u1 = 0f,
            v1 = 0f,
            u2 = 1f,
            v2 = 1f,
            argb = -1,
            pipeline = ClientRenderPipelines.GUI.PremultipliedTexture,
        )
    }

    private fun stepSimulation(dt: Double) {
        if (dt <= 0.0) return
        if (indeterminate) {
            if (motionEnabled) {
                animSeconds += dt
            }
            amplitudePlayhead = 1.0
            amplitude = 1.0
            return
        }

        if (!motionEnabled) {
            progress = targetProgress
            velocity = 0.0
        } else {
            // Critically damped spring: omega = sqrt(50) (matches NeoRaven M3WavyProgress verbatim)
            val off = progress - targetProgress
            if (abs(off) < SPRING_EPS && abs(velocity) < SPRING_EPS) {
                progress = targetProgress
                velocity = 0.0
            } else {
                val c = velocity + SPRING_OMEGA * off
                val decay = exp(-SPRING_OMEGA * dt)
                progress = (targetProgress + (off + c * dt) * decay).coerceIn(0.0, 1.0)
                velocity = (velocity - SPRING_OMEGA * c * dt) * decay
            }
        }

        // 10%..90% wave amplitude hysteresis envelope (0.5s transition)
        val on = progress in AMP_BAND_LOW..AMP_BAND_HIGH
        if (!motionEnabled) {
            amplitudePlayhead = if (on) 1.0 else 0.0
            amplitude = amplitudePlayhead
        } else {
            val dir = if (on) 1.0 else -1.0
            amplitudePlayhead = (amplitudePlayhead + dir * dt / AMP_RAMP_SECONDS).coerceIn(0.0, 1.0)
            amplitude = if (on) {
                M3WavyShape.standardEase(amplitudePlayhead)
            } else {
                M3WavyShape.accelerateEase(amplitudePlayhead)
            }
        }
    }

    private fun ensureTexture(side: Int): DynamicTexture {
        val current = texture
        if (current != null && textureSide == side) {
            return current
        }
        if (current != null) {
            flushPendingClose()
            pendingClose = current
        }
        val image = NativeImage(side, side, true)
        val created = object : DynamicTexture(Supplier { "M3WavyProgress ${side}x${side}" }, image) {
            init {
                sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            }
        }
        texture = created
        textureSide = side
        return created
    }

    private fun flushPendingClose() {
        val old = pendingClose ?: return
        pendingClose = null
        runCatching { old.close() }
    }

    /** Schedules safe GPU release; call when hidden or on world change. */
    fun release() {
        flushPendingClose()
        val current = texture
        if (current != null) {
            texture = null
            textureSide = 0
            pendingClose = current
        }
        lastFrameNanos = 0L
        lastUploadNanos = 0L
        dirty = true
    }

    fun tickDeferredRelease() {
        flushPendingClose()
    }

    companion object {
        const val DEFAULT_PRIMARY = 0xFF6750A4.toInt()
        const val DEFAULT_SECONDARY_CONTAINER = 0xFFE8DEF8.toInt()

        private val SPRING_OMEGA = sqrt(50.0)
        private const val SPRING_EPS = 1.0e-7
        private const val AMP_BAND_LOW = 0.1
        private const val AMP_BAND_HIGH = 0.9
        private const val AMP_RAMP_SECONDS = 0.5
        private const val MAX_DT_SECONDS = 0.1
        private const val UPLOAD_INTERVAL_NANOS = 16_666_667L // 60 Hz

        private const val MIN_TEX_SIDE = 64
        private const val MAX_TEX_SIDE = 512
    }
}
