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
package net.ccbluex.liquidbounce.features.module.modules.render

import it.unimi.dsi.fastutil.floats.Float2IntFunction
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.combat.ModuleAimbot
import net.ccbluex.liquidbounce.features.module.modules.combat.elytratarget.ModuleElytraTarget
import net.ccbluex.liquidbounce.features.module.modules.combat.killaura.ModuleKillAura
import net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura.ModuleKrsKillAura
import net.ccbluex.liquidbounce.features.module.modules.combat.tpaura.ModuleTpAura
import net.ccbluex.liquidbounce.render.drawCircle
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.combat.shouldBeAttacked
import net.ccbluex.liquidbounce.utils.entity.interpolateCurrentPosition
import net.ccbluex.liquidbounce.utils.render.WorldToScreen
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import java.awt.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 visual reproduction of Solstice (`https://github.com/Itsme-64/solstice-master`) Aura Target Rendering
 * (`Aura::onRenderEvent` + `Interface::ColorThemes` + `ColorUtils::LerpColors` / `ColorUtils::Rainbow`).
 *
 * Projects an orbiting ring of anti-aliased 2D screen-space spheres with soft outer halos (`1.5x` radius at `0.3` alpha)
 * and solid inner cores (`1.0x` radius at `1.0` alpha) oscillating vertically along the target's hitbox with Solstice's
 * exact `EaseInOutExpo` curve, timing (`800 / (speed - 0.2)` ms), angular velocity (`speed * 30 deg/s`), and distance
 * scaling (`1 / (dist + 2.5) * 100 * multiplier`).
 */
