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
package net.ccbluex.liquidbounce.features.module.modules.render.debirun

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.renderpearl.api.textures.FilterMode
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.features.module.MinecraftShortcuts
import net.ccbluex.liquidbounce.features.module.modules.render.debirun.ModuleDebirun.DebirunForm
import net.ccbluex.liquidbounce.features.module.modules.render.debirun.ModuleDebirun.ShoulderSide
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.drawCustomMeshTextured
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.renderEnvironment
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.utils.render.readNativeImage
import net.ccbluex.liquidbounce.utils.render.textureSetup
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.util.Mth
import org.joml.Matrix4f
import java.util.function.Supplier
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Spring-damper shoulder companion simulation & 3D/HUD renderer for [ModuleDebirun].
 */
object DebirunRenderer : MinecraftShortcuts {

    private const val ATLAS_COLS = 4
    private const val ATLAS_ROWS = 4
    private const val ATLAS_FRAMES = ATLAS_COLS * ATLAS_ROWS
    private const val BASE_FPS = 14.3f

    private var normalAtlas: DynamicTexture? = null
    private var magicalAtlas: DynamicTexture? = null
    private var neoAtlas: DynamicTexture? = null
    private var hdSprite: DynamicTexture? = null
    private var starSparkleTex: DynamicTexture? = null

    private var initializedPos = false
    private var curX = 0.0
    private var curY = 0.0
    private var curZ = 0.0
    private var velX = 0.0
    private var velY = 0.0
    private var velZ = 0.0

    private var lastFrameNs = 0L
    private var animTimeSec = 0.0
    private var attackHopVel = 0.0f
    private var attackHopPos = 0.0f
    private var smoothYawDelta = 0.0f
    private var prevPlayerYaw = 0.0f
    private var hasPrevYaw = false

    private val invViewRot = Matrix4f()

    fun reset() {
        initializedPos = false
        velX = 0.0; velY = 0.0; velZ = 0.0
        lastFrameNs = 0L
        attackHopVel = 0.0f
        attackHopPos = 0.0f
        smoothYawDelta = 0.0f
        hasPrevYaw = false
    }

    fun onPlayerAttack() {
        attackHopVel = 1.65f
    }

    private fun loadLinearTexture(path: String, label: String): DynamicTexture {
        val img = LiquidBounce.resource(path).readNativeImage()
        return object : DynamicTexture(Supplier { "${LiquidBounce.CLIENT_NAME} $label" }, img) {
            init {
                this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            }
        }
    }

    private fun textureForForm(form: DebirunForm): DynamicTexture = when (form) {
        DebirunForm.NORMAL -> normalAtlas ?: loadLinearTexture("textures/debirun/debirun_normal_atlas.png", "Debirun Normal").also { normalAtlas = it }
        DebirunForm.MAGICAL -> magicalAtlas ?: loadLinearTexture("textures/debirun/debirun_magical_atlas.png", "Debirun Magical").also { magicalAtlas = it }
        DebirunForm.NEO_MANA -> neoAtlas ?: loadLinearTexture("textures/debirun/debirun_neo_atlas.png", "Debirun Neo").also { neoAtlas = it }
        DebirunForm.OFFICIAL_HD -> hdSprite ?: loadLinearTexture("textures/debirun/debirun_hd.png", "Debirun HD").also { hdSprite = it }
    }

