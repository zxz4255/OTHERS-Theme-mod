/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Ported from OpenHachimi PistonCrystal.
 */
@file:Suppress("TooManyFunctions", "MagicNumber", "ReturnCount", "LongMethod", "CyclomaticComplexMethod")

package net.ccbluex.liquidbounce.features.module.modules.hachimi

import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.client.interaction
import net.ccbluex.liquidbounce.utils.client.network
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
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DirectionalBlock
import net.minecraft.world.level.block.piston.PistonBaseBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import java.util.concurrent.atomic.AtomicBoolean

/**
 * OpenHachimi PistonCrystal (活塞水晶)
 *
 * Scans cardinal offsets (`y ∈ {0, 1}`, `side ∈ {0, -1, 1}`, `dist ∈ {1, 2, 3}`, skipping `dist == 1 && side == 0`),
 * places a piston oriented toward the crystal (`E=-90, W=90, N=180, S=0, pitch=5`), spawns an End Crystal,
 * powers the piston with a Redstone Block, and detonates the pushed crystal after `AttackWait` ticks.
 */
object ModulePistonCrystal : ClientModule(
    name = "PistonCrystal",
    category = ModuleCategories.HACHIMI,
    aliases = listOf("活塞水晶"),
) {

    private data class Setup(
        val target: LivingEntity,
        val crystalBase: BlockPos,
        val crystalAir: BlockPos,
        val pistonPos: BlockPos,
        val redstonePos: BlockPos,
        val pushDir: Direction,
        val damage: Float,
        val selfDamage: Float,
    )

    private val asynchronous by boolean("Asynchronous", true)
    private val minDamage by float("MinDamage", 7.0f, 1.0f, 20.0f)
    private val maxLocalDamage by float("MaxLocalDamage", 12.0f, 1.0f, 36.0f)
    private val delay by int("Delay", 2, 0, 20)
    private val attackWait by int("AttackWait", 2, 0, 20)
    private val protocol112 by boolean("1.12", false)
    private val targetRange by float("TargetRange", 6.0f, 1.0f, 12.0f)
    private val sort by enumChoice("Sort", HachimiTargetSort.CLOSEST_ANGLE)
    private val inAirTarget by boolean("InAirTarget", true)
    private val rotate by boolean("Rotate", true)
    private val grimDesync by boolean("GrimDesync", false)
    private val breakCrystal by boolean("BreakCrystal", false)
    private val placeRange by float("PlaceRange", 4.5f, 1.0f, 6.0f)
    private val breakRange by float("BreakRange", 3.0f, 1.0f, 6.0f)
    private val swapAction by enumChoice("SwapAction", HachimiSwapAction.HOTBAR)
    private val airPlace by boolean("AirPlace", false)
    private val safety by boolean("Safety", true)
    private val blockDestruction by boolean("BlockDestruction", false)
    private val selfExtrapolate by boolean("SelfExtrapolate", false)
    private val assumeBestArmor by boolean("AssumeBestArmor", false)
    private val ignoreNakeds by boolean("IgnoreNakeds", false)
    private val extrapolationTicks by int("ExtrapolationTicks", 0, 0, 10)

    private val render by boolean("Render", true)
    private val boxMode by enumChoice("BoxMode", HachimiBoxMode.BOTH).visibleWhen { render }
    private val pistonColor by color("PistonColor", Color4b(255, 190, 60, 75)).visibleWhen { render }
    private val crystalColor by color("CrystalColor", Color4b(220, 70, 255, 75)).visibleWhen { render }
    private val redstoneColor by color("RedstoneColor", Color4b(255, 50, 50, 75)).visibleWhen { render }

    private val calcRunning = AtomicBoolean(false)

    @Volatile
    private var bestSetup: Setup? = null

    private var stage = 0 // 0=piston, 1=crystal, 2=redstone, 3=wait & break
    private var delayCounter = 0
    private var waitCounter = 0
    private var activeSetup: Setup? = null

    override fun onEnabled() {
        HachimiTracker.ensureInitialized()
        reset()
    }

    override fun onDisabled() {
        reset()
    }

    private fun reset() {
        bestSetup = null
        activeSetup = null
        stage = 0
        delayCounter = 0
        waitCounter = 0
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        reset()
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (!inGame) return@handler
        val level = world

        if (asynchronous) {
            if (calcRunning.compareAndSet(false, true)) {
                HachimiExecutor.submit {
                    try {
                        if (inGame) bestSetup = findBestSetup(level)
                    } finally {
                        calcRunning.set(false)
                    }
                }
            }
        } else {
            bestSetup = findBestSetup(level)
        }

        // Wait & attack pushed crystal stage
        if (stage == 3) {
            val s = activeSetup
            if (s == null) {
                stage = 0
                return@handler
            }
            if (waitCounter > 0) {
                waitCounter--
                return@handler
            }
            val pushedPos = s.crystalAir.relative(s.pushDir)
            val crystal = findCrystalNear(level, pushedPos) ?: findCrystalNear(level, s.crystalAir)
            if (crystal != null && player.eyePosition.distanceToSqr(crystal.boundingBox.center) <= breakRange * breakRange) {
                HachimiBlock.attackCrystal(crystal, rotate = rotate, grimRotate = grimDesync, provider = this)
            }
            stage = 0
            activeSetup = null
            delayCounter = delay
            return@handler
        }

        if (delayCounter > 0) {
            delayCounter--
            return@handler
        }

        val setup = activeSetup?.takeIf { isSetupStillValid(level, it) } ?: bestSetup ?: return@handler
        activeSetup = setup

        val hotbarOnly = HachimiInventory.isHotbarOnly(swapAction)
        val pistonSlot = findPistonSlot(hotbarOnly)
        val redstoneSlot = HachimiInventory.findItem(Items.REDSTONE_BLOCK, hotbarOnly)
        val crystalHand = HachimiInventory.holdingItem(Items.END_CRYSTAL)
        val crystalSlot = if (crystalHand != null) player.inventory.getSelectedSlot() else HachimiInventory.findItem(Items.END_CRYSTAL, hotbarOnly)

        // Stage 0: Place piston (or skip if already placed facing pushDir)
        if (stage == 0) {
            val pState = level.getBlockState(setup.pistonPos)
            if (pState.block is PistonBaseBlock && pState.getValue(DirectionalBlock.FACING) == setup.pushDir) {
                stage = 1
            } else {
                if (pistonSlot < 0) return@handler
                if (breakCrystal) clearBlockingCrystals(level, setup.pistonPos)
                if (HachimiBlock.isBlockedByAnyEntity(level, setup.pistonPos)) {
                    reset()
                    return@handler
                }
                // OpenHachimi piston orientation: player looks opposite of piston pushDir so piston faces target!
                val pistonYaw = pistonFacingYaw(setup.pushDir)
                val rot = Rotation(pistonYaw, 5f)
                if (HachimiBlock.placeBlock(
                        pos = setup.pistonPos,
                        slot = pistonSlot,
                        swapAction = swapAction,
                        rotate = true,
                        airPlace = airPlace,
                        grimRotate = grimDesync,
                        provider = this,
                        overrideRotation = rot,
                    )
                ) {
                    stage = 1
                    delayCounter = delay
                }
                return@handler
            }
        }

        // Stage 1: Place End Crystal on crystalBase
        if (stage == 1) {
            if (findCrystalNear(level, setup.crystalAir) != null) {
                stage = 2
            } else {
                if (crystalSlot < 0) return@handler
                val baseSt = level.getBlockState(setup.crystalBase)
                if (baseSt.block != Blocks.OBSIDIAN && baseSt.block != Blocks.BEDROCK) {
                    val obby = HachimiInventory.findItem(Items.OBSIDIAN, hotbarOnly)
                    if (obby >= 0 && HachimiBlock.isReplaceable(level, setup.crystalBase)) {
                        HachimiBlock.placeBlock(setup.crystalBase, obby, swapAction, rotate, airPlace, grimRotate = grimDesync, provider = this)
                        delayCounter = delay
                    } else {
                        reset()
                    }
                    return@handler
                }
                val hitVec = Vec3(setup.crystalBase.x + 0.5, setup.crystalBase.y + 1.0, setup.crystalBase.z + 0.5)
                if (rotate) {
                    val rot = HachimiRotation.compute(player.eyePosition, hitVec)
                    if (grimDesync) HachimiRotation.sendGrimFull(rot) else {
                        HachimiRotation.sendPacketRot(rot)
                        HachimiRotation.applyNormal(rot, this)
                    }
                }
                val hand = crystalHand ?: InteractionHand.MAIN_HAND
                val hit = BlockHitResult(hitVec, Direction.UP, setup.crystalBase, false)
                val doUse = {
                    interaction.startPrediction(level) { seq ->
                        ServerboundUseItemOnPacket(hand, hit, seq)
                    }
                    HachimiBlock.swing(HachimiSwingMode.BOTH, hand, punch = false)
                }
                if (hand == InteractionHand.OFF_HAND) {
                    doUse()
                } else {
                    HachimiInventory.withSlot(crystalSlot, swapAction, silent = true) { doUse() }
                }
                if (rotate && grimDesync) HachimiRotation.restoreGrim()
                stage = 2
                delayCounter = delay
                return@handler
            }
        }

        // Stage 2: Place Redstone Block to activate piston
        if (stage == 2) {
            if (level.getBlockState(setup.redstonePos).block == Blocks.REDSTONE_BLOCK) {
                stage = 3
                waitCounter = attackWait
                return@handler
            }
            if (redstoneSlot < 0) return@handler
            if (breakCrystal) clearBlockingCrystals(level, setup.redstonePos)
            if (HachimiBlock.placeBlock(
                    pos = setup.redstonePos,
                    slot = redstoneSlot,
                    swapAction = swapAction,
                    rotate = rotate,
                    airPlace = airPlace,
                    grimRotate = grimDesync,
                    provider = this,
                )
            ) {
                stage = 3
                waitCounter = attackWait
            } else {
                reset()
            }
        }
    }

    /** Exact OpenHachimi yaw mapping: E=-90, W=90, N=180, S=0 (facing opposite piston head push). */
    private fun pistonFacingYaw(pushDir: Direction): Float = when (pushDir.opposite) {
        Direction.EAST -> -90f
        Direction.WEST -> 90f
        Direction.NORTH -> 180f
        Direction.SOUTH -> 0f
        else -> 0f
    }

    private fun findPistonSlot(hotbarOnly: Boolean): Int {
        val p = HachimiInventory.findItem(Items.PISTON, hotbarOnly)
        if (p >= 0) return p
        return HachimiInventory.findItem(Items.STICKY_PISTON, hotbarOnly)
    }

    private fun findCrystalNear(level: ClientLevel, pos: BlockPos): EndCrystal? {
        val box = AABB(pos).inflate(0.4)
        for (e in level.entitiesForRendering()) {
            if (e is EndCrystal && e.isAlive && e.boundingBox.intersects(box)) return e
        }
        return null
    }

    private fun clearBlockingCrystals(level: ClientLevel, pos: BlockPos) {
        val box = AABB(pos)
        val brSq = breakRange.toDouble() * breakRange.toDouble()
        for (e in level.entitiesForRendering()) {
            if (e is EndCrystal && e.isAlive && e.boundingBox.intersects(box) &&
                player.eyePosition.distanceToSqr(e.boundingBox.center) <= brSq
            ) {
                HachimiBlock.attackCrystal(e, rotate = rotate, grimRotate = grimDesync, provider = this)
                break
            }
        }
    }

    private fun isSetupStillValid(level: ClientLevel, s: Setup): Boolean {
        if (!s.target.isAlive) return false
        val eye = player.eyePosition
        val prSq = placeRange.toDouble() * placeRange.toDouble()
        if (eye.distanceToSqr(Vec3.atCenterOf(s.pistonPos)) > prSq) return false
        if (eye.distanceToSqr(Vec3.atCenterOf(s.crystalBase)) > prSq) return false
        if (eye.distanceToSqr(Vec3.atCenterOf(s.redstonePos)) > prSq) return false
        return true
    }

    private fun findBestSetup(level: ClientLevel): Setup? {
        val self = player
        val eye = self.eyePosition
        val prSq = placeRange.toDouble() * placeRange.toDouble()
        val selfHp = HachimiDamage.totalHealth(self)
        val selfBox = if (selfExtrapolate) HachimiDamage.extrapolateBox(self, extrapolationTicks, level) else self.boundingBox

        val rawTargets = ArrayList<LivingEntity>()
        for (e in level.entitiesForRendering()) {
            if (!HachimiDamage.isValidTarget(
                    e, self, targetRange.toDouble(),
                    players = true, monsters = false, neutrals = false, animals = false, ignoreNakeds = ignoreNakeds,
                )
            ) {
                continue
            }
            val le = e as LivingEntity
            if (!inAirTarget && !le.onGround()) continue
            rawTargets.add(le)
        }
        if (rawTargets.isEmpty()) return null
        val targets = HachimiDamage.sortTargets(rawTargets, self, sort)

        val sideOffsets = intArrayOf(0, -1, 1)
        val distances = intArrayOf(1, 2, 3)
        var best: Setup? = null

        for (target in targets) {
            val tBox = HachimiDamage.extrapolateBox(target, extrapolationTicks, level)
            val baseFoot = target.blockPosition()

            // Scan OpenHachimi pattern: 4 cardinals × y∈{0,1} × side∈{0,-1,1} × dist∈{1,2,3} (skip dist=1,side=0)
            for (yOff in 0..1) {
                for (dir in HachimiBlock.CARDINALS) {
                    val pushDir = dir.opposite // pushes back toward target
                    val right = dir.clockWise
                    for (side in sideOffsets) {
                        for (dist in distances) {
                            if (dist == 1 && side == 0) continue

                            val crystalAir = baseFoot.offset(
                                dir.stepX * dist + right.stepX * side,
                                yOff + 1,
                                dir.stepZ * dist + right.stepZ * side,
                            )
                            val crystalBase = crystalAir.below()
                            val pistonPos = crystalAir.relative(dir) // behind crystal relative to target
                            val pushedAir = crystalAir.relative(pushDir)

                            if (!level.isInWorldBounds(pistonPos) || !level.isInWorldBounds(crystalBase)) continue
                            if (eye.distanceToSqr(Vec3.atCenterOf(pistonPos)) > prSq) continue
                            if (eye.distanceToSqr(Vec3.atCenterOf(crystalBase)) > prSq) continue

                            // Crystal base must be obsidian or bedrock (or replaceable with obby)
                            val baseSt = level.getBlockState(crystalBase)
                            if (baseSt.block != Blocks.OBSIDIAN && baseSt.block != Blocks.BEDROCK) continue

                            // Crystal air & pushed air must be free
                            if (!level.getBlockState(crystalAir).isAir) continue
                            if (protocol112 && !level.getBlockState(crystalAir.above()).isAir) continue
                            if (!level.getBlockState(pushedAir).isAir) continue

                            // Piston position must be replaceable or already a piston facing pushDir
                            val pSt = level.getBlockState(pistonPos)
                            val pistonOk = (pSt.block is PistonBaseBlock && pSt.getValue(DirectionalBlock.FACING) == pushDir) ||
                                (HachimiBlock.isReplaceable(level, pistonPos) &&
                                    !HachimiBlock.isBlockedByAnyEntity(level, pistonPos, ignoreCrystals = breakCrystal) &&
                                    HachimiBlock.findPlaceHit(level, pistonPos, airPlace) != null)
                            if (!pistonOk) continue

                            // Find valid adjacent redstone block slot (not in front of piston head!)
                            val redstonePos = findRedstonePos(level, pistonPos, pushDir, crystalAir, eye, prSq) ?: continue

                            // Damage evaluated at pushed crystal center
                            val explodeVec = Vec3(pushedAir.x + 0.5, pushedAir.y.toDouble(), pushedAir.z + 0.5)
                            val tDmg = HachimiDamage.crystalDamage(level, explodeVec, target, tBox, assumeBestArmor, blockDestruction)
                            if (tDmg < minDamage) continue
                            val sDmg = HachimiDamage.crystalDamage(level, explodeVec, self, selfBox, assumeBestArmor, blockDestruction)
                            if (sDmg > maxLocalDamage) continue
                            if (safety && sDmg >= selfHp - 0.5f) continue

                            if (best == null || tDmg - sDmg * 0.5f > best.damage - best.selfDamage * 0.5f) {
                                best = Setup(target, crystalBase, crystalAir, pistonPos, redstonePos, pushDir, tDmg, sDmg)
                            }
                        }
                    }
                }
            }
            if (best != null) break
        }
        return best
    }

    private fun findRedstonePos(
        level: ClientLevel,
        pistonPos: BlockPos,
        pushDir: Direction,
        crystalAir: BlockPos,
        eye: Vec3,
        prSq: Double,
    ): BlockPos? {
        for (d in Direction.entries) {
            if (d == pushDir) continue
            val cand = pistonPos.relative(d)
            if (cand == crystalAir) continue
            if (!level.isInWorldBounds(cand)) continue
            if (eye.distanceToSqr(Vec3.atCenterOf(cand)) > prSq) continue
            val st = level.getBlockState(cand)
            if (st.block == Blocks.REDSTONE_BLOCK) return cand
            if (HachimiBlock.isReplaceable(level, cand) &&
                !HachimiBlock.isBlockedByAnyEntity(level, cand, ignoreCrystals = breakCrystal) &&
                (HachimiBlock.findPlaceHit(level, cand, airPlace) != null || d != Direction.DOWN)
            ) {
                return cand
            }
        }
        return null
    }

    @Suppress("unused")
    private val renderHandler = handler<WorldRenderEvent> { event ->
        if (!render || !inGame) return@handler
        val s = activeSetup ?: bestSetup ?: return@handler
        HachimiRender.drawStyledBox(event, AABB(s.pistonPos), boxMode, pistonColor, pistonColor.alpha(200))
        HachimiRender.drawStyledBox(event, AABB(s.crystalBase), boxMode, crystalColor, crystalColor.alpha(200))
        HachimiRender.drawStyledBox(event, AABB(s.redstonePos), boxMode, redstoneColor, redstoneColor.alpha(200))
    }
}
