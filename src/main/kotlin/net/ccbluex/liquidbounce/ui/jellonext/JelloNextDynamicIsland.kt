@file:Suppress("TooManyFunctions", "MagicNumber", "LongMethod", "CyclomaticComplexMethod")

package net.ccbluex.liquidbounce.ui.jellonext

import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.misc.music.CoverCache
import net.ccbluex.liquidbounce.features.module.modules.misc.music.MusicIsland
import net.ccbluex.liquidbounce.features.module.modules.misc.music.MusicManager
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.utils.client.mc
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.Holder
import net.minecraft.util.Mth
import net.minecraft.world.effect.MobEffect
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffectUtil
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 1:1 reproduction of Jello-Next's `AetherisDynamicIsland`:
 * - Google Figure-2 smoked-glass stadium pill (`R_out = 19`, concentric `R_in = R_out - 4 = 15`)
 * - Perched animated Bocchi / Kessoku Band / Chibi GIF standing on top of the glass rim
 * - Bundled 3D kinetic flip (`MORPH_SWAP_T = 0.42`, `MORPH_DURATION_SEC = 0.58`)
 * - Live states: STANDBY, EFFECT (with 1:1 EffectHUD handoff), SCAFFOLD, CHEST, MOTION, MUSIC (+ synced lyric sub-row)
 * - Classic Pill mode (`Emblem | Jello | 26.3 | FPS | ms`)
 */
object JelloNextDynamicIsland {

    enum class IslandStyle(val displayName: String) {
        ALL_BOCCHI("All Bocchi"),
        KESSOKU_BAND("Kessoku Band"),
        CHIBI_ACTIONS("Chibi Actions"),
        CLASSIC_PILL("Classic Pill"),
    }

    enum class IslandState {
        STANDBY,
        EFFECT,
        SCAFFOLD,
        CHEST,
        MOTION,
        MUSIC,
    }

    private val BAND_CLIPS = mapOf(
        IslandState.STANDBY to arrayOf("jello/island/band/standby_0.gif", "jello/island/band/standby_1.gif", "jello/island/band/standby_2.gif"),
        IslandState.EFFECT to arrayOf("jello/island/band/effect_0.gif", "jello/island/band/effect_1.gif", "jello/island/band/effect_2.gif"),
        IslandState.SCAFFOLD to arrayOf("jello/island/band/scaffold_0.gif", "jello/island/band/scaffold_1.gif", "jello/island/band/scaffold_2.gif"),
        IslandState.CHEST to arrayOf("jello/island/band/chest_0.gif", "jello/island/band/chest_1.gif"),
        IslandState.MOTION to arrayOf("jello/island/band/inv_0.gif", "jello/island/band/inv_1.gif", "jello/island/band/inv_2.gif"),
        IslandState.MUSIC to arrayOf("jello/island/band/standby_0.gif", "jello/island/band/standby_1.gif"),
    )

    private val CHIBI_CLIPS = mapOf(
        IslandState.STANDBY to arrayOf("jello/island/chibi/standby_0.gif", "jello/island/chibi/standby_1.gif", "jello/island/chibi/standby_2.gif"),
        IslandState.EFFECT to arrayOf("jello/island/chibi/effect_0.gif", "jello/island/chibi/effect_1.gif", "jello/island/chibi/effect_2.gif", "jello/island/chibi/effect_3.gif"),
        IslandState.SCAFFOLD to arrayOf("jello/island/chibi/scaffold_0.gif", "jello/island/chibi/scaffold_1.gif", "jello/island/chibi/scaffold_2.gif"),
        IslandState.CHEST to arrayOf("jello/island/chibi/chest_0.gif", "jello/island/chibi/chest_1.gif", "jello/island/chibi/chest_2.gif"),
        IslandState.MOTION to arrayOf("jello/island/chibi/inv_0.gif", "jello/island/chibi/inv_1.gif", "jello/island/chibi/inv_2.gif"),
        IslandState.MUSIC to arrayOf("jello/island/chibi/standby_0.gif", "jello/island/chibi/standby_2.gif"),
    )

