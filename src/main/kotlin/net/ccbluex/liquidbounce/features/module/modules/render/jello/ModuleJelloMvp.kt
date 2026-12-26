/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 * Ported from xiaozhuhou233/Jello-Next MvpOutroModule.
 */
package net.ccbluex.liquidbounce.features.module.modules.render.jello

import it.unimi.dsi.fastutil.ints.IntList
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.ui.jello.JelloFont
import net.ccbluex.liquidbounce.ui.jello.JelloRender2D
import net.minecraft.client.CameraType
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Mth
import net.minecraft.world.item.component.FireworkExplosion
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * 1:1 port of Jello-Next MvpOutroModule:
 * - Orbital cinema camera sweep (SWEEP_IN -> SHOWCASE -> SWEEP_OUT) with exact cubic-bezier/quintic/expo easing
 * - Pure client-side celebration fireworks (6 palettes, 4 shapes, launch/blast/twinkle sounds)
 * - Top-center MVP Victory Banner rendered with JelloFont + soft shadows
 * - Automatic victory detection from Title/Subtitle/ActionBar/Chat packets
 *
 * Hooked cleanly into MixinCamera.java via [sampleCamera].
 */
object ModuleJelloMvp : ClientModule("JelloMVP", ModuleCategories.RENDER, state = false) {

    enum class Phase { IDLE, SWEEP_IN, SHOWCASE, SWEEP_OUT }

    enum class OrbitSide(override val tag: String) : Tagged { RIGHT("Right"), LEFT("Left") }
    enum class CurveMode(override val tag: String) : Tagged {
        CINEMA_RAMP("CinemaRamp"),
        QUINTIC("Quintic"),
        EXPO("Expo"),
        QUARTIC("Quartic"),
    }

    data class CameraShot(
        @JvmField val yaw: Float,
        @JvmField val pitch: Float,
        @JvmField val distance: Float,
        @JvmField val pivotY: Float,
        @JvmField val vertical: Float,
        @JvmField val lateral: Float,
        @JvmField val fovOffset: Float,
        @JvmField val cinemaWeight: Float,
    )

    private class ClientFirework(
        var x: Double, var y: Double, var z: Double,
        var vx: Double, var vy: Double, var vz: Double,
        var fuse: Int,
        val paletteIdx: Int,
        val shape: FireworkExplosion.Shape,
        val doubleBurst: Boolean,
    )

    private val FIREWORK_PALETTES = arrayOf(
        intArrayOf(0xFFD95A, 0xFFF3B0),
        intArrayOf(0x63C5FF, 0xB8ECFF),
        intArrayOf(0xFF7CA8, 0xFFD0E2),
        intArrayOf(0x78F5A8, 0xD2FFE1),
        intArrayOf(0xB88CFF, 0xE6D6FF),
        intArrayOf(0xFF9F5A, 0xFFE0B8),
    )
    private val FIREWORK_FADES = arrayOf(
        intArrayOf(0xFFFFFF),
        intArrayOf(0xFFFFFF),
        intArrayOf(0xFFD95A),
        intArrayOf(0xFFFFFF),
        intArrayOf(0x63C5FF),
        intArrayOf(0xFFFFFF),
    )
    private val FIREWORK_SHAPES = arrayOf(
        FireworkExplosion.Shape.LARGE_BALL,
        FireworkExplosion.Shape.STAR,
        FireworkExplosion.Shape.BURST,
        FireworkExplosion.Shape.SMALL_BALL,
    )

    val orbitSide by enumChoice("OrbitSide", OrbitSide.RIGHT)
    val curve by enumChoice("Curve", CurveMode.CINEMA_RAMP)
    val cameraSpeed by float("CameraSpeed", 1.0f, 0.35f..2.5f)
    val sweepSeconds by float("SweepSeconds", 1.65f, 0.6f..4.0f)
    val showcaseSeconds by float("ShowcaseSeconds", 3.6f, 1.0f..8.0f)
    val heroDistance by float("HeroDistance", 3.45f, 2.2f..6.0f)
    val mvpBanner by boolean("MVPBanner", true)
    val victoryFireworks by boolean("Fireworks", true)
    val autoTrigger by boolean("AutoVictory", true)
    val triggerOnEnable by boolean("PlayOnEnable", true)

