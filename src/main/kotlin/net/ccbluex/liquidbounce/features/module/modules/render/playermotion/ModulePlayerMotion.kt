package net.ccbluex.liquidbounce.features.module.modules.render.playermotion

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.KeyboardKeyEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.PerspectiveEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiFontWeight
import net.minecraft.client.CameraType
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.util.ARGB
import net.minecraft.util.Mth
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Lunar Client `.bobj` player animation / emote system ported 1:1 from Jello-Next:
 * - 169 bundled Lunar emotes + props (`assets/sigma/playermotion_bundle.zip` & `textures/playermotion`)
 * - Hold-key radial direction wheel (`WheelKey`, default `B`) driven by camera look delta
 * - Full emote selector & wheel editor GUI (`EditorKey` or `OpenEditor` toggle)
 * - Auto third-person camera during playback and optional random wheel playback
 */
object ModulePlayerMotion : ClientModule(
    "PlayerMotion",
    ModuleCategories.RENDER,
    aliases = listOf("LunarAnimation", "LunarEmotes", "Emotes"),
) {

    private const val DEAD_ZONE_DEGREES = 14.0f
    private const val WHEEL_FADE_MS = 90.0f

    val wheelKey by bind("WheelKey", InputConstants.KEY_B)
    private val editorKey by bind("EditorKey", InputConstants.KEY_U)
    val slots by int("Slots", 8, 4..8)
    private val autoThirdPerson by boolean("AutoThirdPerson", true)
    private val random by boolean("Random", false)
    private val randomDelay by int("RandomDelay", 10, 3..120, "s")
    private val openEditorSetting = boolean("OpenEditor", false).also { setting ->
        setting.onChanged { value ->
            if (value) {
                mc.execute {
                    setting.set(false)
                    openEditor()
                }
            }
        }
    }
    private val stopEmoteSetting = boolean("StopEmote", false).also { setting ->
        setting.onChanged { value ->
            if (value) {
                mc.execute {
                    setting.set(false)
                    stopEmote()
                }
            }
        }
    }

    private var wheelOpen = false
    private var wheelOpenNs = 0L
    private var startYaw = 0f
    private var startPitch = 0f
    private var hoveredSlot = -1

    private var currentEmote: EmoteDefinition? = null
    private var emoteStartNs = 0L
    private var nextRandomMs = 0L

    override fun onEnabled() {
        PlayerMotionStorage.INSTANCE.ensureLoaded()
    }

    override fun onDisabled() {
        wheelOpen = false
        hoveredSlot = -1
        currentEmote = null
        nextRandomMs = 0L
    }

    fun openEditor() {
        if (mc.player == null) return
        PlayerMotionStorage.INSTANCE.ensureLoaded()
        mc.gui.setScreen(PlayerMotionScreen())
    }

    fun activeEmote(): EmoteDefinition? {
        if (!running) return null
        return currentEmote
    }

    fun isWheelOpen(): Boolean = running && wheelOpen

    fun currentFrame(): Float {
        val emote = currentEmote ?: return 0.0f
        var elapsedMs = (System.nanoTime() - emoteStartNs) / 1_000_000L
        if (emote.looping) {
            val clip = emote.clipLengthMs()
            if (clip > 0L) elapsedMs %= clip
        }
        return elapsedMs / 50.0f
    }

    fun play(emote: EmoteDefinition?) {
        if (emote == null) return
        PlayerMotionLibrary.INSTANCE.action(emote)
        currentEmote = emote
        emoteStartNs = System.nanoTime()
    }

    fun stopEmote() {
        currentEmote = null
    }

    fun slotCount(): Int = slots.coerceIn(4, PlayerMotionStorage.MAX_SLOTS)

    private fun playRandomWheelEmote() {
        PlayerMotionStorage.INSTANCE.ensureLoaded()
        val count = slotCount()
        val curId = currentEmote?.id ?: 0
        val candidates = ArrayList<Int>(count)
        for (i in 0 until count) {
            val id = PlayerMotionStorage.INSTANCE.getSlot(i)
            if (id > 0 && PlayerMotionLibrary.INSTANCE.byId(id) != null) {
                candidates.add(id)
            }
        }
        if (candidates.isEmpty()) return
        if (candidates.size > 1) {
            candidates.removeIf { it == curId }
        }
        val chosen = candidates[ThreadLocalRandom.current().nextInt(candidates.size)]
        play(PlayerMotionLibrary.INSTANCE.byId(chosen))
    }

    @Suppress("unused")
    private val perspectiveHandler = handler<PerspectiveEvent> { event ->
        if (autoThirdPerson && currentEmote != null && event.perspective == CameraType.FIRST_PERSON) {
            event.perspective = CameraType.THIRD_PERSON_BACK
        }
    }

    @Suppress("unused")
    private val keyHandler = handler<KeyboardKeyEvent> { event ->
        if (mc.player == null || mc.gui.screen() != null) return@handler

        if (editorKey.boundKey != InputConstants.UNKNOWN && event.key == editorKey.boundKey && event.isPressed) {
            openEditor()
            return@handler
        }

        if (wheelKey.boundKey != InputConstants.UNKNOWN && event.key == wheelKey.boundKey) {
            when {
                event.isPressed -> if (!wheelOpen) openWheel()
                event.isReleased -> if (wheelOpen) finishWheel()
            }
        }
    }

    private fun openWheel() {
        val player = mc.player ?: return
        PlayerMotionStorage.INSTANCE.ensureLoaded()
        wheelOpen = true
        wheelOpenNs = System.nanoTime()
        startYaw = player.yRot
        startPitch = player.xRot
        hoveredSlot = -1
    }

    private fun updateHoveredSlot() {
        val player = mc.player ?: return
        if (!wheelOpen) return
        val dyaw = Mth.wrapDegrees(player.yRot - startYaw)
        val dpitch = player.xRot - startPitch
        val dx = dyaw
        val dy = -dpitch
        val len = hypot(dx, dy)
        if (len < DEAD_ZONE_DEGREES) {
            hoveredSlot = -1
            return
        }
        var angle = Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())).toFloat()
        if (angle < 0.0f) angle += 360.0f
        val count = slotCount()
        hoveredSlot = (angle / (360.0f / count)).roundToInt() % count
    }

    private fun finishWheel() {
        updateHoveredSlot()
        val index = hoveredSlot
        wheelOpen = false
        hoveredSlot = -1
        if (index < 0) {
            // Releasing inside the dead-zone while an emote is active stops the current emote
            if (currentEmote != null) stopEmote()
            return
        }
        val id = PlayerMotionStorage.INSTANCE.getSlot(index)
        if (id <= 0) return
        play(PlayerMotionLibrary.INSTANCE.byId(id))
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val player = mc.player
        if (player == null) {
            wheelOpen = false
            hoveredSlot = -1
            currentEmote = null
            nextRandomMs = 0L
            return@handler
        }

        if (wheelOpen) {
            if (mc.gui.screen() != null) {
                wheelOpen = false
                hoveredSlot = -1
            } else {
                updateHoveredSlot()
            }
        }

        val emote = currentEmote
        if (emote != null) {
            val elapsedMs = (System.nanoTime() - emoteStartNs) / 1_000_000L
            if (!emote.looping && elapsedMs >= emote.playLengthMs()) {
                currentEmote = null
            } else if (emote.stopOnMove && isMoving()) {
                currentEmote = null
            }
        }

        if (random && mc.gui.screen() == null && !wheelOpen) {
            val now = System.currentTimeMillis()
            if (nextRandomMs == 0L) {
                nextRandomMs = now + randomDelay * 1000L
            } else if (now >= nextRandomMs) {
                nextRandomMs = now + randomDelay * 1000L
                playRandomWheelEmote()
            }
        } else {
            nextRandomMs = 0L
        }
    }

    private fun isMoving(): Boolean {
        val p = mc.player ?: return false
        if (p.zza != 0.0f || p.xxa != 0.0f || p.isShiftKeyDown) return true
        val dx = p.x - p.xo
        val dz = p.z - p.zo
        return dx * dx + dz * dz > 0.0025
    }

    @Suppress("unused")
    private val overlayHandler = handler<OverlayRenderEvent> { event ->
        if (!wheelOpen || mc.player == null) return@handler
        updateHoveredSlot()

        val ctx = event.context
        val sw = ctx.guiWidth().toFloat()
        val sh = ctx.guiHeight().toFloat()
        val cx = sw * 0.5f
        val cy = sh * 0.5f

        val openProgress = min(1.0f, ((System.nanoTime() - wheelOpenNs) / 1_000_000.0f) / WHEEL_FADE_MS)
        val ease = 1.0f - (1.0f - openProgress) * (1.0f - openProgress)

        // Subtle backdrop dim
        UiDraw.fillBox(ctx, 0f, 0f, sw, sh, mulAlpha(0xFF06090F.toInt(), 0.28f * ease))

        val count = slotCount()
        val step = 360.0f / count
        val gap = 3.2f
        val innerR = 46.0f * (0.86f + 0.14f * ease)
        val baseOuterR = 134.0f * (0.86f + 0.14f * ease)
        val hoverOuterR = 142.0f * (0.86f + 0.14f * ease)

        val storage = PlayerMotionStorage.INSTANCE
        val library = PlayerMotionLibrary.INSTANCE

        for (i in 0 until count) {
            val hovered = i == hoveredSlot
            val id = storage.getSlot(i)
            val emote = library.byId(id)
            val active = emote != null && currentEmote != null && currentEmote!!.id == emote.id

            val centerDeg = i * step
            val a0 = centerDeg - step * 0.5f + gap * 0.5f
            val a1 = centerDeg + step * 0.5f - gap * 0.5f
            val outerR = if (hovered) hoverOuterR else baseOuterR

            val fill = when {
                hovered -> mulAlpha(0xFF29A6FF.toInt(), 0.56f * ease)
                active -> mulAlpha(0xFF29A6FF.toInt(), 0.30f * ease)
                else -> mulAlpha(0xFF0E131C.toInt(), 0.72f * ease)
            }
            val rim = when {
                hovered -> mulAlpha(0xFFFFFFFF.toInt(), 0.92f * ease)
                active -> mulAlpha(0xFF29A6FF.toInt(), 0.78f * ease)
                else -> mulAlpha(0xFFFFFFFF.toInt(), 0.16f * ease)
            }

            drawRingSector(ctx, cx, cy, innerR, outerR, a0, a1, fill, rim)

            val rad = Math.toRadians(centerDeg.toDouble())
            val midR = (innerR + outerR) * 0.5f
            val lx = cx + sin(rad).toFloat() * midR
            val ly = cy - cos(rad).toFloat() * midR

            val label = emote?.name ?: "Empty"
            val labelCol = when {
                emote == null -> mulAlpha(0xFFFFFFFF.toInt(), 0.36f * ease)
                hovered -> mulAlpha(0xFFFFFFFF.toInt(), 0.98f * ease)
                else -> mulAlpha(0xFFEAF2FA.toInt(), 0.88f * ease)
            }
            val fontSize = if (hovered) 10.0f else 9.0f
            val clipped = UiDraw.ellipsize(label, 72f, fontSize, if (hovered) UiFontWeight.SEMIBOLD else UiFontWeight.MEDIUM)
            val tw = UiDraw.measureText(clipped, fontSize, if (hovered) UiFontWeight.SEMIBOLD else UiFontWeight.MEDIUM)
            val lh = UiDraw.lineHeight(fontSize, if (hovered) UiFontWeight.SEMIBOLD else UiFontWeight.MEDIUM)
            UiDraw.drawText(
                ctx,
                clipped,
                lx - tw * 0.5f,
                ly - lh * 0.5f - 3f,
                fontSize,
                labelCol,
                weight = if (hovered) UiFontWeight.SEMIBOLD else UiFontWeight.MEDIUM,
                shadow = true,
            )
            val slotTag = "#${i + 1}" + if (emote?.looping == true) " · LOOP" else ""
            val swTag = UiDraw.measureText(slotTag, 7.5f, UiFontWeight.REGULAR)
            UiDraw.drawText(
                ctx,
                slotTag,
                lx - swTag * 0.5f,
                ly + lh * 0.5f - 2f,
                7.5f,
                mulAlpha(0xFFA8BACD.toInt(), (if (hovered) 0.92f else 0.55f) * ease),
                weight = UiFontWeight.REGULAR,
            )
        }

        // Center hub + look-direction cursor dot
        val hubR = 36f * ease
        UiDraw.fillBox(
            ctx,
            cx - hubR,
            cy - hubR,
            hubR * 2f,
            hubR * 2f,
            color = mulAlpha(0xFF0E131C.toInt(), 0.84f * ease),
            radius = hubR,
            borderColor = mulAlpha(0xFFFFFFFF.toInt(), 0.20f * ease),
            borderWidth = 1.0f,
        )

        val player = mc.player!!
        val dyaw = Mth.wrapDegrees(player.yRot - startYaw)
        val dpitch = player.xRot - startPitch
        val dist = min(1.0f, hypot(dyaw, -dpitch) / 32.0f)
        val lookAngle = atan2(dyaw.toDouble(), (-dpitch).toDouble())
        val dotX = cx + sin(lookAngle).toFloat() * (dist * (hubR - 8f))
        val dotY = cy - cos(lookAngle).toFloat() * (dist * (hubR - 8f))
        val dotCol = if (hoveredSlot >= 0) mulAlpha(0xFF29A6FF.toInt(), 0.95f * ease) else mulAlpha(0xFFFFFFFF.toInt(), 0.72f * ease)
        UiDraw.fillBox(ctx, dotX - 4f, dotY - 4f, 8f, 8f, color = dotCol, radius = 4f)

        val hoveredEmote = if (hoveredSlot >= 0) library.byId(storage.getSlot(hoveredSlot)) else null
        val bottomTitle = when {
            hoveredEmote != null -> hoveredEmote.name
            currentEmote != null -> "Stop ${currentEmote!!.name}"
            else -> "Turn Camera to Select Emote"
        }
        val btW = UiDraw.measureText(bottomTitle, 11f, UiFontWeight.SEMIBOLD)
        UiDraw.drawText(
            ctx,
            bottomTitle,
            cx - btW * 0.5f,
            cy + hoverOuterR + 14f,
            11f,
            mulAlpha(0xFFFFFFFF.toInt(), 0.92f * ease),
            weight = UiFontWeight.SEMIBOLD,
            shadow = true,
        )
        val hint = "Release [${wheelKey.boundKey.displayName.string}] to confirm · [${editorKey.boundKey.displayName.string}] Edit Wheel"
        val hw = UiDraw.measureText(hint, 8.5f, UiFontWeight.REGULAR)
        UiDraw.drawText(
            ctx,
            hint,
            cx - hw * 0.5f,
            cy + hoverOuterR + 29f,
            8.5f,
            mulAlpha(0xFFB8C6D6.toInt(), 0.72f * ease),
            weight = UiFontWeight.REGULAR,
        )
    }

    internal fun drawRingSector(
        ctx: GuiGraphicsExtractor,
        cx: Float,
        cy: Float,
        innerR: Float,
        outerR: Float,
        startDeg: Float,
        endDeg: Float,
        fillColor: Int,
        rimColor: Int,
    ) {
        val segs = max(8, ((abs(endDeg - startDeg) / 4.0f).roundToInt()))
        val minX = cx - outerR - 2f
        val minY = cy - outerR - 2f
        val maxX = cx + outerR + 2f
        val maxY = cy + outerR + 2f
        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = ctx.getBounds(minX, minY, maxX, maxY),
        ) { pose ->
            for (s in 0 until segs) {
                val t0 = s.toFloat() / segs
                val t1 = (s + 1).toFloat() / segs
                val r0 = Math.toRadians((startDeg + (endDeg - startDeg) * t0).toDouble())
                val r1 = Math.toRadians((startDeg + (endDeg - startDeg) * t1).toDouble())
                val s0 = sin(r0).toFloat()
                val c0 = cos(r0).toFloat()
                val s1 = sin(r1).toFloat()
                val c1 = cos(r1).toFloat()

                val ix0 = cx + s0 * innerR
                val iy0 = cy - c0 * innerR
                val ox0 = cx + s0 * outerR
                val oy0 = cy - c0 * outerR
                val ix1 = cx + s1 * innerR
                val iy1 = cy - c1 * innerR
                val ox1 = cx + s1 * outerR
                val oy1 = cy - c1 * outerR

                addVertexWith2DPose(pose, ix0, iy0).setColor(fillColor)
                addVertexWith2DPose(pose, ox0, oy0).setColor(fillColor)
                addVertexWith2DPose(pose, ox1, oy1).setColor(fillColor)

                addVertexWith2DPose(pose, ix0, iy0).setColor(fillColor)
                addVertexWith2DPose(pose, ox1, oy1).setColor(fillColor)
                addVertexWith2DPose(pose, ix1, iy1).setColor(fillColor)
            }
        }

        if ((rimColor ushr 24) != 0) {
            for (s in 0 until segs) {
                val t0 = s.toFloat() / segs
                val t1 = (s + 1).toFloat() / segs
                val r0 = Math.toRadians((startDeg + (endDeg - startDeg) * t0).toDouble())
                val r1 = Math.toRadians((startDeg + (endDeg - startDeg) * t1).toDouble())
                UiDraw.drawLineSegment(
                    ctx,
                    cx + sin(r0).toFloat() * outerR,
                    cy - cos(r0).toFloat() * outerR,
                    cx + sin(r1).toFloat() * outerR,
                    cy - cos(r1).toFloat() * outerR,
                    1.35f,
                    rimColor,
                )
                UiDraw.drawLineSegment(
                    ctx,
                    cx + sin(r0).toFloat() * innerR,
                    cy - cos(r0).toFloat() * innerR,
                    cx + sin(r1).toFloat() * innerR,
                    cy - cos(r1).toFloat() * innerR,
                    1.1f,
                    mulAlpha(rimColor, 0.65f),
                )
            }
            val rStart = Math.toRadians(startDeg.toDouble())
            val rEnd = Math.toRadians(endDeg.toDouble())
            UiDraw.drawLineSegment(
                ctx,
                cx + sin(rStart).toFloat() * innerR,
                cy - cos(rStart).toFloat() * innerR,
                cx + sin(rStart).toFloat() * outerR,
                cy - cos(rStart).toFloat() * outerR,
                1.1f,
                mulAlpha(rimColor, 0.72f),
            )
            UiDraw.drawLineSegment(
                ctx,
                cx + sin(rEnd).toFloat() * innerR,
                cy - cos(rEnd).toFloat() * innerR,
                cx + sin(rEnd).toFloat() * outerR,
                cy - cos(rEnd).toFloat() * outerR,
                1.1f,
                mulAlpha(rimColor, 0.72f),
            )
        }
    }

    internal fun mulAlpha(argb: Int, factor: Float): Int {
        val baseA = (argb ushr 24) and 0xFF
        val outA = (baseA * factor.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return ARGB.color(outA, (argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
    }
}
