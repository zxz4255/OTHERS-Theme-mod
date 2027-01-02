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
 * Ported from Matr1ze/NeoRaven `BreakProgressModule` (GPLv3):
 * https://github.com/Matr1ze/NeoRaven
 */

package net.ccbluex.liquidbounce.features.module.modules.render.m3progress

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.misc.music.onyx.material.Theme
import net.ccbluex.liquidbounce.features.module.modules.world.fucker.ModuleFucker
import net.ccbluex.liquidbounce.features.module.modules.world.packetmine.ModulePacketMine
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.utils.render.BreakingProgress
import net.ccbluex.liquidbounce.utils.render.WorldToScreen
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Break Progress (`挖掘进度`) — displays block mining progress in `Circle` (7 rotating glowing
 * Material 3 expressive gallery shapes via [M3MiningProgress]), `Percentage`, `Seconds`, or `Raw`
 * mode, anchored either over the mined block (`Block`, matching NeoRaven's `-0.02266667f` 3D
 * billboard perspective scale) or around the screen crosshair (`Center`).
 *
 * Note: defaults to [Mode.CIRCLE] (upstream NeoRaven defaulted to `Percentage`) so the requested
 * MD3 progress ring is immediately visible when enabling the module.
 */
object ModuleBreakProgress : ClientModule(
    name = "BreakProgress",
    category = ModuleCategories.RENDER,
    aliases = listOf("MineProgress", "MiningProgress", "挖掘进度"),
) {

    enum class Mode(override val tag: String) : Tagged {
        CIRCLE("Circle"),
        PERCENTAGE("Percentage"),
        SECONDS("Seconds"),
        RAW("Raw"),
    }

    enum class CircleStyle(override val tag: String, val shapeIndex: Int) : Tagged {
        SOFT_BURST("SoftBurst", 0),
        COOKIE_9("Cookie9", 1),
        PENTAGON("Pentagon", 2),
        PILL("Pill", 3),
        SUNNY("Sunny", 4),
        COOKIE_4("Cookie4", 5),
        OVAL("Oval", 6),
    }

    enum class Anchor(override val tag: String) : Tagged {
        BLOCK("Block"),
        CENTER("Center"),
    }

    val mode by enumChoice("Mode", Mode.CIRCLE)
    val circleStyle by enumChoice("CircleStyle", CircleStyle.SOFT_BURST)
    val anchor by enumChoice("Anchor", Anchor.BLOCK)
    val scale by float("Scale", 1.0f, 0.5f..2.5f, "x")
    val showManual by boolean("ShowManual", true)
    val showBedAura by boolean("ShowBedAura", true)
    val showPacketMine by boolean("ShowPacketMine", true)
    val fadeIn by boolean("FadeIn", true)
    val followTheme by boolean("FollowTheme", true)
    val ringColor by color("Color", Color4b(0xD0, 0xBC, 0xFF, 255))
    val preview by boolean("Preview", false)

    // Matches upstream BreakProgressModule world billboard scale: `-0.02266667f` with size = 32
    private const val UPSTREAM_BILLBOARD_SCALE = 0.02266667
    private const val UPSTREAM_CIRCLE_UNITS = 32.0
    private const val CENTER_BASE_SIZE = 48.0f
    private const val MIN_RING_PX = 18.0f
    private const val MAX_RING_PX = 240.0f
    private const val PREVIEW_CYCLE_SECONDS = 3.2

    private val ring = M3MiningProgress()
    private var previewEpochNanos: Long = 0L

    override fun onDisabled() {
        previewEpochNanos = 0L
        ring.release()
        mc.execute { ring.tickDeferredRelease() }
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        previewEpochNanos = 0L
        ring.release()
        mc.execute { ring.tickDeferredRelease() }
    }

    @Suppress("unused")
    private val overlayRenderHandler = handler<OverlayRenderEvent> { event ->
        ring.tickDeferredRelease()

        val localPlayer = mc.player ?: return@handler
        val localLevel = mc.level ?: return@handler
        if (mc.gui.hud.isHidden || mc.gui.overlay() != null) return@handler

        val active = resolveBreakingProgress(localPlayer.isCreative, localPlayer.abilities.mayBuild)
        val ctx = event.context
        val guiW = ctx.guiWidth().toFloat()
        val guiH = ctx.guiHeight().toFloat()

        val progress: Float
        val sx: Float
        val sy: Float
        val ringSize: Float
        val label: String

        if (active != null) {
            previewEpochNanos = 0L
            progress = active.value.coerceIn(0.0f, 1.0f)
            if (progress <= 0.0f) {
                ring.resetRotation()
                return@handler
            }

            if (anchor == Anchor.CENTER) {
                sx = guiW * 0.5f
                sy = guiH * 0.5f
                ringSize = (CENTER_BASE_SIZE * scale).coerceIn(MIN_RING_PX, MAX_RING_PX)
            } else {
                val pos = active.pos
                val centerWorld = Vec3(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5)
                val centerScreen = WorldToScreen.calculateScreenPos(centerWorld) ?: return@handler

                val up = mc.gameRenderer.mainCamera().upVector()
                val halfWorld = UPSTREAM_CIRCLE_UNITS * 0.5 * UPSTREAM_BILLBOARD_SCALE
                val edgeWorld = Vec3(
                    centerWorld.x + up.x() * halfWorld,
                    centerWorld.y + up.y() * halfWorld,
                    centerWorld.z + up.z() * halfWorld,
                )
                val edgeScreen = WorldToScreen.calculateScreenPos(edgeWorld)
                val baseDiameter = if (edgeScreen != null) {
                    hypot(
                        (edgeScreen.x - centerScreen.x).toDouble(),
                        (edgeScreen.y - centerScreen.y).toDouble(),
                    ).toFloat() * 2.0f
                } else {
                    UPSTREAM_CIRCLE_UNITS.toFloat()
                }
                ringSize = (baseDiameter * scale).coerceIn(MIN_RING_PX, MAX_RING_PX)
                sx = centerScreen.x
                sy = centerScreen.y

                val margin = ringSize * 0.85f
                if (sx < -margin || sx > guiW + margin || sy < -margin || sy > guiH + margin) {
                    return@handler
                }
            }

            label = when (mode) {
                Mode.CIRCLE, Mode.PERCENTAGE -> "${(progress * 100.0f).toInt()}%"
                Mode.RAW -> String.format(Locale.ROOT, "%.2f", progress)
                Mode.SECONDS -> {
                    val state = localLevel.getBlockState(active.pos)
                    val deltaPerTick = state.getDestroyProgress(localPlayer, localLevel, active.pos)
                    if (deltaPerTick > 1.0e-6f) {
                        val seconds = max(0.0, (1.0 - progress) / deltaPerTick / 20.0)
                        String.format(Locale.ROOT, "%.1fs", seconds)
                    } else {
                        "\u221E"
                    }
                }
            }
        } else if (preview) {
            val now = System.nanoTime()
            if (previewEpochNanos == 0L) previewEpochNanos = now
            val elapsed = ((now - previewEpochNanos) / 1.0e9) % PREVIEW_CYCLE_SECONDS
            progress = (elapsed / PREVIEW_CYCLE_SECONDS).toFloat().coerceIn(0.02f, 1.0f)
            sx = guiW * 0.5f
            sy = guiH * 0.5f
            ringSize = (CENTER_BASE_SIZE * scale).coerceIn(MIN_RING_PX, MAX_RING_PX)
            label = when (mode) {
                Mode.CIRCLE, Mode.PERCENTAGE -> "${(progress * 100.0f).toInt()}%"
                Mode.RAW -> String.format(Locale.ROOT, "%.2f", progress)
                Mode.SECONDS -> String.format(
                    Locale.ROOT,
                    "%.1fs",
                    max(0.0, (1.0 - progress) * PREVIEW_CYCLE_SECONDS),
                )
            }
        } else {
            previewEpochNanos = 0L
            ring.resetRotation()
            return@handler
        }

        // Exact upstream NeoRaven fade-in alpha ramp: 26..240 (otherwise fixed 240)
        val opacityByte = if (fadeIn) {
            (26.0f + 214.0f * progress).roundToInt().coerceIn(26, 240)
        } else {
            240
        }

        if (mode == Mode.CIRCLE) {
            val baseRgb = if (followTheme) {
                Theme.scheme().primary and 0x00FFFFFF
            } else {
                ringColor.argb and 0x00FFFFFF
            }
            val userAlpha = if (followTheme) 1.0f else ringColor.a / 255.0f
            val finalAlpha = (opacityByte * userAlpha).roundToInt().coerceIn(0, 255)
            ring.draw(
                ctx = ctx,
                centerX = sx,
                centerY = sy,
                size = ringSize,
                shapeIndex = circleStyle.shapeIndex,
                fraction = progress,
                primaryArgb = (finalAlpha shl 24) or baseRgb,
                // Onyx Scheme.kt in this client is always dark (glow=0.50, track=0.16)
                dark = true,
            )
        }

        val font = mc.font
        val textW = font.width(label)
        val textScale = (ringSize / UPSTREAM_CIRCLE_UNITS.toFloat()).coerceIn(0.45f, 4.5f)
        val textColor = (opacityByte shl 24) or 0x00FFFFFF

        ctx.pose().withPush {
            translate(sx, sy)
            scale(textScale, textScale)
            translate(-textW * 0.5f, -3.5f)
            ctx.text(font, label, 0, 0, textColor, true)
        }
    }

    /**
     * Priority matches upstream `BreakProgressModule`:
     * 1. `ModuleFucker` (LiquidBounce BedAura equivalent, handles both vanilla & PacketMine targets)
     * 2. `ModulePacketMine` (standalone packet mining progress)
     * 3. Manual survival mining (`BreakingProgress.Provider.Default`, touch-safe on PojavLauncher)
     */
    private fun resolveBreakingProgress(isCreative: Boolean, mayBuild: Boolean): BreakingProgress? {
        if (showBedAura && ModuleFucker.running) {
            val bed = ModuleFucker.islandBreakingProgress()
            if (bed != null && bed.value > 0.0f) {
                return bed
            }
        }
        if (showPacketMine && ModulePacketMine.running) {
            val pm = ModulePacketMine.breakingProgress()
            if (pm != null && pm.value > 0.0f) {
                return pm
            }
        }
        if (showManual && !isCreative && mayBuild) {
            val manual = BreakingProgress.Provider.Default.breakingProgress()
            if (manual != null && manual.value > 0.0f) {
                return manual
            }
        }
        return null
    }
}