    @Volatile
    private var phase = Phase.IDLE
    private var phaseStartNs = 0L
    private var anchorYaw = 0f
    private var startPitch = 0f
    private var orbitSign = 1f
    private var savedCameraType: CameraType? = null
    private val fireworks = ArrayList<ClientFirework>()
    private var fireworkSeq = 0
    private var nextFwCooldown = 10
    private var lastAutoTriggerMs = 0L

    override fun onEnabled() {
        if (triggerOnEnable && mc.player != null && mc.level != null) {
            trigger()
        }
    }

    override fun onDisabled() {
        stopCinematic(true)
    }

    fun isCameraActive(): Boolean = phase != Phase.IDLE && mc.player != null

    fun trigger(): Boolean {
        val player = mc.player ?: return false
        if (phase == Phase.IDLE) {
            savedCameraType = mc.options.cameraType
        }
        if (mc.options.cameraType == CameraType.FIRST_PERSON) {
            mc.options.cameraType = CameraType.THIRD_PERSON_BACK
        }
        anchorYaw = player.yRot
        player.yBodyRot = anchorYaw
        player.yBodyRotO = anchorYaw
        player.yHeadRot = anchorYaw
        player.yHeadRotO = anchorYaw
        startPitch = Mth.clamp(player.xRot, -20f, 35f)
        orbitSign = if (orbitSide == OrbitSide.LEFT) -1f else 1f
        phase = Phase.SWEEP_IN
        phaseStartNs = System.nanoTime()
        fireworks.clear()
        fireworkSeq = 0
        nextFwCooldown = 10
        if (victoryFireworks && mc.level != null) {
            launchFirework(-1)
            launchFirework(1)
        }
        return true
    }

    fun stopCinematic(restorePerspective: Boolean) {
        phase = Phase.IDLE
        fireworks.clear()
        if (restorePerspective && savedCameraType != null) {
            mc.options.cameraType = savedCameraType!!
        }
        savedCameraType = null
    }

    private fun effectiveSweepMs(): Long =
        max(300L, Math.round((sweepSeconds * 1000f) / max(0.25f, cameraSpeed)).toLong())

    private fun effectiveShowcaseMs(): Long =
        max(600L, Math.round((showcaseSeconds * 1000f) / max(0.25f, cameraSpeed)).toLong())

    private fun advance(nowNs: Long) {
        if (phase == Phase.IDLE) return
        val elapsedMs = max(0L, (nowNs - phaseStartNs) / 1_000_000L)
        when (phase) {
            Phase.SWEEP_IN -> if (elapsedMs >= effectiveSweepMs()) {
                phase = Phase.SHOWCASE
                phaseStartNs = nowNs
            }
            Phase.SHOWCASE -> if (elapsedMs >= effectiveShowcaseMs()) {
                phase = Phase.SWEEP_OUT
                phaseStartNs = nowNs
            }
            Phase.SWEEP_OUT -> if (elapsedMs >= effectiveSweepMs()) {
                stopCinematic(true)
            }
            Phase.IDLE -> {}
        }
    }

