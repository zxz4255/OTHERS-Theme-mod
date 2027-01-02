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
package net.ccbluex.liquidbounce.features.module.modules.render.domainexpansion

import com.mojang.blaze3d.pipeline.RenderTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.ByteBufferBuilder
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.features.module.modules.combat.killaura.ModuleKillAura
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.ClientUniformDefine
import net.ccbluex.liquidbounce.render.createRenderPass
import net.ccbluex.liquidbounce.render.engine.LazyRenderTargetHolder
import net.ccbluex.liquidbounce.render.mesh.MeshDraw.DefaultUploader.bindAndDraw
import net.ccbluex.liquidbounce.render.mesh.MeshDraw.DefaultUploader.toMeshDraw
import net.ccbluex.liquidbounce.render.setPipeline
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.render.begin
import net.ccbluex.liquidbounce.utils.render.writeStd140
import net.minecraft.client.renderer.MappableRingBuffer
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.util.Mth
import net.minecraft.util.Util
import net.minecraft.world.entity.Entity
import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Matrix4fc
import java.util.function.Supplier
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Renderer for [ModuleDomainExpansion] (`领域展开`, 1:1 `other client.mp4`):
 * - Uses `cameraState.projectionMatrix` + direct `mainTarget.depthTextureView` (`useDepthAttachment = false`)
 *   so Reversed-Z depth reconstruction is 100% accurate with zero depth-copy overhead.
 * - Supports both continuous active mode and `TriggerOnHit` (`攻击命中自动展开`) lifecycle
 *   (smooth cubic expansion -> combo-refreshable active hold -> smooth cubic collapse).
 */
object DomainExpansionRenderer : MinecraftShortcuts {

    private const val LABEL = "${LiquidBounce.CLIENT_NAME} DomainExpansion"
    private const val MAX_MOTES = 380

    private val sceneCopyTarget = LazyRenderTargetHolder("DomainExpansion Scene Copy", useDepth = false)

    private var domeRing: MappableRingBuffer? = null
    private var moteRing: MappableRingBuffer? = null
    private var moteBuilder: ByteBufferBuilder? = null

    private val invViewRot = Matrix3f()
    private val viewProjMat = Matrix4f()
    private val invViewMat = Matrix4f()

    private var activatedAtMs = 0L
    private var lastHitMs = 0L
    private var lastHitEntityId = -1
    private var hitAnchorX = 0.0
    private var hitAnchorY = 0.0
    private var hitAnchorZ = 0.0
    private var hasTriggeredOnce = false
    private var anchorInitialized = false
    private var centerX = 0.0
    private var centerY = 0.0
    private var centerZ = 0.0

    private val moteSeedAngle = FloatArray(MAX_MOTES) { i -> ((i * 0.6180339887f) % 1f) * (PI.toFloat() * 2f) }
    private val moteSeedRadius01 = FloatArray(MAX_MOTES) { i ->
        val h = ((i * 0.754877666f) % 1f)
        if (i % 10 < 7) (0.80f + 0.18f * h) else (0.18f + 0.60f * h)
    }
    private val moteSeedPhase = FloatArray(MAX_MOTES) { i -> ((i * 0.381966f) % 1f) }