@Suppress("MagicNumber")
object ModuleTargetRendering : ClientModule(
    "TargetRendering",
    ModuleCategories.RENDER,
    aliases = listOf("SolsticeTargetRender", "SolsticeSpheres"),
) {

    enum class SolsticeTheme(override val tag: String, val palette: List<Color4b>) : Tagged {
        TRANS(
            "Trans",
            listOf(
                Color4b(91, 206, 250, 255),
                Color4b(245, 169, 184, 255),
                Color4b(255, 255, 255, 255),
                Color4b(245, 169, 184, 255),
            ),
        ),
        RAINBOW("Rainbow", emptyList()),
        BUBBLEGUM(
            "Bubblegum",
            listOf(
                Color4b(255, 99, 202, 255),
                Color4b(255, 195, 195, 255),
                Color4b(146, 245, 255, 255),
                Color4b(249, 255, 148, 255),
                Color4b(135, 255, 176, 255),
            ),
        ),
        WATERMELON(
            "Watermelon",
            listOf(
                Color4b(255, 70, 70, 255),
                Color4b(139, 0, 0, 255),
                Color4b(144, 238, 144, 255),
                Color4b(34, 139, 34, 255),
                Color4b(204, 255, 204, 255),
            ),
        ),
        SUNSET(
            "Sunset",
            listOf(
                Color4b(213, 32, 0, 255),
                Color4b(239, 118, 39, 255),
                Color4b(255, 154, 86, 255),
                Color4b(255, 255, 255, 255),
                Color4b(209, 98, 164, 255),
                Color4b(181, 86, 144, 255),
            ),
        ),
        POISON(
            "Poison",
            listOf(
                Color4b(115, 222, 70, 255),
                Color4b(67, 201, 89, 255),
                Color4b(41, 230, 94, 255),
                Color4b(12, 210, 83, 255),
                Color4b(87, 211, 72, 255),
                Color4b(57, 210, 124, 255),
            ),
        ),
        CUSTOM("Custom", emptyList()),
    }

    // Exact Solstice Aura.hpp visual settings & defaults
    private val upDownSpeed by float("UpDownSpeed", 1.2f, 0.0f..20.0f)
    private val spheresAmount by int("SpheresAmount", 12, 0..20)
    private val spheresSizeMultiplier by float("SpheresSizeMultiplier", 0.2f, 0.0f..3.0f)
    private val spheresSize by float("SpheresSize", 4.0f, 0.0f..20.0f)
    private val spheresMinSize by float("SpheresMinSize", 2.60f, 0.0f..20.0f)
    private val spheresRadius by float("SpheresRadius", 0.9f, 0.0f..2.0f)

    // Exact Solstice Interface.hpp Color Theme settings & defaults
    private val theme by enumChoice("Theme", SolsticeTheme.BUBBLEGUM)
    private val colorSpeed by float("ColorSpeed", 3.0f, 0.01f..20.0f)
    private val saturation by float("Saturation", 1.0f, 0.0f..1.0f)
    private val colorsCount by int("Colors", 3, 1..6)
    private val color1 by color("Color1", Color4b(255, 0, 0, 255))
    private val color2 by color("Color2", Color4b(255, 127, 0, 255))
    private val color3 by color("Color3", Color4b(255, 214, 0, 255))
    private val color4 by color("Color4", Color4b(0, 255, 0, 255))
    private val color5 by color("Color5", Color4b(0, 0, 255, 255))
    private val color6 by color("Color6", Color4b(139, 0, 255, 255))

    // Target filtering & optional manual attack fallback
    private val onlyPlayers by boolean("OnlyPlayers", false)
    private val includeManualAttack by boolean("IncludeManualAttack", false)

    // Animation state matching Solstice static locals in Aura::onRenderEvent
    private var pct = 0.0f
    private var reversed = false
    private var lastReversalMs = 0L
    private var angleOffset = 0.0f
    private var lastFrameNanos = 0L

    private var manualTarget: LivingEntity? = null
    private var manualTargetTimeMs = 0L

    override val tag: String
        get() = theme.tag

    override fun onEnabled() {
        val now = System.currentTimeMillis()
        pct = 0.0f
        reversed = false
        lastReversalMs = now
        angleOffset = 0.0f
        lastFrameNanos = System.nanoTime()
    }

    override fun onDisabled() {
        manualTarget = null
        manualTargetTimeMs = 0L
        lastFrameNanos = 0L
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        manualTarget = null
        manualTargetTimeMs = 0L
        lastFrameNanos = 0L
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        if (!includeManualAttack) return@handler
        val entity = event.entity
        if (entity is LivingEntity && entity.shouldBeAttacked()) {
            manualTarget = entity
            manualTargetTimeMs = System.currentTimeMillis()
        }
    }

    private fun resolveActiveTarget(): LivingEntity? {
        val krsTarget = if (ModuleKrsKillAura.running) ModuleKrsKillAura.closestEntity else null
        if (isValidRenderTarget(krsTarget)) return krsTarget

        val auraTarget = if (ModuleKillAura.running) ModuleKillAura.targetTracker.target else null
        if (isValidRenderTarget(auraTarget)) return auraTarget

        val tpAuraTarget = if (ModuleTpAura.running) ModuleTpAura.targetSelector.targets().firstOrNull() else null
        if (isValidRenderTarget(tpAuraTarget)) return tpAuraTarget

        val aimbotTarget = if (ModuleAimbot.running) ModuleAimbot.targetTracker.target else null
        if (isValidRenderTarget(aimbotTarget)) return aimbotTarget

        val elytraTarget = if (ModuleElytraTarget.running) ModuleElytraTarget.target else null
        if (isValidRenderTarget(elytraTarget)) return elytraTarget

        if (includeManualAttack) {
            val cached = manualTarget
            if (isValidRenderTarget(cached) && System.currentTimeMillis() - manualTargetTimeMs <= 1500L) {
                return cached
            }
        }

        return null
    }

    private fun isValidRenderTarget(entity: LivingEntity?): Boolean {
        if (entity == null || entity === mc.player || !entity.isAlive || entity.isRemoved) return false
        if (onlyPlayers && entity !is Player) return false
        return true
    }

    /**
     * Verbatim port of Solstice `EaseInOutExpo(float pct)` from `Aura.cpp` lines 243-251.
     */
    private fun easeInOutExpo(value: Float): Float {
        return if (value < 0.5f) {
            (2.0f.pow(16.0f * value) - 1.0f) / 510.0f
        } else {
            1.0f - 0.5f * 2.0f.pow(-16.0f * (value - 0.5f))
        }
    }

    private fun wrapDegreesSymmetric(angle: Float): Float {
        var wrapped = (angle + 180.0f) % 360.0f
        if (wrapped < 0.0f) wrapped += 360.0f
        return wrapped - 180.0f
    }

    private fun getCustomColors(): List<Color4b> {
        val all = listOf(color1, color2, color3, color4, color5, color6)
        return all.subList(0, colorsCount.coerceIn(1, 6))
    }

    /**
     * Verbatim port of `ColorUtils::getThemedColor(0)` (`ColorUtils::Rainbow` & `ColorUtils::LerpColors`).
     */
    private fun getSolsticeThemedColor(index: Int, nowMs: Long): Color4b {
        val speed = colorSpeed.coerceAtLeast(0.01f)
        if (theme == SolsticeTheme.RAINBOW) {
            val periodMs = max(1, (speed * 1000.0f).toInt())
            val hue = ((nowMs + index) % periodMs).toFloat() / periodMs.toFloat()
            val rgb = Color.HSBtoRGB(hue, saturation.coerceIn(0.0f, 1.0f), 1.0f)
            return Color4b((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF, 255)
        }

        val palette = if (theme == SolsticeTheme.CUSTOM) getCustomColors() else theme.palette
        if (palette.isEmpty()) return Color4b.WHITE
        if (palette.size == 1) return palette[0].with(a = 255)

        val cycleTime = max(1.0f, 10000.0f / speed)
        val cycleInt = max(1, cycleTime.toInt())
        val angle = ((nowMs + index) % cycleInt).toFloat()
        val segmentTime = cycleTime / palette.size.toFloat()
        val rawIndex = (angle / segmentTime).toInt().coerceIn(0, palette.size - 1)
        val frac = (angle / segmentTime - rawIndex).coerceIn(0.0f, 1.0f)

        val start = palette[rawIndex]
        val end = palette[(rawIndex + 1) % palette.size]
        val r = (start.r + (end.r - start.r) * frac).roundToInt().coerceIn(0, 255)
        val g = (start.g + (end.g - start.g) * frac).roundToInt().coerceIn(0, 255)
        val b = (start.b + (end.b - start.b) * frac).roundToInt().coerceIn(0, 255)
        return Color4b(r, g, b, 255)
    }

    @Suppress("unused")
    private val overlayRenderHandler = handler<OverlayRenderEvent> { event ->
        val player = mc.player ?: return@handler
        if (mc.level == null) return@handler

        val nowNanos = System.nanoTime()
        val dtSeconds = if (lastFrameNanos == 0L) {
            1.0f / 60.0f
        } else {
            ((nowNanos - lastFrameNanos) * 1.0e-9f).coerceIn(0.0f, 0.25f)
        }
        lastFrameNanos = nowNanos

        val nowMs = System.currentTimeMillis()
        if (lastReversalMs == 0L) {
            lastReversalMs = nowMs
        }

        val target = resolveActiveTarget() ?: return@handler
        val count = spheresAmount
        if (count <= 0) return@handler

        val playerPos = player.interpolateCurrentPosition(event.tickDelta)
        val actorPos = target.interpolateCurrentPosition(event.tickDelta)

        // Solstice expands min by -0.1 and max by +0.1, then adds another +0.1 to topOfHitbox.y
        val bottomY = actorPos.y - 0.1
        val topY = actorPos.y + target.bbHeight.toDouble() + 0.2

        // Solstice distance attenuation: distance = glm::distance(playerPos, actorPos) + 2.5f
        val distance = max(0.001f, playerPos.distanceTo(actorPos).toFloat() + 2.5f)
        val sizeFactor = if (spheresSize > 0.0f) spheresSize / 4.0f else 0.0f
        var scaledSphereSize = (1.0f / distance) * 100.0f * spheresSizeMultiplier * sizeFactor
        if (scaledSphereSize < 1.0f) scaledSphereSize = 1.0f
        if (scaledSphereSize < spheresMinSize) scaledSphereSize = spheresMinSize

        // Convert physical-pixel ImGui radius into Minecraft GUI-scaled coordinates
        val pixelToGui = mc.window.guiScaledWidth.toFloat() / mc.window.width.coerceAtLeast(1).toFloat()
        val guiCoreRadius = scaledSphereSize * pixelToGui
        if (guiCoreRadius <= 0.01f) return@handler
        val guiGlowRadius = guiCoreRadius * 1.5f

        // Solstice vertical ping-pong timing & EaseInOutExpo interpolation
        val speed = upDownSpeed
        if (speed > 0.201f) {
            val visualTimeMs = (800.0 / (speed - 0.2)).toLong().coerceAtLeast(1L)
            if (nowMs - lastReversalMs > visualTimeMs) {
                reversed = !reversed
                lastReversalMs = nowMs
                pct = if (reversed) 1.0f else 0.0f
            }
        }
        pct += if (!reversed) (speed * dtSeconds) else -(speed * dtSeconds)
        pct = pct.coerceIn(0.0f, 1.0f)

        val ringY = Mth.lerp(easeInOutExpo(pct).toDouble(), bottomY, topY)

        // Solstice horizontal angular spin: angleOffset += (mUpDownSpeed.mValue * 30.f) * dt
        angleOffset = wrapDegreesSymmetric(angleOffset + (speed * 30.0f) * dtSeconds)
        val orbitRadius = spheresRadius.toDouble()

        // Solstice ColorUtils::getThemedColor(0) + glowColor (alpha = 0.3f)
        val coreColor = getSolsticeThemedColor(0, nowMs)
        val glowColor = coreColor.with(a = (0.3f * 255.0f).roundToInt().coerceIn(0, 255))
        val coreColorFn = Float2IntFunction { coreColor.argb }
        val glowColorFn = Float2IntFunction { glowColor.argb }

        val ctx = event.context
        val degToRad = (PI / 180.0).toFloat()

        for (i in 0 until count) {
            var angle = (i.toFloat() / count.toFloat()) * 360.0f + angleOffset
            angle = wrapDegreesSymmetric(angle)
            val rad = angle * degToRad

            val worldPoint = Vec3(
                actorPos.x + orbitRadius * cos(rad).toDouble(),
                ringY,
                actorPos.z + orbitRadius * sin(rad).toDouble(),
            )

            val screenPos = WorldToScreen.calculateScreenPos(worldPoint) ?: continue

            ctx.drawCircle(
                x = screenPos.x,
                y = screenPos.y,
                radius = guiGlowRadius,
                innerRadius = 0f,
                colorGetter = glowColorFn,
            )
            ctx.drawCircle(
                x = screenPos.x,
                y = screenPos.y,
                radius = guiCoreRadius,
                innerRadius = 0f,
                colorGetter = coreColorFn,
            )
        }
    }
}