    fun sampleCamera(): CameraShot? {
        if (phase == Phase.IDLE || mc.player == null) return null
        val now = System.nanoTime()
        advance(now)
        if (phase == Phase.IDLE) return null

        val elapsedMs = max(0L, (now - phaseStartNs) / 1_000_000L)
        val frontDist = heroDistance
        val startDist = 4.25f
        val heroPitch = -1.5f
        val heroPivotY = -0.38f
        val showcaseStartDeg = 168f
        val showcaseEndDeg = 196f

        return when (phase) {
            Phase.SWEEP_IN -> {
                val t = Mth.clamp(elapsedMs.toFloat() / effectiveSweepMs().toFloat(), 0f, 1f)
                val ease = evalCurve(t, true)
                val bump = sin(ease * PI).toFloat()
                CameraShot(
                    yaw = anchorYaw + orbitSign * Mth.lerp(ease, 0f, showcaseStartDeg),
                    pitch = Mth.lerp(ease, startPitch, heroPitch) + bump * 4.2f,
                    distance = Mth.lerp(ease, startDist, frontDist) + bump * 0.65f,
                    pivotY = Mth.lerp(ease, 0f, heroPivotY),
                    vertical = bump * 0.15f,
                    lateral = orbitSign * bump * 0.14f,
                    fovOffset = Mth.lerp(ease, 0f, -7.5f),
                    cinemaWeight = easeOutCubic(t),
                )
            }
            Phase.SHOWCASE -> {
                val t = Mth.clamp(elapsedMs.toFloat() / effectiveShowcaseMs().toFloat(), 0f, 1f)
                val drift = cubicBezier(0.18f, 0.82f, 0.26f, 1f, t)
                val breathe = sin(t * PI).toFloat()
                CameraShot(
                    yaw = anchorYaw + orbitSign * Mth.lerp(drift, showcaseStartDeg, showcaseEndDeg),
                    pitch = heroPitch - breathe * 2.6f,
                    distance = Mth.lerp(drift, frontDist, max(2.4f, frontDist - 0.42f)),
                    pivotY = heroPivotY - breathe * 0.05f,
                    vertical = -breathe * 0.04f,
                    lateral = 0f,
                    fovOffset = -7.5f - breathe * 2.4f,
                    cinemaWeight = 1f,
                )
            }
            Phase.SWEEP_OUT -> {
                val t = Mth.clamp(elapsedMs.toFloat() / effectiveSweepMs().toFloat(), 0f, 1f)
                val ease = evalCurve(t, false)
                val bump = sin(ease * PI).toFloat()
                CameraShot(
                    yaw = anchorYaw + orbitSign * Mth.lerp(ease, showcaseEndDeg, 360f),
                    pitch = Mth.lerp(ease, heroPitch, startPitch) + bump * 3.2f,
                    distance = Mth.lerp(ease, max(2.4f, frontDist - 0.42f), startDist) + bump * 0.45f,
                    pivotY = Mth.lerp(ease, heroPivotY, 0f),
                    vertical = bump * 0.10f,
                    lateral = -orbitSign * bump * 0.10f,
                    fovOffset = Mth.lerp(ease, -7.5f, 0f),
                    cinemaWeight = 1f - easeOutCubic(t),
                )
            }
            Phase.IDLE -> null
        }
    }

    fun currentFovOffset(): Float = sampleCamera()?.fovOffset ?: 0f

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (!autoTrigger || phase != Phase.IDLE || mc.player == null) return@handler
        val txt = when (val pkt = event.packet) {
            is ClientboundSetTitleTextPacket -> pkt.text().string
            is ClientboundSetSubtitleTextPacket -> pkt.text().string
            is ClientboundSetActionBarTextPacket -> pkt.text().string
            is ClientboundSystemChatPacket -> if (!pkt.overlay()) pkt.content().string else null
            else -> null
        } ?: return@handler
        if (matchesVictory(txt)) {
            val now = System.currentTimeMillis()
            if (now - lastAutoTriggerMs > 8000L) {
                lastAutoTriggerMs = now
                mc.execute { trigger() }
            }
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (phase == Phase.IDLE) return@handler
        val player = mc.player
        val level = mc.level
        if (player == null || level == null || !player.isAlive) {
            stopCinematic(true)
            return@handler
        }

        // Update pure client-side fireworks
        if (victoryFireworks) {
            nextFwCooldown--
            if (nextFwCooldown <= 0 && phase != Phase.SWEEP_OUT) {
                launchFirework(if (fireworkSeq % 2 == 0) -1 else 1)
                nextFwCooldown = 14 + ThreadLocalRandom.current().nextInt(10)
            }
        }
        val it = fireworks.iterator()
        while (it.hasNext()) {
            val fw = it.next()
            fw.x += fw.vx
            fw.y += fw.vy
            fw.z += fw.vz
            fw.vy += 0.015
            fw.vx *= 0.985
            fw.vz *= 0.985
            fw.fuse--
            if (fw.fuse <= 0) {
                burstFirework(fw)
                it.remove()
            }
        }
    }