    private val nearestSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST)
    }
    private val linearSampler by lazy(LazyThreadSafetyMode.NONE) {
        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    }

    @JvmStatic
    fun requiresConsistentWorldDepth(): Boolean =
        ModuleDomainExpansion.running && isEffectCurrentlyVisible()

    fun isEffectCurrentlyVisible(nowMs: Long = Util.getMillis()): Boolean {
        if (!ModuleDomainExpansion.running) return false
        if (!ModuleDomainExpansion.triggerOnHit) return true
        if (!hasTriggeredOnce || lastHitMs <= 0L) return false
        val totalWindowMs = ((ModuleDomainExpansion.hitDuration + ModuleDomainExpansion.collapseDuration) * 1000f).toLong() + 120L
        return (nowMs - lastHitMs) <= totalWindowMs
    }

    fun onDormantStandby() {
        hasTriggeredOnce = false
        lastHitMs = 0L
        lastHitEntityId = -1
        anchorInitialized = false
    }

    fun onDomainActivated() {
        val now = Util.getMillis()
        activatedAtMs = now
        lastHitMs = now
        hasTriggeredOnce = true
        anchorInitialized = false
    }

    fun onBodyHitTriggered(target: Entity) {
        val now = Util.getMillis()
        val wasVisible = isEffectCurrentlyVisible(now)
        if (!wasVisible) {
            activatedAtMs = now
            anchorInitialized = false
        } else {
            // If currently collapsing near the end, smoothly re-expand from current progress
            val sinceHitSec = (now - lastHitMs) * 0.001f
            val holdSec = ModuleDomainExpansion.hitDuration
            if (sinceHitSec > holdSec) {
                val collapseT = ((sinceHitSec - holdSec) / max(0.2f, ModuleDomainExpansion.collapseDuration)).coerceIn(0f, 1f)
                val remainingOpenFrac = (1f - collapseT).coerceIn(0.05f, 1f)
                val expDurMs = (ModuleDomainExpansion.expandDuration * 1000f).toLong()
                activatedAtMs = now - (expDurMs * remainingOpenFrac).toLong()
            }
        }
        lastHitMs = now
        hasTriggeredOnce = true
        lastHitEntityId = target.id
        hitAnchorX = target.x
        hitAnchorY = target.y
        hitAnchorZ = target.z
    }

    fun onCastOriginReset() {
        if (ModuleDomainExpansion.triggerOnHit) {
            onDormantStandby()
        } else {
            activatedAtMs = Util.getMillis()
            anchorInitialized = false
        }
    }

    private fun computeDomainProgress(nowMs: Long): Float {
        val elapsedExpandSec = max(0f, (nowMs - activatedAtMs) * 0.001f)
        val rawOpen = (elapsedExpandSec / max(0.2f, ModuleDomainExpansion.expandDuration)).coerceIn(0f, 1f)
        val invOpen = 1f - rawOpen
        val openEase = 1f - invOpen * invOpen * invOpen

        if (!ModuleDomainExpansion.triggerOnHit) {
            return openEase
        }
        if (!hasTriggeredOnce || lastHitMs <= 0L) {
            return 0f
        }
        val sinceHitSec = max(0f, (nowMs - lastHitMs) * 0.001f)
        val holdSec = max(0.5f, ModuleDomainExpansion.hitDuration)
        if (sinceHitSec <= holdSec) {
            return openEase
        }
        val collapseT = ((sinceHitSec - holdSec) / max(0.2f, ModuleDomainExpansion.collapseDuration)).coerceIn(0f, 1f)
        val rem = 1f - collapseT
        val collapseEase = rem * rem * (3f - 2f * rem)
        return openEase * collapseEase
    }

    private fun ensureResources() {
        if (domeRing == null) {
            domeRing = ClientUniformDefine.DOMAIN_EXPANSION.createRingBuffer(Supplier { "$LABEL Dome UBO" })
            moteRing = ClientUniformDefine.DOMAIN_MOTE.createRingBuffer(Supplier { "$LABEL Mote UBO" })
            moteBuilder = ByteBufferBuilder(96 * 1024)
        }
    }

    @JvmStatic
    fun render(
        cameraState: CameraRenderState,
        projectionMatrix: Matrix4fc,
        mainTarget: RenderTarget,
        partialTicks: Float,
    ) {
        if (!ModuleDomainExpansion.running) return
        val nowMs = Util.getMillis()
        val expandEase = computeDomainProgress(nowMs)
        if (expandEase <= 0.002f) return

        val player = mc.player ?: return
        val level = mc.level ?: return

        val width = mainTarget.width
        val height = mainTarget.height
        val depthView = mainTarget.depthTextureView
        if (width < 4 || height < 4 || mainTarget.colorTextureView == null || depthView == null) return

        try {
            ensureResources()

            val px = Mth.lerp(partialTicks.toDouble(), player.xo, player.x)
            val py = Mth.lerp(partialTicks.toDouble(), player.yo, player.y)
            val pz = Mth.lerp(partialTicks.toDouble(), player.zo, player.z)

            val hitEnt = if (lastHitEntityId != -1) level.getEntity(lastHitEntityId) else null
            if (hitEnt != null && hitEnt.isAlive) {
                hitAnchorX = Mth.lerp(partialTicks.toDouble(), hitEnt.xo, hitEnt.x)
                hitAnchorY = Mth.lerp(partialTicks.toDouble(), hitEnt.yo, hitEnt.y)
                hitAnchorZ = Mth.lerp(partialTicks.toDouble(), hitEnt.zo, hitEnt.z)
            }

            val useTargetCenter = ModuleDomainExpansion.triggerOnHit &&
                ModuleDomainExpansion.centerOnTarget &&
                (hitEnt != null || lastHitMs > 0L)
            val desiredX = if (useTargetCenter) hitAnchorX else px
            val desiredY = if (useTargetCenter) hitAnchorY else py
            val desiredZ = if (useTargetCenter) hitAnchorZ else pz

            if (!anchorInitialized) {
                centerX = desiredX
                centerY = desiredY
                centerZ = desiredZ
                anchorInitialized = true
            } else if (ModuleDomainExpansion.followPlayer || useTargetCenter) {
                centerX += (desiredX - centerX) * 0.10
                centerY += (desiredY - centerY) * 0.10
                centerZ += (desiredZ - centerZ) * 0.10
            }

            val elapsedSec = max(0f, (nowMs - activatedAtMs) * 0.001f)
            val curRadius = max(1.0f, ModuleDomainExpansion.domainRadius * expandEase)

            val activeTarget = hitEnt?.takeIf { it.isAlive }
                ?: (if (net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura.ModuleKrsKillAura.running)
                    net.ccbluex.liquidbounce.features.module.modules.combat.krskillaura.ModuleKrsKillAura.closestEntity else null)
                ?: if (ModuleKillAura.running) ModuleKillAura.targetTracker.target else null
            val tx = if (activeTarget != null && activeTarget.isAlive) {
                Mth.lerp(partialTicks.toDouble(), activeTarget.xo, activeTarget.x)
            } else px
            val ty = if (activeTarget != null && activeTarget.isAlive) {
                Mth.lerp(partialTicks.toDouble(), activeTarget.yo, activeTarget.y)
            } else py
            val tz = if (activeTarget != null && activeTarget.isAlive) {
                Mth.lerp(partialTicks.toDouble(), activeTarget.zo, activeTarget.z)
            } else pz

            val hitPulse = if (lastHitMs > 0L) {
                val dtHit = max(0f, (nowMs - lastHitMs) * 0.001f)
                exp(-dtHit * 4.5f).coerceIn(0f, 1f)
            } else 0f

            val sceneCopy = sceneCopyTarget.initAndGetNoClear(width, height)
            sceneCopy.copyColorFrom(mainTarget)
            val sceneView = sceneCopy.colorTextureView ?: return

            val proj = cameraState.projectionMatrix
            val proj00 = proj.m00()
            val proj11 = proj.m11()
            val proj22 = proj.m22()
            val proj32 = proj.m32()
            val zeroToOne = abs(proj22) < 0.25f
            val clipZScale = if (zeroToOne) 1f else 2f
            val clipZBias = if (zeroToOne) 0f else -1f
            val reversedZ = if (proj32 > 0f) 1f else 0f

            invViewRot.set(cameraState.viewRotationMatrix).transpose()
            viewProjMat.set(proj).mul(cameraState.viewRotationMatrix)
            invViewMat.set(cameraState.viewRotationMatrix).invert()

            val camPos = cameraState.pos
            val ac = ModuleDomainExpansion.accentColor
            val ar = (ac.r and 0xFF) / 255f
            val ag = (ac.g and 0xFF) / 255f
            val ab = (ac.b and 0xFF) / 255f

            val dRing = domeRing!!
            dRing.rotate()
            val dSlice = dRing.currentBuffer().slice()
            dSlice.writeStd140 {
                putVec4(invViewRot.m00, invViewRot.m01, invViewRot.m02, proj00)
                putVec4(invViewRot.m10, invViewRot.m11, invViewRot.m12, proj11)
                putVec4(invViewRot.m20, invViewRot.m21, invViewRot.m22, proj22)
                putVec4(proj32, hitPulse, 0f, 0f)
                putVec4(camPos.x.toFloat(), camPos.y.toFloat(), camPos.z.toFloat(), elapsedSec)
                putVec4(centerX.toFloat(), centerY.toFloat(), centerZ.toFloat(), curRadius)
                putVec4(px.toFloat(), py.toFloat(), pz.toFloat(), ModuleDomainExpansion.gridIntensity)
                putVec4(tx.toFloat(), ty.toFloat(), tz.toFloat(), ModuleDomainExpansion.rippleIntensity)
                putVec4(clipZScale, clipZBias, reversedZ, expandEase)
                putVec4(ar, ag, ab, ModuleDomainExpansion.domeDarkness)
            }

            mainTarget.createRenderPass({ "$LABEL Dome" }, useDepthAttachment = false).use { pass ->
                pass.setPipeline(ClientRenderPipelines.DomainExpansion.Dome)
                pass.setUniform("SceneSampler", sceneView, linearSampler)
                pass.setUniform("DepthSampler", depthView, nearestSampler)
                pass.setUniform(ClientUniformDefine.DOMAIN_EXPANSION.uboName, dSlice)
                pass.draw(3, 1, 0, 0)
            }

            val count = min(MAX_MOTES, ModuleDomainExpansion.moteCount)
            if (count > 0 && expandEase > 0.04f) {
                renderOrbitingMotes(
                    mainTarget, count, elapsedSec, expandEase, curRadius,
                    camPos.x, camPos.y, camPos.z,
                    ar, ag, ab,
                )
            }
        } catch (t: Throwable) {
            logger.warn("[DomainExpansion] Render error", t)
        }
    }

    private fun renderOrbitingMotes(
        mainTarget: RenderTarget,
        count: Int,
        timeSec: Float,
        expandEase: Float,
        curRadius: Float,
        camX: Double,
        camY: Double,
        camZ: Double,
        ar: Float,
        ag: Float,
        ab: Float,
    ) {
        val builder = moteBuilder ?: return
        val vc = builder.begin(ClientRenderPipelines.DomainExpansion.Mote)

        val rxCam = invViewMat.m00(); val ryCam = invViewMat.m01(); val rzCam = invViewMat.m02()
        val uxCam = invViewMat.m10(); val uyCam = invViewMat.m11(); val uzCam = invViewMat.m12()
        val baseSize = 0.095f * ModuleDomainExpansion.moteSize

        for (i in 0 until count) {
            val ph = moteSeedPhase[i]
            val orbitSpeed = 0.08f + (i % 7) * 0.022f
            val angle = moteSeedAngle[i] + timeSec * orbitSpeed * (if ((i and 1) == 0) 1f else -1f)
            val rad = curRadius * moteSeedRadius01[i]

            val riseCycle = (ph + timeSec * (0.055f + (i % 5) * 0.014f)) % 1f
            val localY = -1.2f + riseCycle * min(curRadius * 0.68f, 11.5f)
            val fadeVertical = sin(riseCycle * PI.toFloat()).coerceIn(0f, 1f)
            val twinkle = 0.65f + 0.35f * sin(timeSec * 3.4f + i * 1.7f)
            val alpha = fadeVertical * twinkle * expandEase
            if (alpha <= 0.02f) continue

            val wxPos = (centerX + cos(angle) * rad - camX).toFloat()
            val wyPos = (centerY + localY - camY).toFloat()
            val wzPos = (centerZ + sin(angle) * rad - camZ).toFloat()

            val sz = baseSize * (0.72f + 0.56f * ((i * 17) % 10) / 10f)
            val sx = rxCam * sz; val sy = ryCam * sz; val szz = rzCam * sz
            val ux = uxCam * sz; val uy = uyCam * sz; val uzz = rzCam * 0f + uzCam * sz

            vc.addVertex(wxPos - sx - ux, wyPos - sy - uy, wzPos - szz - uzz).setUv(-1f, -1f).setColor(ar, ag, ab, alpha)
            vc.addVertex(wxPos + sx - ux, wyPos + sy - uy, wzPos + szz - uzz).setUv( 1f, -1f).setColor(ar, ag, ab, alpha)
            vc.addVertex(wxPos + sx + ux, wyPos + sy + uy, wzPos + szz + uzz).setUv( 1f,  1f).setColor(ar, ag, ab, alpha)
            vc.addVertex(wxPos - sx + ux, wyPos - sy + uy, wzPos - szz + uzz).setUv(-1f,  1f).setColor(ar, ag, ab, alpha)
        }

        vc.build()?.use { meshData ->
            val ring = moteRing!!
            ring.rotate()
            val slice = ring.currentBuffer().slice()
            slice.writeStd140 {
                putVec4(viewProjMat.m00(), viewProjMat.m01(), viewProjMat.m02(), viewProjMat.m03())
                putVec4(viewProjMat.m10(), viewProjMat.m11(), viewProjMat.m12(), viewProjMat.m13())
                putVec4(viewProjMat.m20(), viewProjMat.m21(), viewProjMat.m22(), viewProjMat.m23())
                putVec4(viewProjMat.m30(), viewProjMat.m31(), viewProjMat.m32(), viewProjMat.m33())
            }
            val draw = meshData.toMeshDraw(ClientRenderPipelines.DomainExpansion.Mote)
            mainTarget.createRenderPass({ "$LABEL Motes" }, useDepthAttachment = true).use { pass ->
                pass.setPipeline(ClientRenderPipelines.DomainExpansion.Mote)
                pass.setUniform(ClientUniformDefine.DOMAIN_MOTE.uboName, slice)
                pass.bindAndDraw(draw)
            }
        }
    }

    @JvmStatic
    fun closeResources() {
        anchorInitialized = false
        hasTriggeredOnce = false
        lastHitMs = 0L
        lastHitEntityId = -1
        sceneCopyTarget.close()
        domeRing?.close(); domeRing = null
        moteRing?.close(); moteRing = null
        moteBuilder?.close(); moteBuilder = null
    }
}
