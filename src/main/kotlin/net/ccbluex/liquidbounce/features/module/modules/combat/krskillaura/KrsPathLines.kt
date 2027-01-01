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
package net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura

import net.ccbluex.liquidbounce.event.EventListener
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.render.WorldToScreen
import net.minecraft.client.CameraType
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.phys.Vec3
import org.joml.Vector4f
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 port of Krs `PathLines` + `RenderColors` + `NanoVGTheme` screen-projected glowing polylines.
 */
object KrsPathLines : EventListener {

    private const val MAX_LINES = 16
    private const val MAX_POINTS = 512
    private const val NEAR_W = 0.05f
    private const val FADE_IN_SECONDS = 0.12f
    private const val FADE_OUT_SECONDS = 0.35f
    private const val HOLD_NANOS = 1_500_000_000L
    private const val LIFT = 0.05
    private const val GLOW_ALPHA = 0.2f
    private const val EDGE_ALPHA = 0.95f
    private const val GLOW_WIDTH = 4.5f
    private const val EDGE_WIDTH = 1.35f
    private const val JOIN_FAN_SEGMENTS = 6

    val COLOR_DEFAULT = Color4b(255, 255, 255, 255)
    val COLOR_LINE = Color4b(0xED, 0xED, 0xED, 255)
    val COLOR_LINE_SECONDARY = Color4b(0x8C, 0x8C, 0x92, 255)
    val KILL_AURA_TELEPORT = COLOR_LINE
    val KILL_AURA_PREDICTION = COLOR_LINE_SECONDARY
    val TARGET_STRAFE = COLOR_LINE

    private val lines = Array(MAX_LINES) { Line() }
    private val staging = Line()
    private val clip = Vector4f()
    private var lineCount = 0
    private var lastFrameNanos = 0L

    fun init() {
        // Touching the singleton registers event handlers.
    }

    fun show(owner: Any, from: Vec3?, path: List<Vec3>, color: Color4b = COLOR_DEFAULT) {
        put(owner, owner, from, path, color)
    }

    fun show(owner: Any, key: Any, from: Vec3?, path: List<Vec3>, color: Color4b = COLOR_DEFAULT) {
        put(owner, key, from, path, color)
    }

    fun hide(owner: Any, key: Any) {
        val now = System.nanoTime()
        for (i in 0 until lineCount) {
            val line = lines[i]
            if (line.owner === owner && line.key == key && line.holdUntilNanos - now > 0L) {
                line.holdUntilNanos = now
            }
        }
    }

    private fun put(owner: Any?, key: Any?, from: Vec3?, path: List<Vec3>?, color: Color4b?) {
        if (owner == null || key == null || path.isNullOrEmpty()) return

        staging.pointCount = 0
        if (from != null) {
            staging.add(from)
        }
        var idx = 0
        val n = path.size
        while (idx < n && staging.pointCount < MAX_POINTS) {
            staging.add(path[idx])
            idx++
        }
        if (staging.pointCount < 2) return

        var line: Line? = null
        for (i in 0 until lineCount) {
            if (lines[i].owner === owner && lines[i].key == key) {
                line = lines[i]
                break
            }
        }

        val fresh = line == null
        if (line == null) {
            if (lineCount < MAX_LINES) {
                line = lines[lineCount++]
            } else {
                var oldest = lines[0]
                for (i in 1 until lineCount) {
                    if (lines[i].holdUntilNanos < oldest.holdUntilNanos) {
                        oldest = lines[i]
                    }
                }
                line = oldest
            }
        }

        System.arraycopy(staging.points, 0, line.points, 0, staging.pointCount * 3)
        line.pointCount = staging.pointCount
        line.owner = owner
        line.key = key
        line.color = color ?: COLOR_DEFAULT
        line.holdUntilNanos = System.nanoTime() + HOLD_NANOS
        if (fresh) {
            line.alpha = 0f
        }
        line.commandCount = 0
    }

    private fun removeAt(index: Int) {
        val last = --lineCount
        val removed = lines[index]
        removed.owner = null
        removed.key = null
        lines[index] = lines[last]
        lines[last] = removed
    }

    fun clear() {
        for (i in 0 until lineCount) {
            lines[i].owner = null
            lines[i].key = null
        }
        lineCount = 0
        lastFrameNanos = 0L
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        clear()
    }