    private const val MORPH_DURATION_SEC = 0.58f
    private const val MORPH_SWAP_T = 0.42f

    private var activeState = IslandState.STANDBY
    private var prevState = IslandState.STANDBY
    private var morphT = 1.0f
    private var activeClipPath = "jello/island/band/standby_0.gif"
    private var prevClipPath = "jello/island/band/standby_0.gif"
    private var clipVariantSeed = 0
    private var lastStandbyRotateMs = System.currentTimeMillis()

    private var animPillW = 192.0f
    private var animPillH = 38.0f
    private val smoothedGlowRgb = floatArrayOf(0.86f, 0.72f, 0.78f)
    private var smoothedBps = 0.0f

    // Synchronized 1:1 Effect handoff state
    private val knownEffects = HashSet<Holder<MobEffect>>()
    private var activeEffectAlert: Holder<MobEffect>? = null
    private var effectAlertUntilMs = 0L

    // Music track spotlight
    private var lastSongId = -1L

    data class FlipPose(
        val usePrev: Boolean,
        val yawDeg: Float,
        val rollDeg: Float,
        val scaleX: Float,
        val scaleY: Float,
        val liftY: Float,
        val alpha: Float,
        val flash: Float,
    )

    fun isEffectShowingInIsland(effect: Holder<MobEffect>): Boolean {
        return activeState == IslandState.EFFECT &&
            activeEffectAlert == effect &&
            System.currentTimeMillis() < effectAlertUntilMs
    }

    private fun computeBundledFlipPose(t: Float): FlipPose {
        if (t >= 0.999f) {
            return FlipPose(false, 0f, 0f, 1f, 1f, 0f, 1f, 0f)
        }
        val flash = sin(Math.PI * t.coerceIn(0f, 1f)).toFloat() * exp(-2.2f * abs(t - MORPH_SWAP_T) * 4.0f)
        if (t < MORPH_SWAP_T) {
            val u = (t / MORPH_SWAP_T).coerceIn(0f, 1f)
            val ease = u * u * (2.2f - 1.2f * u)
            return FlipPose(
                usePrev = true,
                yawDeg = ease * 88.0f,
                rollDeg = -ease * 4.5f,
                scaleX = 1.0f - ease * 0.24f,
                scaleY = 1.0f + ease * 0.08f,
                liftY = -sin(u * Math.PI).toFloat() * 5.5f,
                alpha = (1.0f - u * 0.65f).coerceIn(0f, 1f),
                flash = flash,
            )
        } else {
            val v = ((t - MORPH_SWAP_T) / (1.0f - MORPH_SWAP_T)).coerceIn(0f, 1f)
            val decay = exp(-5.6f * v)
            val spring = 1.0f - decay * cos(8.5f * v)
            return FlipPose(
                usePrev = false,
                yawDeg = -(1.0f - spring) * 88.0f,
                rollDeg = (1.0f - spring) * 5.0f,
                scaleX = 0.80f + 0.20f * spring,
                scaleY = 1.06f - 0.06f * spring,
                liftY = -decay * sin(v * Math.PI * 1.5).toFloat() * 6.0f,
                alpha = (0.35f + v * 0.85f).coerceIn(0f, 1f),
                flash = flash,
            )
        }
    }

    private fun pickClipFor(state: IslandState, style: IslandStyle): String {
        clipVariantSeed++
        val useBand = when (style) {
            IslandStyle.KESSOKU_BAND -> true
            IslandStyle.CHIBI_ACTIONS -> false
            else -> (clipVariantSeed % 2 == 0)
        }
        val map = if (useBand) BAND_CLIPS else CHIBI_CLIPS
        val arr = map[state] ?: BAND_CLIPS.getValue(IslandState.STANDBY)
        return arr[Math.floorMod(clipVariantSeed, arr.size)]
    }