    private fun ensureStarTexture(): DynamicTexture {
        starSparkleTex?.let { return it }
        val size = 64
        val half = size * 0.5f
        val img = com.mojang.blaze3d.platform.NativeImage(size, size, false)
        for (y in 0 until size) {
            val dy = (y + 0.5f - half) / half
            for (x in 0 until size) {
                val dx = (x + 0.5f - half) / half
                val r = sqrt(dx * dx + dy * dy)
                // Crisp 4-point Devil Connection emotional-mana star + soft circular halo
                val star = max(0f, 1f - (kotlin.math.abs(dx) * 3.1f + kotlin.math.abs(dy) * 0.85f)) +
                    max(0f, 1f - (kotlin.math.abs(dy) * 3.1f + kotlin.math.abs(dx) * 0.85f))
                val halo = (1f - r.coerceIn(0f, 1f)).let { it * it * 0.55f }
                val a = (max(star.coerceIn(0f, 1f), halo) * (1f - Mth.clamp((r - 0.88f) / 0.12f, 0f, 1f))).coerceIn(0f, 1f)
                val alpha = (a * 255f).roundToInt().coerceIn(0, 255)
                val abgr = (alpha shl 24) or 0xFFFFFF
                img.setPixelABGR(x, y, abgr)
            }
        }
        val tex = object : DynamicTexture(Supplier { "${LiquidBounce.CLIENT_NAME} Debirun Star" }, img) {
            init {
                this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            }
        }
        starSparkleTex = tex
        return tex
    }

    private fun advanceTimeAndPhysics(partialTicks: Float) {
        val player = mc.player ?: return
        val nowNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) {
            1.0f / 60.0f
        } else if (mc.isPaused) {
            0.0f
        } else {
            ((nowNs - lastFrameNs) * 1.0e-9f).coerceIn(0.0f, 0.08f)
        }
        lastFrameNs = nowNs
        animTimeSec += dt.toDouble() * ModuleDebirun.animSpeed

        // Attack excited hop spring
        attackHopVel += (-26.0f * attackHopPos - 7.5f * attackHopVel) * dt
        attackHopPos = (attackHopPos + attackHopVel * dt).coerceIn(-0.08f, 0.25f)

        val viewYaw = player.getViewYRot(partialTicks)
        if (!hasPrevYaw) {
            prevPlayerYaw = viewYaw
            hasPrevYaw = true
        }
        val dYaw = Mth.wrapDegrees(viewYaw - prevPlayerYaw)
        prevPlayerYaw = viewYaw
        smoothYawDelta += (dYaw.coerceIn(-25f, 25f) - smoothYawDelta) * (1.0f - exp(-10.0f * dt))

        // Target world-space shoulder anchor on local player
        val px = Mth.lerp(partialTicks.toDouble(), player.xo, player.x)
        val py = Mth.lerp(partialTicks.toDouble(), player.yo, player.y)
        val pz = Mth.lerp(partialTicks.toDouble(), player.zo, player.z)

        val bodyYaw = Mth.rotLerp(partialTicks, player.yBodyRotO, player.yBodyRot)
        val rad = Math.toRadians(bodyYaw.toDouble())
        // Minecraft body right-hand vector for yBodyRot: (-cos(rad), 0, -sin(rad)), forward: (-sin(rad), 0, cos(rad))
        val rightX = -cos(rad)
        val rightZ = -sin(rad)
        val fwdX = -sin(rad)
        val fwdZ = cos(rad)

        val sideSign = ModuleDebirun.shoulder.sign.toDouble()
        val sideDist = ModuleDebirun.offsetSide.toDouble() * sideSign
        val backDist = ModuleDebirun.offsetBack.toDouble()
        val crouchDrop = if (player.isCrouching) -0.32 else 0.0
        val bobAmp = (ModuleDebirun.hoverBob / 100.0) * 0.065
        val hoverY = sin(animTimeSec * 2.85) * bobAmp + attackHopPos

        val targetX = px + rightX * sideDist + fwdX * backDist
        val targetY = py + ModuleDebirun.offsetHeight + crouchDrop + hoverY
        val targetZ = pz + rightZ * sideDist + fwdZ * backDist