    @Suppress("unused")
    private val overlayRenderHandler = handler<OverlayRenderEvent> { event ->
        if (lineCount == 0) {
            lastFrameNanos = 0L
            return@handler
        }

        val now = System.nanoTime()
        val deltaSeconds = if (lastFrameNanos == 0L) {
            0f
        } else {
            min(0.1f, (now - lastFrameNanos) / 1_000_000_000f)
        }
        lastFrameNanos = now

        for (i in lineCount - 1 downTo 0) {
            val line = lines[i]
            val active = now - line.holdUntilNanos < 0L
            line.alpha = if (active) {
                min(1f, line.alpha + deltaSeconds / FADE_IN_SECONDS)
            } else {
                max(0f, line.alpha - deltaSeconds / FADE_OUT_SECONDS)
            }
            if (!active && line.alpha <= 0f) {
                removeAt(i)
            }
        }

        if (lineCount == 0) {
            lastFrameNanos = 0L
            return@handler
        }

        if (mc.player == null || mc.level == null || mc.gui.hud.isHidden && mc.options.cameraType == CameraType.FIRST_PERSON) {
            return@handler
        }

        val screenWidth = mc.window.guiScaledWidth.toFloat()
        val screenHeight = mc.window.guiScaledHeight.toFloat()
        if (screenWidth <= 0f || screenHeight <= 0f) return@handler

        var anyProjected = false
        for (i in 0 until lineCount) {
            if (project(lines[i], screenWidth, screenHeight)) {
                anyProjected = true
            }
        }

        if (!anyProjected) return@handler

        val context = event.context
        for (i in 0 until lineCount) {
            val line = lines[i]
            val opacity = (line.color.a / 255f) * line.alpha
            if (opacity > 0f && line.commandCount > 1) {
                drawPolyline(context, line, opacity)
            }
        }
    }

    private fun project(line: Line, screenWidth: Float, screenHeight: Float): Boolean {
        line.commandCount = 0
        if (line.alpha <= 0f) return false

        val clipPoints = line.clipPoints
        for (i in 0 until line.pointCount) {
            val offset = i * 3
            val worldVec = Vec3(line.points[offset], line.points[offset + 1] + LIFT, line.points[offset + 2])
            if (WorldToScreen.calculateClipPos(worldVec, clip)) {
                clipPoints[offset] = clip.x
                clipPoints[offset + 1] = clip.y
                clipPoints[offset + 2] = clip.w
            } else {
                clipPoints[offset + 2] = -1f
            }
        }

        var connected = false
        for (i in 0 until line.pointCount - 1) {
            val from = i * 3
            val to = from + 3
            var fromX = clipPoints[from]
            var fromY = clipPoints[from + 1]
            var fromW = clipPoints[from + 2]
            var toX = clipPoints[to]
            var toY = clipPoints[to + 1]
            var toW = clipPoints[to + 2]

            if (fromW < NEAR_W && toW < NEAR_W) {
                connected = false
                continue
            }

            val fromClipped = fromW < NEAR_W
            if (fromClipped) {
                val t = (NEAR_W - fromW) / (toW - fromW)
                fromX += (toX - fromX) * t
                fromY += (toY - fromY) * t
                fromW = NEAR_W
            }
            val toClipped = toW < NEAR_W
            if (toClipped) {
                val t = (NEAR_W - toW) / (fromW - toW)
                toX += (fromX - toX) * t
                toY += (fromY - toY) * t
                toW = NEAR_W
            }

            if (!connected || fromClipped) {
                line.addCommand(true, toScreenX(fromX, fromW, screenWidth), toScreenY(fromY, fromW, screenHeight))
            }
            line.addCommand(false, toScreenX(toX, toW, screenWidth), toScreenY(toY, toW, screenHeight))
            connected = !toClipped
        }

        return line.commandCount > 1
    }

    private fun toScreenX(clipX: Float, clipW: Float, screenWidth: Float): Float =
        (clipX / clipW * 0.5f + 0.5f) * screenWidth

    private fun toScreenY(clipY: Float, clipW: Float, screenHeight: Float): Float =
        (0.5f - clipY / clipW * 0.5f) * screenHeight

    private fun drawPolyline(context: GuiGraphicsExtractor, line: Line, opacity: Float) {
        val glowAlpha = (GLOW_ALPHA * opacity * 255f).roundToInt().coerceIn(0, 255)
        val edgeAlpha = (EDGE_ALPHA * opacity * 255f).roundToInt().coerceIn(0, 255)
        val glowArgb = line.color.with(a = glowAlpha).argb
        val edgeArgb = line.color.with(a = edgeAlpha).argb

        if (glowAlpha <= 0 && edgeAlpha <= 0) return

        context.drawCustomElement(pipeline = ClientRenderPipelines.GUI.triangles(false)) { pose ->
            if (glowAlpha > 0) {
                emitStrokePass(this, pose, line, GLOW_WIDTH * 0.5f, glowArgb)
            }
            if (edgeAlpha > 0) {
                emitStrokePass(this, pose, line, EDGE_WIDTH * 0.5f, edgeArgb)
            }
        }
    }