    private fun updateLiveState(style: IslandStyle, dt: Float) {
        val now = System.currentTimeMillis()
        val player = mc.player

        // Update live horizontal BPS
        if (player != null) {
            val dx = player.x - player.xo
            val dz = player.z - player.zo
            val instantBps = (hypot(dx, dz) * 20.0).toFloat()
            smoothedBps = JelloNextPalette.approach(smoothedBps, instantBps, 10.0f, dt)

            // Detect newly acquired potion effects for 1:1 Effect handoff
            val currentTypes = HashSet<Holder<MobEffect>>()
            for (inst in player.activeEffects) {
                currentTypes.add(inst.effect)
                if (inst.effect !in knownEffects) {
                    activeEffectAlert = inst.effect
                    effectAlertUntilMs = now + 2050L
                }
            }
            knownEffects.clear()
            knownEffects.addAll(currentTypes)
        } else {
            knownEffects.clear()
            smoothedBps = 0f
        }

        // Check Music state
        val song = MusicManager.current
        if (song != null && song.id != lastSongId) {
            lastSongId = song.id
        } else if (song == null) {
            lastSongId = -1L
        }

        val scaffoldActive = ModuleManager.find { it.name.equals("Scaffold", ignoreCase = true) }?.running == true
        val chestOpen = mc.gui.screen() is AbstractContainerScreen<*> && player != null
        val effectAlertActive = activeEffectAlert != null && now < effectAlertUntilMs &&
            player?.getEffect(activeEffectAlert!!) != null
        val musicActive = song != null && MusicManager.isPlaying()

        val desired = when {
            effectAlertActive -> IslandState.EFFECT
            scaffoldActive -> IslandState.SCAFFOLD
            chestOpen -> IslandState.CHEST
            musicActive -> IslandState.MUSIC
            smoothedBps >= 7.8f -> IslandState.MOTION
            else -> IslandState.STANDBY
        }

        if (desired != activeState) {
            prevState = activeState
            prevClipPath = activeClipPath
            activeState = desired
            activeClipPath = pickClipFor(desired, style)
            morphT = 0.0f
            lastStandbyRotateMs = now
        } else if (activeState == IslandState.STANDBY && now - lastStandbyRotateMs > 14_000L) {
            lastStandbyRotateMs = now
            prevState = activeState
            prevClipPath = activeClipPath
            activeClipPath = pickClipFor(IslandState.STANDBY, style)
            morphT = 0.0f
        }

        if (morphT < 1.0f) {
            morphT = min(1.0f, morphT + dt / MORPH_DURATION_SEC)
        }
    }