    @Suppress("unused")
    private val render2dHandler = handler<OverlayRenderEvent> { event ->
        if (!mvpBanner || !isCameraActive() || mc.gui.hud.isHidden) return@handler
        val player = mc.player ?: return@handler
        val shot = sampleCamera() ?: return@handler
        if (shot.cinemaWeight <= 0.02f) return@handler

        val g = event.context
        val sw = mc.window.guiScaledWidth.toFloat()
        val weight = Mth.clamp(shot.cinemaWeight, 0f, 1f)
        val alpha = when (phase) {
            Phase.SHOWCASE -> Mth.clamp((System.nanoTime() - phaseStartNs) / 380_000_000f, 0f, 1f)
            Phase.SWEEP_OUT -> Mth.clamp(weight * 1.4f - 0.3f, 0f, 1f)
            else -> Mth.clamp((weight - 0.62f) / 0.38f, 0f, 1f)
        }
        if (alpha <= 0.02f) return@handler

        val accent = 0xFFF5C858.toInt()
        val centerX = sw * 0.5f
        val topY = 26f - (1f - easeOutCubic(alpha)) * 14f

        val badge = "MVP"
        val sub = "VICTORY  ·  " + player.name.string.uppercase(Locale.ROOT)
        val badgeW = JelloFont.LIGHT_18.width(badge) + 18f
        val badgeH = 22f
        val gap = 10f
        val subW = JelloFont.LIGHT_20.width(sub)
        val startX = centerX - (badgeW + gap + subW) * 0.5f

        JelloRender2D.drawShadowBlob(g, startX - 24f, topY - 12f, badgeW + gap + subW + 48f, 52f, 0.38f * alpha)
        JelloRender2D.roundedRect(g, startX, topY, badgeW, badgeH, 5f, JelloRender2D.applyAlpha(accent, 0.25f * alpha))
        JelloFont.LIGHT_18.drawCenteredShadow(g, badge, startX + badgeW * 0.5f, topY + badgeH * 0.5f,
                JelloRender2D.applyAlpha(accent, 0.96f * alpha), 0.45f)
        JelloFont.LIGHT_20.drawShadow(g, sub, startX + badgeW + gap, topY + 6f,
                JelloRender2D.applyAlpha(0xFFFFFF, 0.96f * alpha), 0.5f)
    }

    private fun launchFirework(side: Int) {
        val player = mc.player ?: return
        val level = mc.level ?: return
        val rng = ThreadLocalRandom.current()
        val rad = Math.toRadians((anchorYaw + side * (55f + rng.nextFloat() * 35f)).toDouble())
        val dist = 3.2 + rng.nextDouble() * 2.8
        val sx = player.x + -sin(rad) * dist
        val sz = player.z + kotlin.math.cos(rad) * dist
        val sy = player.y + 0.5
        val paletteIdx = fireworkSeq % FIREWORK_PALETTES.size
        val shape = FIREWORK_SHAPES[fireworkSeq % FIREWORK_SHAPES.size]
        fireworkSeq++

        fireworks.add(ClientFirework(
            sx, sy, sz,
            (rng.nextDouble() - 0.5) * 0.06,
            0.34 + rng.nextDouble() * 0.14,
            (rng.nextDouble() - 0.5) * 0.06,
            18 + rng.nextInt(10),
            paletteIdx, shape, fireworkSeq % 2 == 0,
        ))
        runCatching {
            level.playLocalSound(sx, sy, sz, SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.AMBIENT, 0.35f, 1.0f + rng.nextFloat() * 0.2f, false)
        }
    }

