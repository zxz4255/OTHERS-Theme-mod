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

import com.mojang.blaze3d.vertex.VertexConsumer
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.addVertex
import net.ccbluex.liquidbounce.render.drawCustomMesh
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.render.renderEnvironment
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.ItemTags
import net.minecraft.util.Mth
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4fc
import org.joml.Vector3f
import java.util.ArrayDeque
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * SwordQi (`剑气`) — fully customizable 3D crescent slash & flying energy wave renderer.
 *
 * Pure procedural `POSITION_COLOR` geometry rendered with reversed-Z depth-tested additive
 * (or translucent) blending — zero custom shaders required, works smoothly on both desktop
 * and Android/PojavLauncher/GL4ES.
 */
object ModuleSwordQi : ClientModule(
    "SwordQi",
    ModuleCategories.RENDER,
    aliases = listOf("SwordAura", "SlashWave", "QiWave", "BladeWave"),
) {

    enum class Trigger(override val tag: String) : Tagged {
        SWING("Swing"),
        ATTACK("Attack"),
        BOTH("Both"),
        AUTO("Auto"),
    }

    enum class Style(override val tag: String) : Tagged {
        CRESCENT("Crescent"),
        CROSS("Cross"),
        DOUBLE_ARC("DoubleArc"),
        RING("Ring"),
    }

    enum class ColorPreset(override val tag: String) : Tagged {
        CUSTOM("Custom"),
        RAINBOW("Rainbow"),
        ICE("Ice"),
        CRIMSON("Crimson"),
        JADE("Jade"),
        VOID("Void"),
        GOLD("Gold"),
    }

    // --- Trigger & Burst ---
    private val trigger by enumChoice("Trigger", Trigger.BOTH)
    private val onlySword by boolean("OnlySword", true)
    private val cooldown by int("Cooldown", 140, 0..2000, "ms")
    private val autoInterval by int("AutoInterval", 320, 60..2000, "ms").visibleWhen { trigger == Trigger.AUTO }
    private val burstCount by int("BurstCount", 1, 1..5)
    private val burstSpread by float("BurstSpread", 14f, 0f..60f, "°").visibleWhen { burstCount > 1 }
    private val onAttackBoost by boolean("OnAttackBoost", true)
    private val soundCue by boolean("SoundCue", false)

    // --- Geometry & Shape ---
    private val style by enumChoice("Style", Style.CRESCENT)
    private val arcAngle by float("ArcAngle", 125f, 30f..360f, "°")
    private val radius by float("Radius", 1.85f, 0.5f..5.0f, "m")
    private val expandScale by float("ExpandScale", 1.65f, 0.5f..4.0f, "x")
    private val thickness by float("Thickness", 0.42f, 0.06f..1.5f, "m")
    private val curveDepth by float("CurveDepth", 0.55f, 0.0f..2.0f, "m")
    private val verticalVolume by float("VerticalVolume", 0.14f, 0.0f..0.8f, "m")
    private val segments by int("Segments", 36, 12..72)
    private val glowLayers by int("GlowLayers", 3, 1..5)

    // --- Motion & Orientation ---
    private val forwardSpeed by float("ForwardSpeed", 11.5f, 0f..35f, "m/s")
    private val spawnDistance by float("SpawnDistance", 1.2f, 0.2f..3.5f, "m")
    private val spawnHeightOffset by float("HeightOffset", -0.18f, -1.5f..1.5f, "m")
    private val duration by int("Duration", 520, 120..2000, "ms")
    private val tiltAngle by float("TiltAngle", 20f, -90f..90f, "°")
    private val alternateTilt by boolean("AlternateTilt", true)
    private val randomTilt by float("RandomTilt", 8f, 0f..45f, "°")
    private val followPitch by boolean("FollowPitch", true)
    private val gravity by float("Gravity", 0f, -5f..5f, "m/s²")
    private val spinSpeed by float("SpinSpeed", 0f, -720f..720f, "°/s")
    private val maxActive by int("MaxActive", 24, 4..64)

    // --- Color, Blending & Sparks ---
    private val colorPreset by enumChoice("ColorPreset", ColorPreset.ICE)
    private val coreColor by color("CoreColor", Color4b(235, 250, 255, 255))
        .visibleWhen { colorPreset == ColorPreset.CUSTOM }
    private val edgeColor by color("EdgeColor", Color4b(70, 175, 255, 225))
        .visibleWhen { colorPreset == ColorPreset.CUSTOM }
    private val fadeColor by color("FadeColor", Color4b(115, 70, 255, 165))
        .visibleWhen { colorPreset == ColorPreset.CUSTOM }
    private val opacity by float("Opacity", 0.92f, 0.1f..1.0f)
    private val additive by boolean("Additive", true)
    private val throughWalls by boolean("ThroughWalls", false)
    private val edgeOutline by boolean("EdgeOutline", true)
    private val afterimageTrail by boolean("AfterimageTrail", true)
    private val sparks by boolean("Sparks", true)
    private val sparkCount by int("SparkCount", 10, 0..32).visibleWhen { sparks }

    // --- Runtime State ---
    private data class QiSpark(
        var x: Double,
        var y: Double,
        var z: Double,
        var vx: Double,
        var vy: Double,
        var vz: Double,
        val size: Float,
        val birthMs: Long,
        val lifeMs: Long,
        val r: Float,
        val g: Float,
        val b: Float,
    )

    private data class QiWave(
        val originX: Double,
        val originY: Double,
        val originZ: Double,
        val dirX: Double,
        val dirY: Double,
        val dirZ: Double,
        val baseRight: Vector3f,
        val baseUp: Vector3f,
        val rollRad: Float,
        val spinRadPerSec: Float,
        val birthMs: Long,
        val lifeMs: Long,
        val baseRadius: Float,
        val boost: Float,
        val style: Style,
        val arcDeg: Float,
        val hueOffset: Float,
    )

    private val activeWaves = ArrayDeque<QiWave>()
    private val activeSparks = ArrayDeque<QiSpark>()

    private var wasSwinging = false
    private var lastSwingAnim = 0f
    private var lastSpawnMs = 0L
    private var lastAutoMs = 0L
    private var tiltFlipSign = 1f

    override fun onDisabled() {
        activeWaves.clear()
        activeSparks.clear()
        wasSwinging = false
        lastSwingAnim = 0f
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        activeWaves.clear()
        activeSparks.clear()
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> {
        if (trigger == Trigger.ATTACK || trigger == Trigger.BOTH) {
            trySpawn(isAttack = true)
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val now = System.currentTimeMillis()
        if (trigger == Trigger.AUTO) {
            if (now - lastAutoMs >= autoInterval.toLong()) {
                lastAutoMs = now
                trySpawn(isAttack = false, ignoreCooldown = true)
            }
            return@handler
        }

        if (trigger == Trigger.SWING || trigger == Trigger.BOTH) {
            val swinging = player.isSwinging
            val swingAnim = player.getSwingAnimation(0f)
            val newSwing = (swinging && !wasSwinging) || (swinging && swingAnim < lastSwingAnim - 0.25f)
            wasSwinging = swinging
            lastSwingAnim = swingAnim
            if (newSwing) {
                trySpawn(isAttack = false)
            }
        } else {
            wasSwinging = false
            lastSwingAnim = 0f
        }
    }

    private fun isHoldingValidWeapon(): Boolean {
        if (!onlySword) return true
        return player.mainHandItem.`is`(ItemTags.SWORDS)
    }

    private fun trySpawn(isAttack: Boolean, ignoreCooldown: Boolean = false) {
        if (!isHoldingValidWeapon()) return

        val now = System.currentTimeMillis()
        if (!ignoreCooldown && now - lastSpawnMs < cooldown.toLong()) return
        lastSpawnMs = now

        val boost = if (isAttack && onAttackBoost) 1.24f else 1.0f
        val baseYaw = player.yRot
        val basePitch = if (followPitch) player.xRot else 0f
        val eye = player.eyePosition

        val count = burstCount.coerceIn(1, 5)
        for (i in 0 until count) {
            val spreadOffset = if (count == 1) {
                0f
            } else {
                (i - (count - 1) * 0.5f) * burstSpread
            }
            spawnSingleWave(
                eye = eye,
                yawDeg = baseYaw + spreadOffset,
                pitchDeg = basePitch,
                boost = boost,
                now = now,
                hueOffset = i * 0.08f,
            )
        }

        if (soundCue) {
            world.playLocalSound(
                eye.x, eye.y, eye.z,
                SoundEvents.PLAYER_ATTACK_SWEEP,
                SoundSource.PLAYERS,
                0.55f,
                0.95f + Random.nextFloat() * 0.22f,
                false,
            )
        }
    }

    private fun spawnSingleWave(
        eye: Vec3,
        yawDeg: Float,
        pitchDeg: Float,
        boost: Float,
        now: Long,
        hueOffset: Float,
    ) {
        val yawRad = Math.toRadians(yawDeg.toDouble())
        val pitchRad = Math.toRadians(pitchDeg.toDouble())
        val cosPitch = cos(pitchRad)
        val dirX = -sin(yawRad) * cosPitch
        val dirY = -sin(pitchRad)
        val dirZ = cos(yawRad) * cosPitch

        val forward = Vector3f(dirX.toFloat(), dirY.toFloat(), dirZ.toFloat()).normalize()
        val worldUp = if (abs(forward.y) > 0.96f) Vector3f(0f, 0f, 1f) else Vector3f(0f, 1f, 0f)
        val baseRight = Vector3f(forward).cross(worldUp).normalize()
        val baseUp = Vector3f(baseRight).cross(forward).normalize()

        val sign = if (alternateTilt) {
            val s = tiltFlipSign
            tiltFlipSign = -tiltFlipSign
            s
        } else {
            1f
        }
        val jitter = if (randomTilt > 0f) (Random.nextFloat() * 2f - 1f) * randomTilt else 0f
        val rollRad = Math.toRadians(((tiltAngle + jitter) * sign).toDouble()).toFloat()

        val ox = eye.x + dirX * spawnDistance
        val oy = eye.y + spawnHeightOffset + dirY * spawnDistance
        val oz = eye.z + dirZ * spawnDistance

        val wave = QiWave(
            originX = ox,
            originY = oy,
            originZ = oz,
            dirX = dirX,
            dirY = dirY,
            dirZ = dirZ,
            baseRight = baseRight,
            baseUp = baseUp,
            rollRad = rollRad,
            spinRadPerSec = Math.toRadians(spinSpeed.toDouble()).toFloat(),
            birthMs = now,
            lifeMs = duration.toLong(),
            baseRadius = radius * boost,
            boost = boost,
            style = style,
            arcDeg = if (style == Style.RING) 360f else arcAngle,
            hueOffset = hueOffset,
        )

        while (activeWaves.size >= maxActive) {
            activeWaves.removeFirst()
        }
        activeWaves.addLast(wave)

        if (sparks && sparkCount > 0) {
            val (_, edge, fade) = resolvePalette(hueOffset)
            val total = (sparkCount * boost).toInt().coerceIn(0, 48)
            val cRoll = cos(rollRad)
            val sRoll = sin(rollRad)
            val rightX = baseRight.x * cRoll + baseUp.x * sRoll
            val rightY = baseRight.y * cRoll + baseUp.y * sRoll
            val rightZ = baseRight.z * cRoll + baseUp.z * sRoll
            val halfArc = Math.toRadians((wave.arcDeg * 0.5f).toDouble()).toFloat()

            for (s in 0 until total) {
                val u = Random.nextFloat() * 2f - 1f
                val theta = u * halfArc
                val st = sin(theta)
                val ct = cos(theta)
                val rInit = wave.baseRadius * (0.7f + Random.nextFloat() * 0.45f)
                val sx = ox + rightX * (st * rInit) + dirX * (ct * curveDepth * rInit)
                val sy = oy + rightY * (st * rInit) + dirY * (ct * curveDepth * rInit)
                val sz = oz + rightZ * (st * rInit) + dirZ * (ct * curveDepth * rInit)
                val spd = (forwardSpeed * 0.65f + 2.5f + Random.nextFloat() * 5.0f)
                val mix = Random.nextFloat()
                activeSparks.addLast(
                    QiSpark(
                        x = sx,
                        y = sy,
                        z = sz,
                        vx = dirX * spd + (Random.nextDouble() - 0.5) * 3.8,
                        vy = dirY * spd + (Random.nextDouble() - 0.5) * 3.2,
                        vz = dirZ * spd + (Random.nextDouble() - 0.5) * 3.8,
                        size = 0.045f + Random.nextFloat() * 0.065f,
                        birthMs = now,
                        lifeMs = (duration * (0.55f + Random.nextFloat() * 0.55f)).toLong().coerceAtLeast(80L),
                        r = Mth.lerp(mix, edge.r / 255f, fade.r / 255f),
                        g = Mth.lerp(mix, edge.g / 255f, fade.g / 255f),
                        b = Mth.lerp(mix, edge.b / 255f, fade.b / 255f),
                    ),
                )
            }
            while (activeSparks.size > 384) {
                activeSparks.removeFirst()
            }
        }
    }

    private fun resolvePalette(hueOffset: Float): Triple<Color4b, Color4b, Color4b> = when (colorPreset) {
        ColorPreset.CUSTOM -> Triple(coreColor, edgeColor, fadeColor)
        ColorPreset.RAINBOW -> {
            val h = ((System.currentTimeMillis() % 4000L) / 4000f + hueOffset) % 1f
            val base = Color4b.ofHSB(h, 0.85f, 1.0f, 0.92f)
            val shifted = Color4b.ofHSB((h + 0.14f) % 1f, 0.88f, 0.98f, 0.68f)
            Triple(Color4b(255, 255, 255, 255), base, shifted)
        }
        ColorPreset.ICE -> Triple(
            Color4b(235, 252, 255, 255),
            Color4b(68, 195, 255, 230),
            Color4b(90, 95, 255, 165),
        )
        ColorPreset.CRIMSON -> Triple(
            Color4b(255, 238, 225, 255),
            Color4b(255, 52, 72, 235),
            Color4b(140, 12, 55, 170),
        )
        ColorPreset.JADE -> Triple(
            Color4b(235, 255, 245, 255),
            Color4b(45, 235, 165, 230),
            Color4b(16, 130, 145, 165),
        )
        ColorPreset.VOID -> Triple(
            Color4b(245, 225, 255, 255),
            Color4b(175, 65, 255, 235),
            Color4b(65, 22, 160, 175),
        )
        ColorPreset.GOLD -> Triple(
            Color4b(255, 252, 225, 255),
            Color4b(255, 196, 48, 235),
            Color4b(235, 98, 24, 175),
        )
    }

    @Suppress("unused")
    private val renderHandler = handler<WorldRenderEvent> { event ->
        val now = System.currentTimeMillis()
        while (activeWaves.isNotEmpty() && now - activeWaves.peekFirst().birthMs >= activeWaves.peekFirst().lifeMs) {
            activeWaves.removeFirst()
        }
        while (activeSparks.isNotEmpty() && now - activeSparks.peekFirst().birthMs >= activeSparks.peekFirst().lifeMs) {
            activeSparks.removeFirst()
        }

        if (activeWaves.isEmpty() && activeSparks.isEmpty()) return@handler

        val camPos = event.camera.position()
        val quadPipeline = if (additive) {
            ClientRenderPipelines.quadsAdditive(noDepthTest = throughWalls)
        } else {
            ClientRenderPipelines.quads(noDepthTest = throughWalls)
        }

        event.renderEnvironment {
            val matrix = poseStack.last().pose()

            // Pass 1: Layered glowing sword qi ribbons + afterimages + sparks
            drawCustomMesh(quadPipeline) {
                for (wave in activeWaves) {
                    val ageSec = (now - wave.birthMs) * 0.001f
                    val progress = (ageSec / (wave.lifeMs * 0.001f)).coerceIn(0f, 1f)
                    val eased = 1f - (1f - progress).pow(2.4f)
                    val fadeAlpha = (1f - progress.pow(1.45f)).coerceIn(0f, 1f) * opacity
                    val (core, edge, fade) = resolvePalette(wave.hueOffset)

                    renderWaveStyle(
                        vc = this,
                        matrix = matrix,
                        camPos = camPos,
                        wave = wave,
                        ageSec = ageSec,
                        eased = eased,
                        fadeAlpha = fadeAlpha,
                        core = core,
                        edge = edge,
                        fade = fade,
                    )

                    if (afterimageTrail && progress > 0.06f && forwardSpeed > 0.5f) {
                        val trailAge = max(0f, ageSec - 0.055f)
                        renderWaveStyle(
                            vc = this,
                            matrix = matrix,
                            camPos = camPos,
                            wave = wave,
                            ageSec = trailAge,
                            eased = (eased * 0.90f).coerceIn(0f, 1f),
                            fadeAlpha = fadeAlpha * 0.36f,
                            core = edge,
                            edge = fade,
                            fade = fade,
                            layerScaleOverride = 1,
                        )
                    }
                }

                // Render flying spark diamonds facing world axes
                for (sp in activeSparks) {
                    val ageSec = (now - sp.birthMs) * 0.001
                    val p = ((now - sp.birthMs).toFloat() / sp.lifeMs.toFloat()).coerceIn(0f, 1f)
                    val a = (1f - p * p) * opacity
                    if (a <= 0.01f) continue

                    val sx = (sp.x + sp.vx * ageSec - camPos.x).toFloat()
                    val sy = (sp.y + sp.vy * ageSec - 0.5 * gravity * ageSec * ageSec - camPos.y).toFloat()
                    val sz = (sp.z + sp.vz * ageSec - camPos.z).toFloat()
                    val szHalf = sp.size * (1f - p * 0.55f)

                    // Crossed billboard-free energy diamond (2 orthogonal quads)
                    addQuad(
                        matrix,
                        sx - szHalf, sy - szHalf, sz,
                        sx + szHalf, sy - szHalf, sz,
                        sx + szHalf, sy + szHalf, sz,
                        sx - szHalf, sy + szHalf, sz,
                        sp.r, sp.g, sp.b, a,
                    )
                    addQuad(
                        matrix,
                        sx, sy - szHalf, sz - szHalf,
                        sx, sy - szHalf, sz + szHalf,
                        sx, sy + szHalf, sz + szHalf,
                        sx, sy + szHalf, sz - szHalf,
                        sp.r, sp.g, sp.b, a,
                    )
                }
            }

            // Pass 2: Crisp razor-bright leading blade edge highlight
            if (edgeOutline && activeWaves.isNotEmpty()) {
                drawCustomMesh(ClientRenderPipelines.lines(noDepthTest = throughWalls)) {
                    for (wave in activeWaves) {
                        val ageSec = (now - wave.birthMs) * 0.001f
                        val progress = (ageSec / (wave.lifeMs * 0.001f)).coerceIn(0f, 1f)
                        val eased = 1f - (1f - progress).pow(2.4f)
                        val fadeAlpha = (1f - progress.pow(1.4f)).coerceIn(0f, 1f) * opacity
                        val (core, _, _) = resolvePalette(wave.hueOffset)
                        renderLeadingEdge(this, matrix, camPos, wave, ageSec, eased, fadeAlpha, core)
                    }
                }
            }
        }
    }

    private fun renderWaveStyle(
        vc: VertexConsumer,
        matrix: Matrix4fc,
        camPos: Vec3,
        wave: QiWave,
        ageSec: Float,
        eased: Float,
        fadeAlpha: Float,
        core: Color4b,
        edge: Color4b,
        fade: Color4b,
        layerScaleOverride: Int? = null,
    ) {
        val travel = forwardSpeed * ageSec
        val gravDrop = 0.5f * gravity * ageSec * ageSec
        val cx = (wave.originX + wave.dirX * travel - camPos.x).toFloat()
        val cy = (wave.originY + wave.dirY * travel - gravDrop - camPos.y).toFloat()
        val cz = (wave.originZ + wave.dirZ * travel - camPos.z).toFloat()
        val scale = Mth.lerp(eased, 1f, expandScale)
        val r = wave.baseRadius * scale
        val thick = thickness * wave.boost * Mth.lerp(eased, 1f, 0.72f)
        val roll = wave.rollRad + wave.spinRadPerSec * ageSec
        val layers = layerScaleOverride ?: glowLayers

        when (wave.style) {
            Style.CRESCENT -> drawCrescentMesh(vc, matrix, cx, cy, cz, wave, roll, r, thick, wave.arcDeg, fadeAlpha, core, edge, fade, layers)
            Style.CROSS -> {
                drawCrescentMesh(vc, matrix, cx, cy, cz, wave, roll, r, thick, wave.arcDeg, fadeAlpha, core, edge, fade, layers)
                drawCrescentMesh(vc, matrix, cx, cy, cz, wave, roll + (PI * 0.5).toFloat(), r * 0.94f, thick * 0.88f, wave.arcDeg, fadeAlpha * 0.92f, core, edge, fade, layers)
            }
            Style.DOUBLE_ARC -> {
                drawCrescentMesh(vc, matrix, cx, cy, cz, wave, roll, r, thick, wave.arcDeg, fadeAlpha, core, edge, fade, layers)
                val ox = (wave.dirX * (-0.38 * scale)).toFloat()
                val oy = (wave.dirY * (-0.38 * scale)).toFloat()
                val oz = (wave.dirZ * (-0.38 * scale)).toFloat()
                drawCrescentMesh(vc, matrix, cx + ox, cy + oy, cz + oz, wave, roll + 0.14f, r * 0.84f, thick * 0.78f, wave.arcDeg * 0.92f, fadeAlpha * 0.68f, edge, fade, fade, max(1, layers - 1))
            }
            Style.RING -> drawCrescentMesh(vc, matrix, cx, cy, cz, wave, roll, r * 0.82f, thick * 0.72f, 360f, fadeAlpha, core, edge, fade, layers)
        }
    }

    private fun drawCrescentMesh(
        vc: VertexConsumer,
        matrix: Matrix4fc,
        cx: Float,
        cy: Float,
        cz: Float,
        wave: QiWave,
        rollRad: Float,
        radius: Float,
        baseThick: Float,
        arcDeg: Float,
        baseAlpha: Float,
        core: Color4b,
        edge: Color4b,
        fade: Color4b,
        layers: Int,
    ) {
        val cRoll = cos(rollRad)
        val sRoll = sin(rollRad)

        val rx = wave.baseRight.x * cRoll + wave.baseUp.x * sRoll
        val ry = wave.baseRight.y * cRoll + wave.baseUp.y * sRoll
        val rz = wave.baseRight.z * cRoll + wave.baseUp.z * sRoll

        val ux = -wave.baseRight.x * sRoll + wave.baseUp.x * cRoll
        val uy = -wave.baseRight.y * sRoll + wave.baseUp.y * cRoll
        val uz = -wave.baseRight.z * sRoll + wave.baseUp.z * cRoll

        val fx = wave.dirX.toFloat()
        val fy = wave.dirY.toFloat()
        val fz = wave.dirZ.toFloat()

        val segs = segments.coerceIn(12, 72)
        val halfArc = Math.toRadians((arcDeg * 0.5f).toDouble()).toFloat()
        val isFullRing = arcDeg >= 359f
        val depthAmt = if (isFullRing) 0f else curveDepth * radius

        for (layer in 0 until layers) {
            val layerRatio = if (layers <= 1) 0f else layer.toFloat() / (layers - 1).toFloat()
            val thickMul = 1f + layer * 0.55f
            val thick = baseThick * thickMul
            val vOff = verticalVolume * (layerRatio - 0.5f) * 1.4f
            val layerAlpha = baseAlpha * (if (layer == 0) 0.95f else 0.34f / layer)

            val leadR = Mth.lerp(layerRatio, core.r / 255f, edge.r / 255f)
            val leadG = Mth.lerp(layerRatio, core.g / 255f, edge.g / 255f)
            val leadB = Mth.lerp(layerRatio, core.b / 255f, edge.b / 255f)
            val trailR = Mth.lerp(layerRatio, edge.r / 255f, fade.r / 255f)
            val trailG = Mth.lerp(layerRatio, edge.g / 255f, fade.g / 255f)
            val trailB = Mth.lerp(layerRatio, edge.b / 255f, fade.b / 255f)

            var prevLx = 0f; var prevLy = 0f; var prevLz = 0f
            var prevTx = 0f; var prevTy = 0f; var prevTz = 0f
            var prevA = 0f

            for (i in 0..segs) {
                val u = i.toFloat() / segs.toFloat()
                val theta = (u * 2f - 1f) * halfArc
                val st = sin(theta)
                val ct = cos(theta)
                val profile = if (isFullRing) 1f else sin(u * PI).toFloat().coerceAtLeast(0f).pow(0.72f)
                val aLead = layerAlpha * profile
                val aTrail = layerAlpha * profile * 0.04f

                val radialX = rx * st + (if (isFullRing) ux * ct else 0f)
                val radialY = ry * st + (if (isFullRing) uy * ct else 0f)
                val radialZ = rz * st + (if (isFullRing) uz * ct else 0f)

                val px = cx + (if (isFullRing) radialX * radius else rx * (st * radius) + fx * (ct * depthAmt)) + ux * vOff
                val py = cy + (if (isFullRing) radialY * radius else ry * (st * radius) + fy * (ct * depthAmt)) + uy * vOff
                val pz = cz + (if (isFullRing) radialZ * radius else rz * (st * radius) + fz * (ct * depthAmt)) + uz * vOff

                val leadPush = thick * 0.52f * profile
                val trailPull = thick * 0.92f * profile

                val lx = px + (if (isFullRing) radialX * leadPush else fx * leadPush)
                val ly = py + (if (isFullRing) radialY * leadPush else fy * leadPush)
                val lz = pz + (if (isFullRing) radialZ * leadPush else fz * leadPush)

                val tx = px - (if (isFullRing) radialX * trailPull else fx * trailPull)
                val ty = py - (if (isFullRing) radialY * trailPull else fy * trailPull)
                val tz = pz - (if (isFullRing) radialZ * trailPull else fz * trailPull)

                if (i > 0) {
                    vc.addVertex(matrix, prevLx.toDouble(), prevLy.toDouble(), prevLz.toDouble())
                        .setColor(leadR, leadG, leadB, prevA)
                    vc.addVertex(matrix, lx.toDouble(), ly.toDouble(), lz.toDouble())
                        .setColor(leadR, leadG, leadB, aLead)
                    vc.addVertex(matrix, tx.toDouble(), ty.toDouble(), tz.toDouble())
                        .setColor(trailR, trailG, trailB, aTrail)
                    vc.addVertex(matrix, prevTx.toDouble(), prevTy.toDouble(), prevTz.toDouble())
                        .setColor(trailR, trailG, trailB, prevA * 0.04f)
                }

                prevLx = lx; prevLy = ly; prevLz = lz
                prevTx = tx; prevTy = ty; prevTz = tz
                prevA = aLead
            }

            // Add subtle vertical blade-fin thickness on core layer so edge-on views stay luminous
            if (layer == 0 && verticalVolume > 0.01f && !isFullRing) {
                val finH = verticalVolume * 0.95f
                var pTopX = 0f; var pTopY = 0f; var pTopZ = 0f
                var pBotX = 0f; var pBotY = 0f; var pBotZ = 0f
                var pAlpha = 0f
                for (i in 0..segs) {
                    val u = i.toFloat() / segs.toFloat()
                    val theta = (u * 2f - 1f) * halfArc
                    val st = sin(theta)
                    val ct = cos(theta)
                    val profile = sin(u * PI).toFloat().coerceAtLeast(0f).pow(0.8f)
                    val px = cx + rx * (st * radius) + fx * (ct * depthAmt)
                    val py = cy + ry * (st * radius) + fy * (ct * depthAmt)
                    val pz = cz + rz * (st * radius) + fz * (ct * depthAmt)
                    val fh = finH * profile
                    val topX = px + ux * fh; val topY = py + uy * fh; val topZ = pz + uz * fh
                    val botX = px - ux * fh; val botY = py - uy * fh; val botZ = pz - uz * fh
                    val aFin = baseAlpha * 0.55f * profile
                    if (i > 0) {
                        vc.addVertex(matrix, pTopX.toDouble(), pTopY.toDouble(), pTopZ.toDouble())
                            .setColor(core.r / 255f, core.g / 255f, core.b / 255f, pAlpha)
                        vc.addVertex(matrix, topX.toDouble(), topY.toDouble(), topZ.toDouble())
                            .setColor(core.r / 255f, core.g / 255f, core.b / 255f, aFin)
                        vc.addVertex(matrix, botX.toDouble(), botY.toDouble(), botZ.toDouble())
                            .setColor(edge.r / 255f, edge.g / 255f, edge.b / 255f, aFin * 0.45f)
                        vc.addVertex(matrix, pBotX.toDouble(), pBotY.toDouble(), pBotZ.toDouble())
                            .setColor(edge.r / 255f, edge.g / 255f, edge.b / 255f, pAlpha * 0.45f)
                    }
                    pTopX = topX; pTopY = topY; pTopZ = topZ
                    pBotX = botX; pBotY = botY; pBotZ = botZ
                    pAlpha = aFin
                }
            }
        }
    }

    private fun renderLeadingEdge(
        vc: VertexConsumer,
        matrix: Matrix4fc,
        camPos: Vec3,
        wave: QiWave,
        ageSec: Float,
        eased: Float,
        fadeAlpha: Float,
        core: Color4b,
    ) {
        val travel = forwardSpeed * ageSec
        val gravDrop = 0.5f * gravity * ageSec * ageSec
        val cx = (wave.originX + wave.dirX * travel - camPos.x).toFloat()
        val cy = (wave.originY + wave.dirY * travel - gravDrop - camPos.y).toFloat()
        val cz = (wave.originZ + wave.dirZ * travel - camPos.z).toFloat()
        val scale = Mth.lerp(eased, 1f, expandScale)
        val r = wave.baseRadius * scale
        val thick = thickness * wave.boost * Mth.lerp(eased, 1f, 0.72f)
        val roll = wave.rollRad + wave.spinRadPerSec * ageSec

        drawEdgeLine(vc, matrix, cx, cy, cz, wave, roll, r, thick, wave.arcDeg, fadeAlpha, core)
        if (wave.style == Style.CROSS) {
            drawEdgeLine(vc, matrix, cx, cy, cz, wave, roll + (PI * 0.5).toFloat(), r * 0.94f, thick * 0.88f, wave.arcDeg, fadeAlpha * 0.92f, core)
        }
    }

    private fun drawEdgeLine(
        vc: VertexConsumer,
        matrix: Matrix4fc,
        cx: Float,
        cy: Float,
        cz: Float,
        wave: QiWave,
        rollRad: Float,
        radius: Float,
        thick: Float,
        arcDeg: Float,
        baseAlpha: Float,
        core: Color4b,
    ) {
        val cRoll = cos(rollRad)
        val sRoll = sin(rollRad)
        val rx = wave.baseRight.x * cRoll + wave.baseUp.x * sRoll
        val ry = wave.baseRight.y * cRoll + wave.baseUp.y * sRoll
        val rz = wave.baseRight.z * cRoll + wave.baseUp.z * sRoll
        val ux = -wave.baseRight.x * sRoll + wave.baseUp.x * cRoll
        val uy = -wave.baseRight.y * sRoll + wave.baseUp.y * cRoll
        val uz = -wave.baseRight.z * sRoll + wave.baseUp.z * cRoll
        val fx = wave.dirX.toFloat()
        val fy = wave.dirY.toFloat()
        val fz = wave.dirZ.toFloat()

        val segs = segments.coerceIn(12, 72)
        val halfArc = Math.toRadians((arcDeg * 0.5f).toDouble()).toFloat()
        val isFullRing = arcDeg >= 359f
        val depthAmt = if (isFullRing) 0f else curveDepth * radius

        val cr = core.r / 255f
        val cg = core.g / 255f
        val cb = core.b / 255f

        var prevX = 0f; var prevY = 0f; var prevZ = 0f; var prevA = 0f
        for (i in 0..segs) {
            val u = i.toFloat() / segs.toFloat()
            val theta = (u * 2f - 1f) * halfArc
            val st = sin(theta)
            val ct = cos(theta)
            val profile = if (isFullRing) 1f else sin(u * PI).toFloat().coerceAtLeast(0f).pow(0.72f)
            val radialX = rx * st + (if (isFullRing) ux * ct else 0f)
            val radialY = ry * st + (if (isFullRing) uy * ct else 0f)
            val radialZ = rz * st + (if (isFullRing) uz * ct else 0f)
            val push = thick * 0.52f * profile

            val px = cx + (if (isFullRing) radialX * (radius + push) else rx * (st * radius) + fx * (ct * depthAmt + push))
            val py = cy + (if (isFullRing) radialY * (radius + push) else ry * (st * radius) + fy * (ct * depthAmt + push))
            val pz = cz + (if (isFullRing) radialZ * (radius + push) else rz * (st * radius) + fz * (ct * depthAmt + push))
            val a = baseAlpha * profile
            if (i > 0) {
                vc.addVertex(matrix, prevX.toDouble(), prevY.toDouble(), prevZ.toDouble()).setColor(cr, cg, cb, prevA)
                vc.addVertex(matrix, px.toDouble(), py.toDouble(), pz.toDouble()).setColor(cr, cg, cb, a)
            }
            prevX = px; prevY = py; prevZ = pz; prevA = a
        }
    }

    private fun VertexConsumer.addQuad(
        matrix: Matrix4fc,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        x3: Float, y3: Float, z3: Float,
        r: Float, g: Float, b: Float, a: Float,
    ) {
        addVertex(matrix, x0.toDouble(), y0.toDouble(), z0.toDouble()).setColor(r, g, b, a)
        addVertex(matrix, x1.toDouble(), y1.toDouble(), z1.toDouble()).setColor(r, g, b, a)
        addVertex(matrix, x2.toDouble(), y2.toDouble(), z2.toDouble()).setColor(r, g, b, a)
        addVertex(matrix, x3.toDouble(), y3.toDouble(), z3.toDouble()).setColor(r, g, b, a)
    }
}