    /**
     * Renders the Dynamic Island or Classic Pill watermark and returns `(x, y, w, h)` bounds for drag hit-testing.
     */
    fun render(
        ctx: GuiGraphicsExtractor,
        centerX: Float,
        topY: Float,
        style: IslandStyle,
        showLyrics: Boolean,
        dt: Float,
        alpha: Float = 1.0f,
    ): FloatArray {
        if (style == IslandStyle.CLASSIC_PILL) {
            return renderClassicPill(ctx, centerX, topY, alpha)
        }

        updateLiveState(style, dt)
        val pose = computeBundledFlipPose(morphT)
        val displayState = if (pose.usePrev) prevState else activeState
        val clipPath = if (pose.usePrev) prevClipPath else activeClipPath

        // Pre-warm standby + current clip
        val clip = JelloNextAssetManager.getOrLoadGif(clipPath)
            ?: JelloNextAssetManager.getOrLoadGif("jello/island/band/standby_0.gif")

        // Smoothly track GIF dominant RGB for the Figure-2 dyed top glass rim
        val targetDom = clip?.dominantRgb ?: floatArrayOf(0.86f, 0.72f, 0.78f)
        for (i in 0..2) {
            smoothedGlowRgb[i] = JelloNextPalette.approach(smoothedGlowRgb[i], targetDom[i], 6.5f, dt)
        }

        val fps = mc.fps
        val ping = mc.player?.let { mc.connection?.getPlayerInfo(it.uuid)?.latency } ?: 0

        // Compute content width for displayState
        val targetPillH = 38.0f
        val targetPillW = measureTargetWidth(displayState, fps, ping)
        animPillW = JelloNextPalette.approach(animPillW, targetPillW, 14.0f, dt)
        animPillH = JelloNextPalette.approach(animPillH, targetPillH, 14.0f, dt)

        // Reserve space above pill for the perched Bocchi/Chibi GIF
        val gifReserveTop = 26.0f
        val pillX = centerX - animPillW * 0.5f
        val pillY = topY + gifReserveTop
        val timeSec = (System.nanoTime() % 3_600_000_000_000L) / 1_000_000_000.0f
        val breath = 0.85f + 0.15f * sin(timeSec * 2.4f)

        // 1. Perched animated Bocchi/Chibi GIF standing right on top of the capsule rim (strictly aspect-preserved!)
        val frameTex = clip?.currentFrame()
        if (frameTex != null) {
            val maxGifW = max(56.0f, min(116.0f, animPillW - 16.0f))
            val fit = JelloNextAssetManager.fitSize(clip.width, clip.height, maxGifW, 42.0f)
            val drawW = fit[0]
            val drawH = fit[1]
            val bobY = sin(timeSec * 2.8f) * 0.9f
            val gifCx = centerX
            val gifCy = pillY - drawH * 0.5f + 5.5f + bobY + pose.liftY
            JelloNextPalette.drawPerspective3DTexture(
                ctx,
                frameTex.id,
                gifCx,
                gifCy,
                drawW,
                drawH,
                pose.yawDeg,
                pose.rollDeg,
                pose.scaleX,
                pose.scaleY,
                pose.alpha * alpha,
            )
        }

        // 2. Figure-2 Smoked-Glass Stadium Pill with icon-dyed top rim & exterior-cutout shadow
        ctx.pose().withPush {
            translate(centerX, pillY + animPillH * 0.5f)
            scale(0.96f + 0.04f * pose.scaleX, 0.97f + 0.03f * pose.scaleY)
            translate(-centerX, -(pillY + animPillH * 0.5f))

            JelloNextPalette.drawFigure2GlassPill(
                ctx,
                pillX,
                pillY,
                animPillW,
                animPillH,
                centerX,
                smoothedGlowRgb,
                breath,
                pose.flash,
                alpha,
            )

            // 3. State-specific interior content clipped cleanly inside capsule
            val contentAlpha = pose.alpha * alpha
            val sx1 = (pillX + 3f).toInt()
            val sy1 = (pillY + 2f).toInt()
            val sx2 = max(sx1 + 1, (pillX + animPillW - 3f).toInt())
            val sy2 = max(sy1 + 1, (pillY + animPillH - 2f).toInt())
            ctx.enableScissor(sx1, sy1, sx2, sy2)
            when (displayState) {
                IslandState.STANDBY -> drawStandbyContent(ctx, pillX, pillY, animPillW, animPillH, fps, ping, timeSec, contentAlpha)
                IslandState.EFFECT -> drawEffectContent(ctx, pillX, pillY, animPillW, animPillH, contentAlpha)
                IslandState.SCAFFOLD -> drawScaffoldContent(ctx, pillX, pillY, animPillW, animPillH, contentAlpha)
                IslandState.CHEST -> drawChestContent(ctx, pillX, pillY, animPillW, animPillH, contentAlpha)
                IslandState.MOTION -> drawMotionContent(ctx, pillX, pillY, animPillW, animPillH, contentAlpha)
                IslandState.MUSIC -> drawMusicContent(ctx, pillX, pillY, animPillW, animPillH, contentAlpha)
            }
            ctx.disableScissor()
        }

        // 4. Synced Lyric Sub-Row directly beneath capsule when Music is playing!
        var totalH = gifReserveTop + animPillH
        if (showLyrics && MusicManager.current != null && MusicManager.isPlaying()) {
            MusicIsland.tick(dt)
            val lyric = MusicIsland.currentLyric().trim()
            if (lyric.isNotEmpty()) {
                val ly = pillY + animPillH + 9.0f
                val maxW = 280.0f
                val clipped = JelloNextPalette.ellipsize(JelloNextPalette.FontRole.LABEL_SM, lyric, maxW)
                val tw = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_SM, clipped) + 18.0f
                JelloNextPalette.drawAcrylicPanel(
                    ctx,
                    centerX - tw * 0.5f,
                    ly - 8.5f,
                    tw,
                    17.0f,
                    8.5f,
                    JelloNextPalette.hudBgRgb,
                    JelloNextPalette.hudBgAlpha * 0.72f * alpha,
                    0.22f * alpha,
                    useBlur = true,
                )
                JelloNextPalette.drawText(
                    ctx,
                    JelloNextPalette.FontRole.LABEL_SM,
                    clipped,
                    centerX,
                    ly,
                    JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
                    alignX = 0,
                    alignY = 0,
                )
                totalH += 22.0f
            }
        }