    private fun emitStrokePass(
        vertices: com.mojang.blaze3d.vertex.VertexConsumer,
        pose: org.joml.Matrix3x2f,
        line: Line,
        halfWidth: Float,
        argb: Int,
    ) {
        val commands = line.commands
        val moves = line.moveCommands
        var prevX = 0f
        var prevY = 0f
        var hasPrev = false
        var segCountInSubpath = 0

        for (i in 0 until line.commandCount) {
            val x = commands[i * 2]
            val y = commands[i * 2 + 1]
            if (moves[i] || !hasPrev) {
                prevX = x
                prevY = y
                hasPrev = true
                segCountInSubpath = 0
                continue
            }

            val dx = x - prevX
            val dy = y - prevY
            val len = hypot(dx, dy)
            if (len > 1e-3f) {
                val nx = -dy / len * halfWidth
                val ny = dx / len * halfWidth

                val ax = prevX + nx
                val ay = prevY + ny
                val bx = prevX - nx
                val by = prevY - ny
                val cx = x - nx
                val cy = y - ny
                val ex = x + nx
                val ey = y + ny

                vertices.addVertexWith2DPose(pose, ax, ay).setColor(argb)
                vertices.addVertexWith2DPose(pose, bx, by).setColor(argb)
                vertices.addVertexWith2DPose(pose, cx, cy).setColor(argb)

                vertices.addVertexWith2DPose(pose, ax, ay).setColor(argb)
                vertices.addVertexWith2DPose(pose, cx, cy).setColor(argb)
                vertices.addVertexWith2DPose(pose, ex, ey).setColor(argb)

                if (segCountInSubpath > 0) {
                    emitRoundJoinDisc(vertices, pose, prevX, prevY, halfWidth, argb)
                }
                segCountInSubpath++
                prevX = x
                prevY = y
            }
        }
    }

    private fun emitRoundJoinDisc(
        vertices: com.mojang.blaze3d.vertex.VertexConsumer,
        pose: org.joml.Matrix3x2f,
        cx: Float,
        cy: Float,
        radius: Float,
        argb: Int,
    ) {
        val step = (Math.PI * 2.0 / JOIN_FAN_SEGMENTS).toFloat()
        var prevX = cx + radius
        var prevY = cy
        for (s in 1..JOIN_FAN_SEGMENTS) {
            val angle = s * step
            val nextX = cx + cos(angle) * radius
            val nextY = cy + sin(angle) * radius
            vertices.addVertexWith2DPose(pose, cx, cy).setColor(argb)
            vertices.addVertexWith2DPose(pose, prevX, prevY).setColor(argb)
            vertices.addVertexWith2DPose(pose, nextX, nextY).setColor(argb)
            prevX = nextX
            prevY = nextY
        }
    }

    private class Line {
        var owner: Any? = null
        var key: Any? = null
        var color: Color4b = COLOR_DEFAULT
        var holdUntilNanos: Long = 0L
        var alpha: Float = 0f
        var pointCount: Int = 0
        val points = DoubleArray(MAX_POINTS * 3)
        val clipPoints = FloatArray(MAX_POINTS * 3)
        var commandCount: Int = 0
        val moveCommands = BooleanArray(MAX_POINTS * 2)
        val commands = FloatArray(MAX_POINTS * 4)

        fun add(position: Vec3?) {
            if (position == null || !position.x.isFinite() || !position.y.isFinite() || !position.z.isFinite()) {
                return
            }
            if (pointCount >= MAX_POINTS) return

            if (pointCount > 0) {
                val prev = (pointCount - 1) * 3
                val dx = position.x - points[prev]
                val dy = position.y - points[prev + 1]
                val dz = position.z - points[prev + 2]
                if (dx * dx + dy * dy + dz * dz < 1.0E-6) {
                    return
                }
            }

            val index = pointCount++ * 3
            points[index] = position.x
            points[index + 1] = position.y
            points[index + 2] = position.z
        }

        fun addCommand(move: Boolean, x: Float, y: Float) {
            if (!x.isFinite() || !y.isFinite() || commandCount >= moveCommands.size) return
            moveCommands[commandCount] = move
            val offset = commandCount * 2
            commands[offset] = x
            commands[offset + 1] = y
            commandCount++
        }
    }
}