        if (!initializedPos || hypot(targetX - curX, targetZ - curZ) > 6.0 || kotlin.math.abs(targetY - curY) > 6.0) {
            curX = targetX
            curY = targetY
            curZ = targetZ
            velX = 0.0; velY = 0.0; velZ = 0.0
            initializedPos = true
        } else if (dt > 0f) {
            // Critically damped spring follow so Debirun trails smoothly onto the shoulder
            val k = ModuleDebirun.followSmoothness.toDouble()
            val blend = 1.0 - exp(-k * dt.toDouble())
            val prevX = curX
            val prevZ = curZ
            curX += (targetX - curX) * blend
            curY += (targetY - curY) * blend
            curZ += (targetZ - curZ) * blend
            velX = (curX - prevX) / max(dt.toDouble(), 0.001)
            velZ = (curZ - prevZ) / max(dt.toDouble(), 0.001)
        }
    }

    private fun currentFrameUv(form: DebirunForm): FloatArray {
        if (form == DebirunForm.OFFICIAL_HD) {
            val flip = ModuleDebirun.mirrorFacing && ModuleDebirun.shoulder == ShoulderSide.LEFT
            return if (flip) floatArrayOf(1f, 0f, 0f, 1f) else floatArrayOf(0f, 0f, 1f, 1f)
        }
        val frameIdx = ((animTimeSec * BASE_FPS).toInt() % ATLAS_FRAMES + ATLAS_FRAMES) % ATLAS_FRAMES
        val col = frameIdx % ATLAS_COLS
        val row = frameIdx / ATLAS_COLS
        val uStep = 1.0f / ATLAS_COLS
        val vStep = 1.0f / ATLAS_ROWS
        // Tiny 0.5-texel inset prevents neighboring cell bleed under linear filtering
        val pad = 0.5f / 1280.0f
        val u0 = col * uStep + pad
        val u1 = (col + 1) * uStep - pad
        val v0 = row * vStep + pad
        val v1 = (row + 1) * vStep - pad
        val flip = ModuleDebirun.mirrorFacing && ModuleDebirun.shoulder == ShoulderSide.LEFT
        return if (flip) floatArrayOf(u1, v0, u0, v1) else floatArrayOf(u0, v0, u1, v1)
    }

    fun renderWorld(event: WorldRenderEvent) {
        if (!ModuleDebirun.running) return
        if (mc.player == null || mc.level == null) return

        advanceTimeAndPhysics(event.partialTicks)

        // In 1st person, avoid blocking the center view; First-Person shoulder companion is drawn cleanly on HUD
        if (mc.options.cameraType.isFirstPerson) return

        val camPos = event.camera.position()
        val dx = (curX - camPos.x).toFloat()
        val dy = (curY - camPos.y).toFloat()
        val dz = (curZ - camPos.z).toFloat()

        invViewRot.set(event.matrixStack.last().pose()).invert()
        val camRightX = invViewRot.m00(); val camRightY = invViewRot.m01(); val camRightZ = invViewRot.m02()
        val camUpX = invViewRot.m10(); val camUpY = invViewRot.m11(); val camUpZ = invViewRot.m12()

        val activeForm = ModuleDebirun.form
        val tex = textureForForm(activeForm)
        val uv = currentFrameUv(activeForm)
        val formScaleMul = if (activeForm == DebirunForm.MAGICAL) 1.18f else 1.0f
        val halfSize = ModuleDebirun.scale * 0.5f * formScaleMul

        // Gentle aerodynamic bank angle from lateral follow speed
        val sideVel = (velX * camRightX + velZ * camRightZ).toFloat().coerceIn(-4.0f, 4.0f)
        val tiltRad = (-sideVel * 0.045f + sin(animTimeSec * 1.9).toFloat() * 0.035f).coerceIn(-0.28f, 0.28f)
        val ct = cos(tiltRad)
        val st = sin(tiltRad)

        val rx = (camRightX * ct + camUpX * st) * halfSize
        val ry = (camRightY * ct + camUpY * st) * halfSize
        val rz = (camRightZ * ct + camUpZ * st) * halfSize
        val ux = (camUpX * ct - camRightX * st) * halfSize
        val uy = (camUpY * ct - camRightY * st) * halfSize
        val uz = (camUpZ * ct - camRightZ * st) * halfSize

        val drawAura = ModuleDebirun.magicalAura && activeForm.hasMagicalAura && ModuleDebirun.auraIntensity > 0.5f
        val auraGain = (ModuleDebirun.auraIntensity / 100.0f).coerceIn(0f, 2.0f)

        event.renderEnvironment {
            // 1) Post-clear Magical Debirun Emotional-Mana Backlight & Orbiting 4-Point Stars
            if (drawAura) {
                val starTex = ensureStarTexture()
                drawCustomMeshTextured(
                    sampler0 = starTex,
                    pipeline = ClientRenderPipelines.WorldSprites.AdditiveDepthRead,
                ) { pose ->
                    // Soft pulsing pink-mint emotional mana halo behind Debirun
                    val pulse = 0.88f + 0.12f * sin(animTimeSec * 3.6).toFloat()
                    val haloR = halfSize * 1.45f * pulse
                    val hrx = camRightX * haloR; val hry = camRightY * haloR; val hrz = camRightZ * haloR
                    val hux = camUpX * haloR; val huy = camUpY * haloR; val huz = camUpZ * haloR
                    val ha = (0.34f * auraGain).coerceIn(0f, 0.85f)
                    // Signature heterochromic pink (#FF6EB8) + mint (#64F5C8) mana blend
                    val mixT = (sin(animTimeSec * 2.2) * 0.5 + 0.5).toFloat()
                    val mr = Mth.lerp(mixT, 1.0f, 0.39f)
                    val mg = Mth.lerp(mixT, 0.43f, 0.96f)
                    val mb = Mth.lerp(mixT, 0.72f, 0.78f)

                    addVertex(pose, dx - hrx - hux, dy - hry - huy, dz - hrz - huz).setUv(0f, 1f).setColor(mr, mg, mb, ha)
                    addVertex(pose, dx + hrx - hux, dy + hry - huy, dz + hrz - huz).setUv(1f, 1f).setColor(mr, mg, mb, ha)
                    addVertex(pose, dx + hrx + hux, dy + hry + huy, dz + hrz + huz).setUv(1f, 0f).setColor(mr, mg, mb, ha)
                    addVertex(pose, dx - hrx + hux, dy - hry + huy, dz - hrz + huz).setUv(0f, 0f).setColor(mr, mg, mb, ha)

                    // 6 orbiting 4-point magical star sparkles around Debirun's wings & horns
                    for (s in 0 until 6) {
                        val phase = animTimeSec * 2.1 + s * (Math.PI * 2.0 / 6.0)
                        val orbitR = halfSize * (0.92f + 0.22f * sin(animTimeSec * 1.7 + s).toFloat())
                        val oy = sin(phase * 1.5 + s * 0.9).toFloat() * halfSize * 0.58f
                        val ox = cos(phase).toFloat() * orbitR
                        val oz = sin(phase).toFloat() * orbitR * 0.45f

                        val sx = dx + camRightX * ox + camUpX * oy
                        val sy = dy + camRightY * ox + camUpY * oy
                        val sz = dz + camRightZ * ox + camUpZ * oy + oz * 0.25f

                        val twinkle = (0.55f + 0.45f * sin(animTimeSec * 5.2 + s * 2.1).toFloat()) * auraGain
                        val sr = halfSize * (0.16f + 0.06f * (s % 2))
                        val srx = camRightX * sr; val sry = camRightY * sr; val srz = camRightZ * sr
                        val sux = camUpX * sr; val suy = camUpY * sr; val suz = camUpZ * sr

                        val isPink = (s % 2 == 0)
                        val cr = if (isPink) 1.0f else 0.48f
                        val cg = if (isPink) 0.52f else 0.98f
                        val cb = if (isPink) 0.82f else 0.84f
                        val sa = twinkle.coerceIn(0.05f, 0.95f)

                        addVertex(pose, sx - srx - sux, sy - sry - suy, sz - srz - suz).setUv(0f, 1f).setColor(cr, cg, cb, sa)
                        addVertex(pose, sx + srx - sux, sy + sry - suy, sz + srz - suz).setUv(1f, 1f).setColor(cr, cg, cb, sa)
                        addVertex(pose, sx + srx + sux, sy + sry + suy, sz + srz + suz).setUv(1f, 0f).setColor(cr, cg, cb, sa)
                        addVertex(pose, sx - srx + sux, sy - sry + suy, sz - srz + suz).setUv(0f, 0f).setColor(cr, cg, cb, sa)
                    }
                }
            }

            // 2) Crisp animated official Debirun sprite quad on shoulder
            drawCustomMeshTextured(
                sampler0 = tex,
                pipeline = ClientRenderPipelines.WorldSprites.TranslucentDepthRead,
            ) { pose ->
                addVertex(pose, dx - rx - ux, dy - ry - uy, dz - rz - uz).setUv(uv[0], uv[3]).setColor(1f, 1f, 1f, 1f)
                addVertex(pose, dx + rx - ux, dy + ry - uy, dz + rz - uz).setUv(uv[2], uv[3]).setColor(1f, 1f, 1f, 1f)
                addVertex(pose, dx + rx + ux, dy + ry + uy, dz + rz + uz).setUv(uv[2], uv[1]).setColor(1f, 1f, 1f, 1f)
                addVertex(pose, dx - rx + ux, dy - ry + uy, dz - rz + uz).setUv(uv[0], uv[1]).setColor(1f, 1f, 1f, 1f)
            }
        }
    }

    fun renderFirstPersonOverlay(ctx: GuiGraphicsExtractor) {
        if (!ModuleDebirun.running || !ModuleDebirun.showInFirstPerson) return
        val player = mc.player ?: return
        if (!mc.options.cameraType.isFirstPerson || mc.gui.hud.isHidden) return

        val sw = ctx.guiWidth().toFloat()
        val sh = ctx.guiHeight().toFloat()
        if (sw <= 0f || sh <= 0f) return

        val activeForm = ModuleDebirun.form
        val tex = textureForForm(activeForm)
        val uv = currentFrameUv(activeForm)

        val baseSize = ModuleDebirun.firstPersonScale * (if (activeForm == DebirunForm.MAGICAL) 1.12f else 1.0f)
        val bobScale = ModuleDebirun.hoverBob / 100.0f
        val walkSpeed = hypot(player.deltaMovement.x, player.deltaMovement.z).toFloat().coerceIn(0f, 0.45f)
        val hoverDy = (sin(animTimeSec * 2.85) * 4.5 * bobScale + sin(animTimeSec * 7.2) * walkSpeed * 12.0 - attackHopPos * 36.0f).toFloat()
        val swayDx = (-smoothYawDelta * 0.55f).coerceIn(-12f, 12f)
        val crouchDy = if (player.isCrouching) 8.0f else 0.0f

        val cx = if (ModuleDebirun.shoulder == ShoulderSide.RIGHT) {
            sw - ModuleDebirun.firstPersonMarginX - baseSize * 0.5f + swayDx
        } else {
            ModuleDebirun.firstPersonMarginX + baseSize * 0.5f + swayDx
        }
        val cy = sh - ModuleDebirun.firstPersonMarginY - baseSize * 0.5f + hoverDy + crouchDy

        val tiltRad = (smoothYawDelta * 0.006f + sin(animTimeSec * 1.9).toFloat() * 0.03f).coerceIn(-0.22f, 0.22f)
        val drawAura = ModuleDebirun.magicalAura && activeForm.hasMagicalAura && ModuleDebirun.auraIntensity > 0.5f
        val auraGain = (ModuleDebirun.auraIntensity / 100.0f).coerceIn(0f, 2.0f)

        // 1) Magical Emotional-Mana glow & twinkling 4-point stars in First-Person
        if (drawAura) {
            val starTex = ensureStarTexture()
            val haloHalf = baseSize * 0.68f
            val mixT = (sin(animTimeSec * 2.2) * 0.5 + 0.5).toFloat()
            val hr = (Mth.lerp(mixT, 255f, 100f)).roundToInt().coerceIn(0, 255)
            val hg = (Mth.lerp(mixT, 110f, 245f)).roundToInt().coerceIn(0, 255)
            val hb = (Mth.lerp(mixT, 184f, 200f)).roundToInt().coerceIn(0, 255)
            val ha = ((92f * auraGain).roundToInt()).coerceIn(0, 210)
            val haloArgb = (ha shl 24) or (hr shl 16) or (hg shl 8) or hb

            ctx.drawCustomElement(
                pipeline = RenderPipelines.GUI_TEXTURED,
                textureSetup = starTex.textureSetup,
                bounds = ctx.getBounds(cx - haloHalf * 1.3f, cy - haloHalf * 1.3f, cx + haloHalf * 1.3f, cy + haloHalf * 1.3f),
            ) { pose ->
                addVertexWith2DPose(pose, cx - haloHalf, cy - haloHalf).setUv(0f, 0f).setColor(haloArgb)
                addVertexWith2DPose(pose, cx - haloHalf, cy + haloHalf).setUv(0f, 1f).setColor(haloArgb)
                addVertexWith2DPose(pose, cx + haloHalf, cy + haloHalf).setUv(1f, 1f).setColor(haloArgb)
                addVertexWith2DPose(pose, cx + haloHalf, cy - haloHalf).setUv(1f, 0f).setColor(haloArgb)

                for (s in 0 until 5) {
                    val ang = animTimeSec * 2.0 + s * (Math.PI * 2.0 / 5.0)
                    val sx = cx + cos(ang).toFloat() * baseSize * 0.46f
                    val sy = cy + sin(ang * 1.3 + s).toFloat() * baseSize * 0.38f
                    val sr = baseSize * (0.09f + 0.03f * (s % 2))
                    val tw = ((0.55f + 0.45f * sin(animTimeSec * 5.0 + s * 1.9).toFloat()) * 225f * min(auraGain, 1.3f))
                        .roundToInt().coerceIn(15, 255)
                    val sArgb = if (s % 2 == 0) {
                        (tw shl 24) or (255 shl 16) or (132 shl 8) or 210
                    } else {
                        (tw shl 24) or (120 shl 16) or (250 shl 8) or 214
                    }
                    addVertexWith2DPose(pose, sx - sr, sy - sr).setUv(0f, 0f).setColor(sArgb)
                    addVertexWith2DPose(pose, sx - sr, sy + sr).setUv(0f, 1f).setColor(sArgb)
                    addVertexWith2DPose(pose, sx + sr, sy + sr).setUv(1f, 1f).setColor(sArgb)
                    addVertexWith2DPose(pose, sx + sr, sy - sr).setUv(1f, 0f).setColor(sArgb)
                }
            }
        }

        // 2) Animated official Debirun shoulder sprite
        val half = baseSize * 0.5f
        ctx.pose().withPush {
            translate(cx, cy)
            rotate(tiltRad)
            ctx.drawCustomElement(
                pipeline = RenderPipelines.GUI_TEXTURED,
                textureSetup = tex.textureSetup,
                bounds = ctx.getBounds(-half - 4f, -half - 4f, half + 4f, half + 4f),
            ) { pose ->
                addVertexWith2DPose(pose, -half, -half).setUv(uv[0], uv[1]).setColor(-1)
                addVertexWith2DPose(pose, -half, half).setUv(uv[0], uv[3]).setColor(-1)
                addVertexWith2DPose(pose, half, half).setUv(uv[2], uv[3]).setColor(-1)
                addVertexWith2DPose(pose, half, -half).setUv(uv[2], uv[1]).setColor(-1)
            }
        }
    }

}