        return floatArrayOf(pillX, topY, animPillW, totalH)
    }

    private fun measureTargetWidth(state: IslandState, fps: Int, ping: Int): Float {
        return when (state) {
            IslandState.STANDBY -> {
                val badgeW = 68.0f
                val metric = "$fps fps · ${ping}ms"
                val mw = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_LG, metric)
                4f + badgeW + 10f + mw + 14f
            }
            IslandState.EFFECT -> {
                val inst = activeEffectAlert?.let { mc.player?.getEffect(it) }
                val name = inst?.effect?.value()?.displayName?.string ?: "Effect"
                val nw = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_LG, name)
                44f + nw + 56f
            }
            IslandState.SCAFFOLD -> 208.0f
            IslandState.CHEST -> 222.0f
            IslandState.MOTION -> 196.0f
            IslandState.MUSIC -> {
                val s = MusicManager.current
                val title = if (s != null) JelloNextPalette.ellipsize(JelloNextPalette.FontRole.LABEL_LG, s.name, 128f) else "Music"
                val tw = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_LG, title)
                46f + max(96f, tw) + 22f
            }
        }
    }

    private fun drawStandbyContent(
        ctx: GuiGraphicsExtractor,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        fps: Int,
        ping: Int,
        timeSec: Float,
        alpha: Float,
    ) {
        // Concentric inner swirling-smoke badge: R_in = R_out - 4px (30px tall)
        val inset = 4.0f
        val badgeH = h - inset * 2.0f
        val badgeW = 68.0f
        val badgeX = x + inset
        val badgeY = y + inset
        JelloNextPalette.drawSmokePill(
            ctx,
            badgeX,
            badgeY,
            badgeW,
            badgeH,
            badgeH * 0.5f,
            JelloNextPalette.primary(),
            0.95f * alpha,
            seed = 0.21f,
            textSafe = true,
        )

        // Kinetic "Jello" artistic typography with gentle per-letter wave & traveling specular gleam
        val word = "Jello"
        val totalTw = JelloNextPalette.measureText(JelloNextPalette.FontRole.ISLAND_ART, word)
        var curX = badgeX + (badgeW - totalTw) * 0.5f
        val midY = badgeY + badgeH * 0.5f - 0.5f
        val gleamPos = ((timeSec * 0.85f) % 2.2f) * word.length
        for (i in word.indices) {
            val chStr = word[i].toString()
            val cw = JelloNextPalette.measureText(JelloNextPalette.FontRole.ISLAND_ART, chStr)
            val waveY = sin(timeSec * 3.1f + i * 0.65f) * 0.65f
            val gleam = (1.0f - abs(i - gleamPos) * 0.85f).coerceIn(0f, 1f)
            val col = JelloNextPalette.lerpRgba(0xF3F6FC, 0xFFFFFF, gleam, (0.94f + 0.06f * gleam) * alpha)
            JelloNextPalette.drawText(
                ctx,
                JelloNextPalette.FontRole.ISLAND_ART,
                chStr,
                curX,
                midY + waveY,
                col,
                alignX = -1,
                alignY = 0,
                shadow = true,
            )
            curX += cw
        }

        val metric = "$fps fps · ${ping}ms"
        JelloNextPalette.drawText(
            ctx,
            JelloNextPalette.FontRole.LABEL_LG,
            metric,
            badgeX + badgeW + 10.0f,
            y + h * 0.5f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.90f * alpha),
            alignX = -1,
            alignY = 0,
        )
    }

    private fun drawEffectContent(ctx: GuiGraphicsExtractor, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
        val inst: MobEffectInstance? = activeEffectAlert?.let { mc.player?.getEffect(it) }
        val rawRgb = inst?.effect?.value()?.color ?: JelloNextPalette.primary()
        val harmonized = JelloNextPalette.lerpRgba(rawRgb, JelloNextPalette.primary(), 0.35f, 1.0f) and 0x00FFFFFF

        val iconBox = h - 8.0f
        JelloNextPalette.drawSmokePill(ctx, x + 4f, y + 4f, iconBox, iconBox, iconBox * 0.5f, harmonized, 0.92f * alpha, 0.44f)
        // Mini potion flask vector inside concentric circle
        val cx = x + 4f + iconBox * 0.5f
        val cy = y + h * 0.5f
        JelloNextPalette.drawCircleOutline(ctx, cx, cy + 1.5f, 5.2f, 1.3f, JelloNextPalette.rgba(0xFFFFFF, 0.92f * alpha))
        UiDraw.fillBox(ctx, cx - 2.2f, cy - 6.2f, 4.4f, 3.2f, JelloNextPalette.rgba(0xFFFFFF, 0.90f * alpha), radius = 1.0f)

        val name = inst?.effect?.value()?.displayName?.string ?: "Effect Active"
        val amp = if (inst != null && inst.amplifier > 0) " ${inst.amplifier + 1}" else ""
        val dur = if (inst != null) MobEffectUtil.formatDuration(inst, 1.0f, 20.0f).string else "0:00"

        JelloNextPalette.drawText(
            ctx,
            JelloNextPalette.FontRole.LABEL_LG,
            name + amp,
            x + 4f + iconBox + 9f,
            y + h * 0.36f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.95f * alpha),
            alignX = -1,
            alignY = 0,
        )
        JelloNextPalette.drawText(
            ctx,
            JelloNextPalette.FontRole.MONO_SM,
            "+ $dur",
            x + 4f + iconBox + 9f,
            y + h * 0.70f,
            JelloNextPalette.rgba(harmonized, 0.92f * alpha),
            alignX = -1,
            alignY = 0,
        )
    }

    private fun drawScaffoldContent(ctx: GuiGraphicsExtractor, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
        val player = mc.player
        var totalBlocks = 0
        var displayStack = ItemStack.EMPTY
        if (player != null) {
            val main = player.mainHandItem
            if (!main.isEmpty && main.item is BlockItem) displayStack = main
            for (i in 0 until 36) {
                val st = player.inventory.getItem(i)
                if (!st.isEmpty && st.item is BlockItem) {
                    totalBlocks += st.count
                    if (displayStack.isEmpty) displayStack = st
                }
            }
        }

        val iconBox = h - 8.0f
        UiDraw.fillBox(ctx, x + 4f, y + 4f, iconBox, iconBox, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.78f * alpha), radius = iconBox * 0.5f)
        if (!displayStack.isEmpty) {
            ctx.pose().withPush {
                translate(x + 4f + (iconBox - 16f) * 0.5f, y + 4f + (iconBox - 16f) * 0.5f)
                ctx.item(displayStack, 0, 0)
            }
        }

        val tx = x + 4f + iconBox + 9f
        JelloNextPalette.drawText(
            ctx,
            JelloNextPalette.FontRole.LABEL_LG,
            "Scaffold · $totalBlocks blk",
            tx,
            y + h * 0.35f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.95f * alpha),
            alignX = -1,
            alignY = 0,
        )
        val barW = (w - (tx - x) - 12f).coerceAtLeast(32f)
        val ratio = (totalBlocks / 128.0f).coerceIn(0.06f, 1.0f)
        UiDraw.fillBox(ctx, tx, y + h * 0.65f, barW, 4.5f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.80f * alpha), radius = 2.25f)
        JelloNextPalette.drawSmokePill(ctx, tx, y + h * 0.65f, barW * ratio, 4.5f, 2.25f, JelloNextPalette.primary(), 0.94f * alpha, 0.63f)
    }

    private fun drawChestContent(ctx: GuiGraphicsExtractor, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
        val screen = mc.gui.screen() as? AbstractContainerScreen<*>
        val stacks = ArrayList<ItemStack>(6)
        var nonEmptyTotal = 0
        if (screen != null) {
            val slots = screen.menu.slots
            val containerEnd = max(0, slots.size - 36)
            for (i in 0 until containerEnd) {
                val st = slots[i].item
                if (!st.isEmpty) {
                    nonEmptyTotal++
                    if (stacks.size < 5) stacks.add(st)
                }
            }
        }

        var ix = x + 10f
        val iy = y + (h - 16f) * 0.5f
        for (st in stacks) {
            ctx.item(st, ix.toInt(), iy.toInt())
            ix += 18f
        }
        val label = if (nonEmptyTotal == 0) "Container · Empty" else "$nonEmptyTotal stacks"
        JelloNextPalette.drawText(
            ctx,
            JelloNextPalette.FontRole.LABEL_LG,
            label,
            max(ix + 6f, x + 18f),
            y + h * 0.5f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.92f * alpha),
            alignX = -1,
            alignY = 0,
        )
    }

    private fun drawMotionContent(ctx: GuiGraphicsExtractor, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
        val iconBox = h - 8.0f
        JelloNextPalette.drawSmokePill(ctx, x + 4f, y + 4f, iconBox, iconBox, iconBox * 0.5f, JelloNextPalette.statusActive(), 0.92f * alpha, 0.77f)
        BocchiVectorIcons.drawCharacterEmblem(
            ctx,
            x + 4f + iconBox * 0.5f,
            y + h * 0.5f,
            iconBox * 0.62f,
            JelloNextAssetManager.resolveStandeeCharacter(),
            alpha,
        )
        val tx = x + 4f + iconBox + 9f
        val bpsStr = String.format(Locale.ROOT, "%.1f bps", smoothedBps)
        JelloNextPalette.drawText(
            ctx,
            JelloNextPalette.FontRole.LABEL_LG,
            "Velocity · $bpsStr",
            tx,
            y + h * 0.35f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.95f * alpha),
            alignX = -1,
            alignY = 0,
        )
        val barW = (w - (tx - x) - 12f).coerceAtLeast(32f)
        val ratio = (smoothedBps / 24.0f).coerceIn(0.08f, 1.0f)
        UiDraw.fillBox(ctx, tx, y + h * 0.65f, barW, 4.5f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.80f * alpha), radius = 2.25f)
        JelloNextPalette.drawSmokePill(ctx, tx, y + h * 0.65f, barW * ratio, 4.5f, 2.25f, JelloNextPalette.statusActive(), 0.94f * alpha, 0.88f)
    }

    private fun drawMusicContent(ctx: GuiGraphicsExtractor, x: Float, y: Float, w: Float, h: Float, alpha: Float) {
        val song = MusicManager.current
        val coverBox = h - 8.0f
        val coverId = song?.coverUrl?.let { CoverCache.get(it, radius = 0, targetSize = 64) }
        if (coverId != null) {
            UiDraw.drawRoundedTexture(ctx, coverId, x + 4f, y + 4f, coverBox, coverBox, coverBox * 0.5f, argb = JelloNextPalette.rgba(0xFFFFFF, alpha))
        } else {
            JelloNextPalette.drawSmokePill(ctx, x + 4f, y + 4f, coverBox, coverBox, coverBox * 0.5f, JelloNextPalette.primary(), 0.92f * alpha, 0.91f)
            BocchiVectorIcons.drawFloatingNoteMote(ctx, x + 4f + coverBox * 0.5f, y + h * 0.5f, 1.15f, 0, 0xFFFFFF, alpha)
        }

        val tx = x + 4f + coverBox + 9f
        val maxTextW = (w - (tx - x) - 12f).coerceAtLeast(48f)
        val title = JelloNextPalette.ellipsize(JelloNextPalette.FontRole.LABEL_LG, song?.name ?: "Playing", maxTextW)
        JelloNextPalette.drawText(
            ctx,
            JelloNextPalette.FontRole.LABEL_LG,
            title,
            tx,
            y + h * 0.35f,
            JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE, 0.95f * alpha),
            alignX = -1,
            alignY = 0,
        )
        val prog = MusicIsland.progress().coerceIn(0.04f, 1.0f)
        UiDraw.fillBox(ctx, tx, y + h * 0.66f, maxTextW, 4.2f, JelloNextPalette.rgba(JelloNextPalette.surfaceLowest(), 0.80f * alpha), radius = 2.1f)
        JelloNextPalette.drawSmokePill(ctx, tx, y + h * 0.66f, maxTextW * prog, 4.2f, 2.1f, JelloNextPalette.primary(), 0.95f * alpha, 0.52f)
    }

    private fun renderClassicPill(ctx: GuiGraphicsExtractor, centerX: Float, topY: Float, alpha: Float): FloatArray {
        val fps = mc.fps
        val ping = mc.player?.let { mc.connection?.getPlayerInfo(it.uuid)?.latency } ?: 0
        val segs = arrayOf("26.3", "$fps FPS", "${ping}ms")
        val artW = JelloNextPalette.measureText(JelloNextPalette.FontRole.ISLAND_ART, "Jello")
        var totalW = 30.0f + artW + 12.0f
        for (s in segs) {
            totalW += 10.0f + JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_SM, s)
        }
        totalW += 12.0f
        val h = 28.0f
        val x = centerX - totalW * 0.5f
        val y = topY + 4.0f

        JelloNextPalette.drawAcrylicPanel(
            ctx,
            x,
            y,
            totalW,
            h,
            h * 0.5f,
            JelloNextPalette.hudBgRgb,
            JelloNextPalette.hudBgAlpha * alpha,
            0.38f * alpha,
            useBlur = true,
        )

        BocchiVectorIcons.drawCharacterEmblem(
            ctx,
            x + 14.0f,
            y + h * 0.5f,
            15.0f,
            JelloNextAssetManager.resolveStandeeCharacter(),
            alpha,
        )
        var curX = x + 26.0f
        JelloNextPalette.drawText(
            ctx,
            JelloNextPalette.FontRole.ISLAND_ART,
            "Jello",
            curX,
            y + h * 0.5f - 0.5f,
            JelloNextPalette.rgba(JelloNextPalette.primary(), 0.98f * alpha),
            alignX = -1,
            alignY = 0,
        )
        curX += artW + 8.0f
        for (s in segs) {
            UiDraw.fillBox(ctx, curX, y + 8.0f, 1.0f, h - 16.0f, JelloNextPalette.rgba(JelloNextPalette.OUTLINE_VARIANT, 0.55f * alpha))
            curX += 6.0f
            val sw = JelloNextPalette.measureText(JelloNextPalette.FontRole.LABEL_SM, s)
            JelloNextPalette.drawText(
                ctx,
                JelloNextPalette.FontRole.LABEL_SM,
                s,
                curX,
                y + h * 0.5f,
                JelloNextPalette.rgba(JelloNextPalette.ON_SURFACE_VARIANT, 0.90f * alpha),
                alignX = -1,
                alignY = 0,
            )
            curX += sw + 6.0f
        }
        return floatArrayOf(x, y, totalW, h)
    }
}