    private fun burstFirework(fw: ClientFirework) {
        val level = mc.level ?: return
        val list = ArrayList<FireworkExplosion>(2)
        list.add(FireworkExplosion(
            fw.shape,
            IntList.of(*FIREWORK_PALETTES[fw.paletteIdx]),
            IntList.of(*FIREWORK_FADES[fw.paletteIdx]),
            true, true,
        ))
        if (fw.doubleBurst) {
            val sec = (fw.paletteIdx + 2) % FIREWORK_PALETTES.size
            list.add(FireworkExplosion(
                FireworkExplosion.Shape.SMALL_BALL,
                IntList.of(*FIREWORK_PALETTES[sec]),
                IntList.of(0xFFFFFF),
                true, true,
            ))
        }
        runCatching {
            level.createFireworks(fw.x, fw.y, fw.z, fw.vx * 0.25, fw.vy * 0.15, fw.vz * 0.25, list, false)
            level.playLocalSound(fw.x, fw.y, fw.z, SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.AMBIENT, 0.55f, 1.0f, false)
            level.playLocalSound(fw.x, fw.y, fw.z, SoundEvents.FIREWORK_ROCKET_TWINKLE, SoundSource.AMBIENT, 0.42f, 1.1f, false)
        }
    }

    private fun matchesVictory(raw: String): Boolean {
        val s = raw.lowercase(Locale.ROOT)
        return s.contains("victory!") || s.contains("you won") || s.contains("winner")
                || s.contains("胜利") || s.contains("获胜") || s.contains("吃鸡")
    }

    private fun evalCurve(t: Float, sweepIn: Boolean): Float = when (curve) {
        CurveMode.CINEMA_RAMP -> if (sweepIn) cubicBezier(0.22f, 0.85f, 0.28f, 1f, t) else cubicBezier(0.45f, 0f, 0.2f, 1f, t)
        CurveMode.QUINTIC -> {
            val c = Mth.clamp(t, 0f, 1f)
            if (c < 0.5f) 16f * c * c * c * c * c else 1f - Math.pow((-2f * c + 2f).toDouble(), 5.0).toFloat() * 0.5f
        }
        CurveMode.EXPO -> {
            val c = Mth.clamp(t, 0f, 1f)
            if (c == 0f || c == 1f) c
            else if (c < 0.5f) Math.pow(2.0, (20f * c - 10f).toDouble()).toFloat() * 0.5f
            else (2f - Math.pow(2.0, (-20f * c + 10f).toDouble()).toFloat()) * 0.5f
        }
        CurveMode.QUARTIC -> {
            val c = Mth.clamp(t, 0f, 1f)
            if (c < 0.5f) 8f * c * c * c * c else 1f - Math.pow((-2f * c + 2f).toDouble(), 4.0).toFloat() * 0.5f
        }
    }

    private fun easeOutCubic(t: Float): Float {
        val c = Mth.clamp(t, 0f, 1f)
        val inv = 1f - c
        return 1f - inv * inv * inv
    }

    private fun cubicBezier(x1: Float, y1: Float, x2: Float, y2: Float, x: Float): Float {
        val cx = Mth.clamp(x, 0f, 1f)
        var t = cx
        for (i in 0..5) {
            val inv = 1f - t
            val bx = 3f * inv * inv * t * x1 + 3f * inv * t * t * x2 + t * t * t
            val dx = 3f * inv * inv * x1 + 6f * inv * t * (x2 - x1) + 3f * t * t * (1f - x2)
            if (kotlin.math.abs(dx) < 1e-5f) break
            t = Mth.clamp(t - (bx - cx) / dx, 0f, 1f)
        }
        val inv = 1f - t
        return 3f * inv * inv * t * y1 + 3f * inv * t * t * y2 + t * t * t
    }
}
