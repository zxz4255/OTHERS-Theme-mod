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

import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.ccbluex.liquidbounce.utils.combat.shouldBeShown
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.core.BlockPos
import net.minecraft.resources.Identifier
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.projectile.hurtingprojectile.Fireball
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.joml.Matrix4f
import org.joml.Vector4f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 1:1 port of NeoRaven's `IndicatorsModule` (`TargetPointer` / `目标指向`).
 *
 * Projects tracked 3D targets (players, arrows, ender pearls, and fireballs) into screen space
 * around a configurable center circle, rendering the 3-ring NeoRaven indicator layout:
 * - Outer ring (`r`): Caret (`^`), Greater-than (`>`), or Triangle (`▲`) directional pointer
 * - Middle ring (`r - 13`): Frosted `0xDD17171E` pill badge displaying `"Xm"` distance
 * - Inner ring (`r - 26` / `r - 29`): Rotated arrow / ender pearl / fire charge / player face or held item
 * - Smooth `HudTransition` pop-in/pop-out easing (`0.90 -> 1.00` scale + alpha fade).
 */
object ModuleTargetPointer : ClientModule(
    name = "TargetPointer",
    category = ModuleCategories.RENDER,
    aliases = listOf("Indicators", "DirectionPointer", "EntityPointer"),
) {

    enum class PointerShape(override val tag: String) : Tagged {
        CARET("Caret"),
        GREATER_THAN("GreaterThan"),
        TRIANGLE("Triangle"),
    }

    private val pointerShape by enumChoice("Arrow", PointerShape.CARET)
    private val circleRadius by float("CircleRadius", 50f, 30f..200f)
    private val renderPlayers by boolean("RenderPlayers", true)
    private val renderArrows by boolean("RenderArrows", true)
    private val renderEnderPearls by boolean("RenderEnderPearls", true)
    private val renderFireballs by boolean("RenderFireballs", true)
    private val itemColors by boolean("ItemColors", true)
    private val renderItem by boolean("RenderItem", true)
    private val renderDistance by boolean("RenderDistance", true)
    private val renderOnlyThreats by boolean("RenderOnlyThreats", false)

    private val playerColor by color("PlayerColor", Color4b(255, 85, 85, 255))
    private val useTeamColor by boolean("UseTeamColor", true)
    private val arrowColor by color("ArrowColor", Color4b(255, 255, 255, 255))
    private val pearlColor by color("PearlColor", Color4b(210, 0, 255, 255))
    private val fireballColor by color("FireballColor", Color4b(255, 150, 0, 255))

    private val arrowStack by lazy(LazyThreadSafetyMode.NONE) { ItemStack(Items.ARROW) }
    private val pearlStack by lazy(LazyThreadSafetyMode.NONE) { ItemStack(Items.ENDER_PEARL) }
    private val fireballStack by lazy(LazyThreadSafetyMode.NONE) { ItemStack(Items.FIRE_CHARGE) }

    private enum class Kind {
        PLAYER,
        ARROW,
        ENDER_PEARL,
        FIREBALL,
    }

    private val firstSeenMs = Int2LongOpenHashMap().apply { defaultReturnValue(-1L) }
    private var hudReveal = 0f
    private var lastFrameNs = 0L

    private val viewProjMat = Matrix4f()
    private val clipVec = Vector4f()
    private val mutablePos = BlockPos.MutableBlockPos()

    private const val THREAT_DIST_SQ = 49.0 // 7.0^2 matching NeoRaven IndicatorsModule.threatDistSq
    private const val OWN_THROW_GRACE_MS = 400L
    private const val OWN_DIST_SQ = 8.0

    override fun onDisabled() {
        firstSeenMs.clear()
        hudReveal = 0f
        lastFrameNs = 0L
    }

    @Suppress("unused")
    private val overlayHandler = handler<OverlayRenderEvent> { event ->
        val level = world
        val self = player
        if (mc.gui.overlay() != null || mc.gui.hud.isHidden) return@handler

        val nowNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((nowNs - lastFrameNs) * 1.0e-9f).coerceIn(0.001f, 0.1f)
        lastFrameNs = nowNs
        val nowMs = System.currentTimeMillis()

        val partialTicks = event.tickDelta
        val camState = mc.gameRenderer.gameRenderState().levelRenderState.cameraRenderState
        viewProjMat.set(camState.projectionMatrix).mul(camState.viewRotationMatrix)
        val camPos = camState.pos

        val ctx = event.context
        val sw = ctx.guiWidth().toFloat()
        val sh = ctx.guiHeight().toFloat()
        if (sw < 4f || sh < 4f) return@handler
        val cx = sw * 0.5f
        val cy = sh * 0.5f

        val activeTargets = ArrayList<Pair<Entity, Kind>>(16)
        for (entity in level.entitiesForRendering()) {
            if (entity === self || !entity.isAlive) continue
            val kind = classifyEntity(entity, self, nowMs) ?: continue
            activeTargets.add(entity to kind)
        }

        // Prune stale entity IDs
        if (firstSeenMs.size > 128) {
            firstSeenMs.clear()
        }

        // NeoRaven HudTransition smooth reveal (speed ~ 8.5/s -> ~180ms pop-in/out)
        val targetReveal = if (activeTargets.isNotEmpty()) 1f else 0f
        val step = dt * 8.5f
        hudReveal = if (hudReveal < targetReveal) {
            min(targetReveal, hudReveal + step)
        } else {
            max(targetReveal, hudReveal - step)
        }

        if (hudReveal <= 0.005f || activeTargets.isEmpty()) return@handler
        val eased = hudReveal * hudReveal * (3f - 2f * hudReveal)
        val transScale = 0.90f + 0.10f * eased

        var r = circleRadius
        if (renderItem) {
            r += 20f
        }

        ctx.pose().withPush {
            translate(cx, cy)
            scale(transScale, transScale)
            translate(-cx, -cy)

            for (i in activeTargets.indices) {
                val (entity, kind) = activeTargets[i]
                renderIndicator(ctx, entity, kind, self, camPos.x, camPos.y, camPos.z, cx, cy, r, partialTicks, eased)
            }
        }
    }

    private fun classifyEntity(entity: Entity, self: Player, nowMs: Long): Kind? {
        return when (entity) {
            is Player -> {
                if (!renderPlayers || !entity.shouldBeShown()) return null
                Kind.PLAYER
            }
            is AbstractArrow -> {
                if (!renderArrows || entity.isInGround) return null
                if (entity.owner === self && self.distanceToSqr(entity) <= THREAT_DIST_SQ) return null
                if (renderOnlyThreats && !isProjectileThreat(entity, self, gravity = 0.05, drag = 0.99)) return null
                Kind.ARROW
            }
            is ThrownEnderpearl -> {
                if (!renderEnderPearls) return null
                val seenAt = ensureSeen(entity.id, nowMs)
                if (entity.owner === self && (nowMs - seenAt) <= OWN_THROW_GRACE_MS && self.distanceToSqr(entity) <= OWN_DIST_SQ) {
                    return null
                }
                if (renderOnlyThreats && !isProjectileThreat(entity, self, gravity = 0.03, drag = 0.99)) return null
                Kind.ENDER_PEARL
            }
            is Fireball -> {
                if (!renderFireballs) return null
                val seenAt = ensureSeen(entity.id, nowMs)
                if (entity.owner === self && (nowMs - seenAt) <= OWN_THROW_GRACE_MS && self.distanceToSqr(entity) <= OWN_DIST_SQ) {
                    return null
                }
                if (renderOnlyThreats && !isFireballThreat(entity, self)) return null
                Kind.FIREBALL
            }
            else -> null
        }
    }

    private fun ensureSeen(id: Int, nowMs: Long): Long {
        val existing = firstSeenMs.get(id)
        if (existing != -1L) return existing
        firstSeenMs.put(id, nowMs)
        return nowMs
    }

    /**
     * Exact NeoRaven `IndicatorsModule.shouldRender` linear ray-march threat test for fireballs (`range = 200`, `step = 0.5`).
     */
    private fun isFireballThreat(entity: Entity, self: Player): Boolean {
        val level = mc.level ?: return false
        val vel = entity.deltaMovement
        val mx = if (vel.lengthSqr() > 1.0e-6) vel.x else (entity.x - entity.xo)
        val my = if (vel.lengthSqr() > 1.0e-6) vel.y else (entity.y - entity.yo)
        val mz = if (vel.lengthSqr() > 1.0e-6) vel.z else (entity.z - entity.zo)
        val spd = kotlin.math.sqrt(mx * mx + my * my + mz * mz)
        if (spd < 1.0e-4) return false

        val stepLen = 0.5
        val sx = (mx / spd) * stepLen
        val sy = (my / spd) * stepLen
        val sz = (mz / spd) * stepLen
        var x = entity.x
        var y = entity.y
        var z = entity.z

        for (i in 0 until 400) {
            if (self.distanceToSqr(x, y, z) <= THREAT_DIST_SQ) {
                return true
            }
            mutablePos.set(Mth.floor(x), Mth.floor(y), Mth.floor(z))
            val state = level.getBlockState(mutablePos)
            if (!state.isAir && state.fluidState.isEmpty && !state.getCollisionShape(level, mutablePos).isEmpty) {
                break
            }
            x += sx
            y += sy
            z += sz
        }
        return false
    }

    private fun isProjectileThreat(entity: Projectile, self: Player, gravity: Double, drag: Double): Boolean {
        val level = mc.level ?: return false
        var x = entity.x
        var y = entity.y
        var z = entity.z
        var vx = entity.deltaMovement.x
        var vy = entity.deltaMovement.y
        var vz = entity.deltaMovement.z
        if (vx * vx + vy * vy + vz * vz < 1.0e-5) return false

        for (tick in 0 until 160) {
            if (self.distanceToSqr(x, y, z) <= THREAT_DIST_SQ) {
                return true
            }
            x += vx
            y += vy
            z += vz
            mutablePos.set(Mth.floor(x), Mth.floor(y), Mth.floor(z))
            val state = level.getBlockState(mutablePos)
            if (!state.isAir && state.fluidState.isEmpty && !state.getCollisionShape(level, mutablePos).isEmpty) {
                break
            }
            vx *= drag
            vy = vy * drag - gravity
            vz *= drag
        }
        return false
    }

    @Suppress("LongParameterList")
    private fun renderIndicator(
        ctx: GuiGraphicsExtractor,
        entity: Entity,
        kind: Kind,
        self: Player,
        camX: Double,
        camY: Double,
        camZ: Double,
        cx: Float,
        cy: Float,
        r: Float,
        partialTicks: Float,
        alphaMul: Float,
    ) {
        val pos = entity.getPosition(partialTicks)
        val wx = pos.x
        val wy = pos.y + entity.bbHeight * 0.5
        val wz = pos.z

        clipVec.set(
            (wx - camX).toFloat(),
            (wy - camY).toFloat(),
            (wz - camZ).toFloat(),
            1.0f,
        ).mul(viewProjMat)

        val inFront = clipVec.w > 0.001f
        val invW = 1.0f / max(abs(clipVec.w), 0.001f)
        val ndcX = clipVec.x * invW
        val ndcY = clipVec.y * invW

        // Screen-space delta from center (matches NeoRaven: flip when behind camera!)
        var dx = ndcX * cx
        var dy = -ndcY * cy
        if (!inFront) {
            dx = -dx
            dy = -dy
        }

        val screenDist = hypot(dx, dy)
        // Hide indicator when entity is already visible inside the central crosshair circle
        if (inFront && screenDist < r + 15f) {
            return
        }
        if (screenDist < 1.0e-4f) return

        val sinA = dx / screenDist
        val cosA = dy / screenDist
        val rotDeg = (atan2(dy.toDouble(), dx.toDouble()) * (180.0 / PI) + 90.0).toFloat()

        val baseArgb = resolveColor(entity, kind)
        val pointerArgb = applyAlpha(baseArgb, alphaMul)

        // 1) Outer Ring (`r`): Caret / GreaterThan / Triangle pointer
        val px = cx + r * sinA
        val py = cy + r * cosA
        drawPointerShape(ctx, px, py, sinA, cosA, rotDeg, pointerArgb)

        // 2) Middle Ring (`r - 13`): Frosted `0xDD17171E` distance pill `"Xm"` (scale = 0.8)
        if (renderDistance) {
            val dBlocks = self.distanceTo(entity).toInt()
            val label = "${dBlocks}m"
            val distX = cx + (r - 13f) * sinA
            val distY = cy + (r - 13f) * cosA
            val fontSize = 7.2f
            val textW = UiDraw.measureText(label, fontSize, UiFontWeight.MEDIUM)
            val pillW = textW + 6f
            val pillH = 10.5f
            val pillBg = applyAlpha(0xDD17171E.toInt(), alphaMul)
            val textCol = applyAlpha(0xFFFFFFFF.toInt(), alphaMul)
            UiDraw.fillBox(
                ctx,
                distX - pillW * 0.5f,
                distY - pillH * 0.5f,
                pillW,
                pillH,
                pillBg,
                radius = 4.2f,
            )
            UiDraw.drawText(
                ctx,
                label,
                distX - textW * 0.5f,
                distY - UiDraw.lineHeight(fontSize, UiFontWeight.MEDIUM) * 0.48f,
                fontSize,
                textCol,
                UiFontWeight.MEDIUM,
                shadow = true,
            )
        }

        // 3) Inner Ring (`r - 26` for rotated Arrow, `r - 29` for Pearl / Fireball / Player)
        if (renderItem && alphaMul > 0.15f) {
            when (kind) {
                Kind.ARROW -> {
                    val ix = cx + (r - 26f) * sinA
                    val iy = cy + (r - 26f) * cosA
                    ctx.pose().withPush {
                        translate(ix, iy)
                        rotate(((rotDeg - 45f) * (PI.toFloat() / 180f)))
                        ctx.item(arrowStack, -8, -8)
                    }
                }
                Kind.ENDER_PEARL -> {
                    val ix = cx + (r - 29f) * sinA
                    val iy = cy + (r - 29f) * cosA
                    ctx.pose().withPush {
                        translate(ix, iy)
                        ctx.item(pearlStack, -8, -8)
                    }
                }
                Kind.FIREBALL -> {
                    val ix = cx + (r - 29f) * sinA
                    val iy = cy + (r - 29f) * cosA
                    ctx.pose().withPush {
                        translate(ix, iy)
                        ctx.item(fireballStack, -8, -8)
                    }
                }
                Kind.PLAYER -> {
                    val p = entity as Player
                    val ix = cx + (r - 29f) * sinA
                    val iy = cy + (r - 29f) * cosA
                    val held = p.mainHandItem
                    if (!held.isEmpty) {
                        ctx.pose().withPush {
                            translate(ix, iy)
                            scale(0.85f, 0.85f)
                            ctx.item(held, -8, -8)
                        }
                    } else {
                        val skinTex: Identifier = when (p) {
                            is AbstractClientPlayer -> p.skin.body().texturePath()
                            else -> DefaultPlayerSkin.get(p.uuid).body().texturePath()
                        }
                        UiDraw.drawPlayerFaceRounded(
                            ctx,
                            skinTex,
                            ix - 6.5f,
                            iy - 6.5f,
                            13f,
                            3.5f,
                            argb = applyAlpha(0xFFFFFFFF.toInt(), alphaMul),
                        )
                    }
                }
            }
        }
    }

    private fun drawPointerShape(
        ctx: GuiGraphicsExtractor,
        px: Float,
        py: Float,
        sinA: Float,
        cosA: Float,
        rotDeg: Float,
        argb: Int,
    ) {
        // Outward unit vector along (sinA, cosA); perpendicular right unit vector is (-cosA, sinA)
        val outX = sinA
        val outY = cosA
        val rightX = -cosA
        val rightY = sinA

        when (pointerShape) {
            PointerShape.CARET -> {
                // Exact NeoRaven 35-deg Caret (`len = 9.0`, `off = 5.0`, `lineWidth = 2.0`)
                val aRad = 35.0f * (PI.toFloat() / 180f)
                val wingSpan = sin(aRad) * 9.0f   // ~5.16
                val wingBack = cos(aRad) * 9.0f   // ~7.37
                val tipX = px + outX * 5.0f
                val tipY = py + outY * 5.0f
                val lX = tipX - outX * wingBack - rightX * wingSpan
                val lY = tipY - outY * wingBack - rightY * wingSpan
                val rX = tipX - outX * wingBack + rightX * wingSpan
                val rY = tipY - outY * wingBack + rightY * wingSpan
                UiDraw.drawLineSegment(ctx, lX, lY, tipX, tipY, 2.0f, argb)
                UiDraw.drawLineSegment(ctx, tipX, tipY, rX, rY, 2.0f, argb)
            }
            PointerShape.GREATER_THAN -> {
                // Narrower sharp ">" chevron matching NeoRaven Greater_than
                val tipX = px + outX * 4.6f
                val tipY = py + outY * 4.6f
                val lX = tipX - outX * 6.8f - rightX * 3.6f
                val lY = tipY - outY * 6.8f - rightY * 3.6f
                val rX = tipX - outX * 6.8f + rightX * 3.6f
                val rY = tipY - outY * 6.8f + rightY * 3.6f
                UiDraw.drawLineSegment(ctx, lX, lY, tipX, tipY, 1.8f, argb)
                UiDraw.drawLineSegment(ctx, tipX, tipY, rX, rY, 1.8f, argb)
            }
            PointerShape.TRIANGLE -> {
                // Exact NeoRaven `Render3D.circle(0, 0, 5.0, 3, color)` equilateral triangle pointing outward
                val rad = 5.2f
                val tipX = px + outX * rad
                val tipY = py + outY * rad
                val baseBack = rad * 0.5f
                val baseHalf = rad * 0.8660254f
                val bLX = px - outX * baseBack - rightX * baseHalf
                val bLY = py - outY * baseBack - rightY * baseHalf
                val bRX = px - outX * baseBack + rightX * baseHalf
                val bRY = py - outY * baseBack + rightY * baseHalf

                val minX = min(tipX, min(bLX, bRX)) - 1f
                val minY = min(tipY, min(bLY, bRY)) - 1f
                val maxX = max(tipX, max(bLX, bRX)) + 1f
                val maxY = max(tipY, max(bLY, bRY)) + 1f
                ctx.drawCustomElement(
                    pipeline = ClientRenderPipelines.GUI.triangles(false),
                    bounds = ctx.getBounds(minX, minY, maxX, maxY),
                ) { pose ->
                    addVertexWith2DPose(pose, tipX, tipY).setColor(argb)
                    addVertexWith2DPose(pose, bLX, bLY).setColor(argb)
                    addVertexWith2DPose(pose, bRX, bRY).setColor(argb)
                }
            }
        }
    }

    private fun resolveColor(entity: Entity, kind: Kind): Int {
        if (!itemColors) return 0xFFFFFFFF.toInt()
        return when (kind) {
            Kind.PLAYER -> {
                if (useTeamColor && entity is Player) {
                    val teamRgb = entity.teamColor
                    if (teamRgb != 0xFFFFFF && teamRgb != 0) {
                        return (0xFF shl 24) or (teamRgb and 0xFFFFFF)
                    }
                }
                playerColor.argb
            }
            Kind.ARROW -> arrowColor.argb
            Kind.ENDER_PEARL -> pearlColor.argb
            Kind.FIREBALL -> fireballColor.argb
        }
    }

    private fun applyAlpha(argb: Int, alphaMul: Float): Int {
        val baseA = (argb ushr 24) and 0xFF
        val outA = (baseA * alphaMul).toInt().coerceIn(0, 255)
        return (outA shl 24) or (argb and 0x00FFFFFF)
    }
}
