/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Ported from OpenHachimi AutoAnchor (`AutoAnchor` + `AutoAnchorVec3dBoxHelper`).
 */
@file:Suppress("TooManyFunctions", "MagicNumber", "ReturnCount", "LongMethod", "CyclomaticComplexMethod")

package net.ccbluex.liquidbounce.features.module.modules.hachimi

import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.client.interaction
import net.ccbluex.liquidbounce.utils.client.player
import net.ccbluex.liquidbounce.utils.client.world
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.item.Items
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.RespawnAnchorBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil

/**
 * OpenHachimi AutoAnchor (重生锚光环)
 *
 * Places, charges (`GLOWSTONE` when `CHARGE < 1`), and detonates Respawn Anchors outside the Nether
 * using explosion diameter `10f` ignoring the anchor position itself. Exposes [activePos] so
 * [ModuleSpeedMine] skips finishing the active anchor, supports `SpamPlace` + `DetectMining` (>60%),
 * and includes `Slider`/`Fade` box + 2D damage rendering.
 */
object ModuleAutoAnchor : ClientModule(
    name = "AutoAnchor",
    category = ModuleCategories.HACHIMI,
    aliases = listOf("重生锚光环"),
) {

    private data class AnchorCandidate(
        val pos: BlockPos,
        val target: LivingEntity,
        val targetDamage: Float,
        val selfDamage: Float,
        val score: Float,
        val alreadyPlaced: Boolean,
        val charge: Int,
    )

    private val enemyRange by float("EnemyRange", 10.0f, 2.0f, 16.0f)
    private val rotate by boolean("Rotate", false)
    private val airPlace by boolean("AirPlace", false)
    private val placeSwitch by enumChoice("PlaceSwitch", HachimiSwapAction.HOTBAR)
    private val explodeSwitch by enumChoice("ExplodeSwitch", HachimiSwapAction.HOTBAR)
    private val placeRange by float("PlaceRange", 4.5f, 1.0f, 6.0f)
    private val breakCrystal by boolean("BreakCrystal", true)
    private val breakRange by float("BreakRange", 3.0f, 1.0f, 6.0f).visibleWhen { breakCrystal }

    private val targetPlayers by boolean("Players", true)
    private val targetMonsters by boolean("Monsters", false)
    private val targetNeutrals by boolean("Neutrals", false)
    private val targetAnimals by boolean("Animals", false)

    private val place by boolean("Place", true)
    private val spamPlace by boolean("SpamPlace", true)
    private val detectMining by boolean("DetectMining", true)
    private val placeDelay by int("PlaceDelay", 18, 0, 500, "ms")
    private val minDamage by float("MinDamage", 4.0f, 0.5f, 20.0f)
    private val maxLocalDamage by float("MaxLocalDamage", 12.0f, 1.0f, 36.0f)
    private val damageRatio by float("DamageRatio", 1.2f, 0.0f, 5.0f)

    private val asynchronous by boolean("Asynchronous", true)
    private val safety by boolean("Safety", true)
    private val assumeBestArmor by boolean("AssumeBestArmor", false)
    private val blockDestruction by boolean("BlockDestruction", false)
    private val selfExtrapolate by boolean("SelfExtrapolate", false)
    private val ignoreNakeds by boolean("IgnoreNakeds", false)
    private val extrapolationTicks by int("ExtrapolationTicks", 0, 0, 10)

    private val renderStyle by enumChoice("Render", HachimiRenderStyle.FADE)
    private val boxMode by enumChoice("BoxMode", HachimiBoxMode.BOTH).visibleWhen { renderStyle != HachimiRenderStyle.OFF }
    private val sideColor by color("Side", Color4b(190, 90, 255, 70)).visibleWhen { renderStyle != HachimiRenderStyle.OFF }
    private val lineColor by color("Line", Color4b(215, 140, 255, 165)).visibleWhen { renderStyle != HachimiRenderStyle.OFF }
    private val shrink by boolean("Shrink", false).visibleWhen { renderStyle != HachimiRenderStyle.OFF }
    private val sliderSpeed by float("SliderSpeed", 0.5f, 0.05f, 1.0f).visibleWhen { renderStyle == HachimiRenderStyle.SLIDER }
    private val startFade by float("StartFade", 0.2f, 0.05f, 1.0f).visibleWhen { renderStyle == HachimiRenderStyle.SLIDER }
    private val fadeSpeed by float("FadeSpeed", 0.3f, 0.05f, 1.0f).visibleWhen { renderStyle == HachimiRenderStyle.SLIDER }
    private val fadeTime by int("Fade-Time", 250, 50, 1500, "ms").visibleWhen { renderStyle == HachimiRenderStyle.FADE }
    private val renderDamage by boolean("RenderDamage", false)

    private val calcRunning = AtomicBoolean(false)

    @Volatile
    private var bestCandidate: AnchorCandidate? = null

    /** Read by [ModuleSpeedMine] so packet mining won't break our own active respawn anchor. */
    @Volatile
    var activePos: BlockPos? = null
        private set

    @Volatile
    private var activeTargetDamage = 0f

    @Volatile
    private var activeTargetName: String? = null

    private var lastActionMs = 0L
    private var lastRenderNs = System.nanoTime()
    private val fadeEntries = CopyOnWriteArrayList<HachimiRender.FadeEntry>()
    private val sliderState = HachimiRender.SliderState()

    override val tag: String?
        get() {
            val name = activeTargetName ?: return null
            return if (activeTargetDamage > 0.05f) {
                "$name, ${String.format(Locale.US, "%.1f", activeTargetDamage)}"
            } else {
                name
            }
        }

    override fun onEnabled() {
        HachimiTracker.ensureInitialized()
        reset()
    }

    override fun onDisabled() {
        reset()
    }

    private fun reset() {
        bestCandidate = null
        activePos = null
        activeTargetDamage = 0f
        activeTargetName = null
        fadeEntries.clear()
        sliderState.reset()
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        reset()
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (!inGame) return@handler
        val level = world

        // Respawn anchors set spawn instead of exploding inside the Nether
        if (level.dimension() == Level.NETHER) {
            activePos = null
            activeTargetName = null
            return@handler
        }

        if (asynchronous) {
            if (calcRunning.compareAndSet(false, true)) {
                HachimiExecutor.submit {
                    try {
                        if (inGame) bestCandidate = runCalculation(level)
                    } finally {
                        calcRunning.set(false)
                    }
                }
            }
        } else {
            bestCandidate = runCalculation(level)
        }

        val cand = bestCandidate
        if (cand == null) {
            activePos = null
            activeTargetDamage = 0f
            activeTargetName = null
            return@handler
        }

        activePos = cand.pos
        activeTargetDamage = cand.targetDamage
        activeTargetName = cand.target.name.string

        val now = System.currentTimeMillis()
        if (now - lastActionMs < placeDelay) return@handler

        val state = level.getBlockState(cand.pos)
        val placeHotbar = HachimiInventory.isHotbarOnly(placeSwitch)
        val explodeHotbar = HachimiInventory.isHotbarOnly(explodeSwitch)
        val anchorSlot = HachimiInventory.findItem(Items.RESPAWN_ANCHOR, placeHotbar)
        val glowSlot = HachimiInventory.findItem(Items.GLOWSTONE, placeHotbar)
        val detonateSlot = HachimiInventory.findNonItem(Items.GLOWSTONE, explodeHotbar)

        // If already placed as Respawn Anchor -> charge or explode
        if (state.block == Blocks.RESPAWN_ANCHOR) {
            val charge = state.getValue(RespawnAnchorBlock.CHARGE)
            if (charge < 1) {
                if (glowSlot < 0) return@handler
                interactAnchor(level, cand.pos, glowSlot, placeSwitch)
                lastActionMs = now
                // In fast SpamPlace chains, we can immediately detonate right after charging
                if (spamPlace && detonateSlot >= 0) {
                    interactAnchor(level, cand.pos, detonateSlot, explodeSwitch)
                    recordFade(cand, now)
                    val enemyMiningHeavy = detectMining && HachimiTracker.getMiningProgress(cand.pos) > 0.60f
                    if (place && !enemyMiningHeavy && anchorSlot >= 0) {
                        HachimiBlock.placeBlock(
                            pos = cand.pos,
                            slot = anchorSlot,
                            swapAction = placeSwitch,
                            rotate = rotate,
                            airPlace = airPlace,
                            provider = this,
                        )
                    }
                }
            } else {
                if (detonateSlot < 0) return@handler
                interactAnchor(level, cand.pos, detonateSlot, explodeSwitch)
                lastActionMs = now
                recordFade(cand, now)
                // Re-place immediately when not being mined > 60%
                val enemyMiningHeavy = detectMining && HachimiTracker.getMiningProgress(cand.pos) > 0.60f
                if (place && spamPlace && !enemyMiningHeavy && anchorSlot >= 0) {
                    HachimiBlock.placeBlock(
                        pos = cand.pos,
                        slot = anchorSlot,
                        swapAction = placeSwitch,
                        rotate = rotate,
                        airPlace = airPlace,
                        provider = this,
                    )
                }
            }
            return@handler
        }

        // Otherwise place a fresh Respawn Anchor
        if (!place || anchorSlot < 0 || glowSlot < 0) return@handler
        if (detectMining && HachimiTracker.getMiningProgress(cand.pos) > 0.60f) return@handler

        if (breakCrystal) {
            clearBlockingCrystals(level, cand.pos)
        }
        if (HachimiBlock.isBlockedByAnyEntity(level, cand.pos)) return@handler

        if (HachimiBlock.placeBlock(
                pos = cand.pos,
                slot = anchorSlot,
                swapAction = placeSwitch,
                rotate = rotate,
                airPlace = airPlace,
                provider = this,
            )
        ) {
            lastActionMs = now
            recordFade(cand, now)
        }
    }

    private fun interactAnchor(level: ClientLevel, pos: BlockPos, slot: Int, action: HachimiSwapAction) {
        val hitVec = Vec3.atCenterOf(pos)
        val face = Direction.UP
        if (rotate) {
            val rot = HachimiRotation.compute(player.eyePosition, hitVec)
            HachimiRotation.sendPacketRot(rot)
            HachimiRotation.applyNormal(rot, this)
        }
        val wasSneaking = player.isShiftKeyDown
        if (wasSneaking) {
            HachimiBlock.sendSneakPacket(false)
        }
        val hit = BlockHitResult(hitVec, face, pos, false)
        HachimiInventory.withSlot(slot, action, silent = true) {
            interaction.startPrediction(level) { seq ->
                ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, seq)
            }
            HachimiBlock.swing(HachimiSwingMode.BOTH, InteractionHand.MAIN_HAND, punch = false)
        }
        if (wasSneaking) {
            HachimiBlock.sendSneakPacket(true)
        }
    }

    private fun clearBlockingCrystals(level: ClientLevel, pos: BlockPos) {
        val box = AABB(pos)
        val brSq = breakRange.toDouble() * breakRange.toDouble()
        for (e in level.entitiesForRendering()) {
            if (e is EndCrystal && e.isAlive && e.boundingBox.intersects(box) &&
                player.eyePosition.distanceToSqr(e.boundingBox.center) <= brSq
            ) {
                HachimiBlock.attackCrystal(e, rotate = rotate, provider = this)
                break
            }
        }
    }

    private fun recordFade(cand: AnchorCandidate, now: Long) {
        fadeEntries.removeIf { it.pos == cand.pos }
        fadeEntries.add(HachimiRender.FadeEntry(cand.pos, now, cand.targetDamage, cand.selfDamage))
    }

    private fun runCalculation(level: ClientLevel): AnchorCandidate? {
        val self = player
        val eye = self.eyePosition
        val selfHp = HachimiDamage.totalHealth(self)
        val selfBox = if (selfExtrapolate) HachimiDamage.extrapolateBox(self, extrapolationTicks, level) else self.boundingBox

        val targets = ArrayList<Pair<LivingEntity, AABB>>()
        for (e in level.entitiesForRendering()) {
            if (!HachimiDamage.isValidTarget(
                    e, self, enemyRange.toDouble(),
                    targetPlayers, targetMonsters, targetNeutrals, targetAnimals,
                    shulkers = false, ignoreNakeds = ignoreNakeds,
                )
            ) {
                continue
            }
            val le = e as LivingEntity
            targets.add(le to HachimiDamage.extrapolateBox(le, extrapolationTicks, level))
        }
        if (targets.isEmpty()) return null

        val rInt = ceil(placeRange.toDouble()).toInt()
        val prSq = placeRange.toDouble() * placeRange.toDouble()
        val pBlock = self.blockPosition()
        val cursor = BlockPos.MutableBlockPos()
        var best: AnchorCandidate? = null

        for (dx in -rInt..rInt) {
            for (dy in -rInt..rInt) {
                for (dz in -rInt..rInt) {
                    cursor.set(pBlock.x + dx, pBlock.y + dy, pBlock.z + dz)
                    if (!level.isInWorldBounds(cursor)) continue
                    val center = Vec3.atCenterOf(cursor)
                    if (eye.distanceToSqr(center) > prSq) continue

                    val st = level.getBlockState(cursor)
                    val isAnchor = st.block == Blocks.RESPAWN_ANCHOR
                    if (!isAnchor) {
                        if (!place) continue
                        if (!HachimiBlock.isReplaceable(level, cursor)) continue
                        if (HachimiBlock.findPlaceHit(level, cursor, airPlace) == null) continue
                        if (HachimiBlock.isBlockedByAnyEntity(level, cursor, ignoreCrystals = breakCrystal)) continue
                    }

                    val imm = cursor.immutable()
                    if (detectMining && !isAnchor && HachimiTracker.getMiningProgress(imm) > 0.60f) continue

                    val sDmg = HachimiDamage.anchorDamage(level, imm, self, selfBox, assumeBestArmor, blockDestruction)
                    if (sDmg > maxLocalDamage) continue
                    if (safety && sDmg >= selfHp - 0.5f) continue

                    val charge = if (isAnchor) st.getValue(RespawnAnchorBlock.CHARGE) else 0
                    for ((target, tBox) in targets) {
                        if (tBox.center.distanceToSqr(center) > 100.0) continue
                        val tDmg = HachimiDamage.anchorDamage(level, imm, target, tBox, assumeBestArmor, blockDestruction)
                        if (tDmg < minDamage) continue
                        if (damageRatio > 0f && sDmg > 0.5f && tDmg / sDmg < damageRatio) continue

                        val bonus = (if (isAnchor) 2.0f else 0f) + (if (charge > 0) 2.5f else 0f)
                        val score = tDmg - sDmg * 0.5f + bonus
                        if (best == null || score > best.score) {
                            best = AnchorCandidate(imm, target, tDmg, sDmg, score, isAnchor, charge)
                        }
                    }
                }
            }
        }
        return best
    }

    @Suppress("unused")
    private val worldRenderHandler = handler<WorldRenderEvent> { event ->
        if (!inGame || renderStyle == HachimiRenderStyle.OFF) return@handler
        val nowNs = System.nanoTime()
        val dtSec = ((nowNs - lastRenderNs) * 1e-9f).coerceIn(0.001f, 0.1f)
        lastRenderNs = nowNs

        when (renderStyle) {
            HachimiRenderStyle.SLIDER -> {
                val box = sliderState.update(activePos, sliderSpeed, startFade, fadeSpeed, dtSec) ?: return@handler
                val finalBox = if (shrink) HachimiRender.scaleBoxFromCenter(box, sliderState.alpha.toDouble()) else box
                HachimiRender.drawStyledBox(event, finalBox, boxMode, sideColor, lineColor, sliderState.alpha)
            }

            HachimiRenderStyle.FADE -> {
                val now = System.currentTimeMillis()
                val dur = fadeTime.coerceAtLeast(50).toFloat()
                val cur = activePos
                if (cur != null && fadeEntries.none { it.pos == cur && now - it.createdMs < 80L }) {
                    HachimiRender.drawStyledBox(event, AABB(cur), boxMode, sideColor, lineColor, 1f)
                }
                val iter = fadeEntries.iterator()
                while (iter.hasNext()) {
                    val e = iter.next()
                    val age = now - e.createdMs
                    if (age >= dur) {
                        fadeEntries.remove(e)
                        continue
                    }
                    val a = 1f - age / dur
                    val base = AABB(e.pos)
                    val finalBox = if (shrink) HachimiRender.scaleBoxFromCenter(base, a.toDouble()) else base
                    HachimiRender.drawStyledBox(event, finalBox, boxMode, sideColor, lineColor, a)
                }
            }

            HachimiRenderStyle.OFF -> Unit
        }
    }

    @Suppress("unused")
    private val overlayRenderHandler = handler<OverlayRenderEvent> { event ->
        if (!inGame || !renderDamage) return@handler
        val pos = activePos ?: return@handler
        if (activeTargetDamage <= 0.05f) return@handler
        HachimiRender.drawWorldText(event, Vec3.atCenterOf(pos), listOf(String.format(Locale.US, "%.1f", activeTargetDamage)))
    }
}
