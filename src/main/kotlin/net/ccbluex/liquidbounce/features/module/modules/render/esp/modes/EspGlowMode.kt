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
package net.ccbluex.liquidbounce.features.module.modules.render.esp.modes

import com.mojang.blaze3d.pipeline.RenderTarget
import net.ccbluex.liquidbounce.event.events.DrawOutlinesEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.modules.render.esp.ModuleESP.getColor
import net.ccbluex.liquidbounce.render.drawVerticalLine
import net.ccbluex.liquidbounce.render.engine.EspPharosRenderer
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.utils.entity.RenderedEntities
import net.ccbluex.liquidbounce.utils.entity.getActualHealth
import net.ccbluex.liquidbounce.utils.entity.interpolateCurrentPosition
import net.ccbluex.liquidbounce.utils.render.WorldToScreen
import net.minecraft.world.phys.AABB

object EspGlowMode : EspMode("Glow", requiresTrueSight = true) {

    val pharosGlow by boolean("Pharos", true)
    val fillAlpha by float("FillAlpha", 0.30f, 0.0f..0.85f)
    val outlineWidth by float("OutlineWidth", 1.65f, 1.0f..4.0f, "px")
    val glareSpread by float("GlareSpread", 1.85f, 0.6f..3.2f, "x")
    val bloomStrength by float("BloomStrength", 1.18f, 0.0f..2.5f)
    val limbContour by float("LimbContour", 0.85f, 0.0f..1.5f)
    val rimColor by color("RimColor", Color4b(255, 244, 255, 255))
    val glowColor by color("GlowColor", Color4b(208, 146, 255, 255))
    val targetReticle by boolean("TargetReticle", true)
    val healthBar by boolean("HealthBar", true)

    fun renderOutlineOverlay(target: RenderTarget, maskTarget: RenderTarget): Boolean {
        if (!running || !pharosGlow) return false
        EspPharosRenderer.render(
            target = target,
            maskTarget = maskTarget,
            fillAlpha = fillAlpha,
            outlineWidth = outlineWidth,
            glareSpread = glareSpread,
            bloomStrength = bloomStrength,
            internalEdgeStrength = limbContour,
            rimColor = rimColor,
            glowColor = glowColor,
        )
        return true
    }

    @Suppress("unused")
    val renderHandler = handler<DrawOutlinesEvent> { event ->
        if (RenderedEntities.isEmpty()) {
            return@handler
        }

        event.markDirty()
    }

    /**
     * Renders the sleek `pharos1.mp4` (`ph_160.37s.jpg`) thin vertical left-side health bar
     * alongside the soft-glare holographic ESP silhouette.
     */
    @Suppress("unused")
    private val overlayHandler = handler<OverlayRenderEvent> { event ->
        if (!pharosGlow || !healthBar || RenderedEntities.isEmpty()) {
            return@handler
        }

        val guiScaleFactor = mc.window.guiScale.coerceAtLeast(1).toFloat()
        val barThickness = (1.6f / guiScaleFactor).coerceAtLeast(0.75f)
        val borderPad = (0.85f / guiScaleFactor).coerceAtLeast(0.45f)
        val spacing = 4.5f / guiScaleFactor

        val bgDark = Color4b(14, 10, 22, 195)
        val lowHpColor = Color4b(255, 118, 186, 245)
        val midHpColor = Color4b(218, 162, 255, 245)
        val highHpColor = Color4b(245, 236, 255, 250)

        for (entity in RenderedEntities) {
            if (entity === mc.player && mc.options.cameraType.isFirstPerson) {
                continue
            }
            val pos = entity.interpolateCurrentPosition(event.tickDelta)
            val dims = entity.getDimensions(entity.pose)
            val halfW = dims.width.toDouble() * 0.5
            val box = AABB(
                pos.x - halfW,
                pos.y,
                pos.z - halfW,
                pos.x + halfW,
                pos.y + dims.height.toDouble(),
                pos.z + halfW,
            )
            val rect = WorldToScreen.calculateScreenRect(box) ?: continue
            if (rect.h < 4.0f) continue

            val actualHp = entity.getActualHealth()
            val maxHp = entity.maxHealth.coerceAtLeast(1f)
            val pct = (actualHp / maxHp).coerceIn(0f, 1f)
            val fillH = rect.h * pct

            val hpTint = if (pct < 0.5f) {
                lowHpColor.interpolateTo(midHpColor, (pct * 2.0f).toDouble())
            } else {
                midHpColor.interpolateTo(highHpColor, ((pct - 0.5f) * 2.0f).toDouble())
            }

            // Force solid alpha on the fill line for crisp readability
            val barColor = getColor(entity).interpolateTo(hpTint, 0.78).with(a = 245)

            with(event.context) {
                pose().withPush {
                    translate(rect.x1 - spacing - barThickness, rect.y1)
                    drawVerticalLine(
                        x = -borderPad,
                        y1 = -borderPad,
                        y2 = rect.h + borderPad,
                        thickness = barThickness + borderPad * 2.0f,
                        color = bgDark,
                    )
                    if (fillH > 0.2f) {
                        drawVerticalLine(
                            x = 0.0f,
                            y1 = rect.h - fillH,
                            y2 = rect.h,
                            thickness = barThickness,
                            color = barColor,
                        )
                    }
                }
            }
        }
    }

    override fun disable() {
        EspPharosRenderer.close()
        super.disable()
    }
}
