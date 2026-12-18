/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Ported from OpenHachimi Surround & SelfTrap.
 */
@file:Suppress("TooManyFunctions", "MagicNumber", "ReturnCount", "LongMethod", "CyclomaticComplexMethod")

package net.ccbluex.liquidbounce.features.module.modules.hachimi

import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.client.player
import net.ccbluex.liquidbounce.utils.client.world
import net.ccbluex.liquidbounce.utils.collection.blockSortedSetOf
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.network.protocol.game.ClientboundExplodePacket
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.floor

/**
 * Shared OpenHachimi surround / self-trap implementation used by [ModuleHachimiSurround]
 * and [ModuleSelfTrap].
 */
abstract class HachimiTrapModule(
    name: String,
    aliases: List<String>,
    defaultCenter: HachimiCenterMode,
    defaultMulti: Boolean,
    private val hasTrapOptions: Boolean,
) : ClientModule(
    name = name,
    category = ModuleCategories.HACHIMI,
    aliases = aliases,
) {

    protected val timing by enumChoice("Timing", HachimiTimingMode.VANILLA)
    protected val explosions by boolean("Explosions", true).visibleWhen { timing == HachimiTimingMode.SEQUENTIAL }
    protected val spawn by boolean("Spawn", true).visibleWhen { timing == HachimiTimingMode.SEQUENTIAL }
    protected val broke by boolean("Broke", true).visibleWhen { timing == HachimiTimingMode.SEQUENTIAL }

    protected val surround by boolean("Surround", true)
    protected val standHead by boolean("StandHead", false)
    protected val crawlHead by boolean("CrawlHead", false)
    protected val mineDownward by boolean("MineDownward", false)

    // SelfTrap-only extras (hidden cleanly on HachimiSurround)
    protected val trap by boolean("Trap", false).visibleWhen { hasTrapOptions }
    protected val trapExtend by boolean("TrapExtend", false).visibleWhen { hasTrapOptions && trap }

    protected val allowedBlocks by blocks(
        "Blocks",
        blockSortedSetOf(Blocks.OBSIDIAN, Blocks.ENDER_CHEST),
    )
    protected val delay by int("Delay", 2, 0, 10)
    protected val bpt by int("BPT", 1, 1, 10)
    protected val swapAction by enumChoice("SwapAction", HachimiSwapAction.HOTBAR)
    protected val center by enumChoice("Center", defaultCenter)
    protected val rotate by boolean("Rotate", true)
    protected val placeRange by float("PlaceRange", 4.5f, 1.0f, 6.0f)

    protected val protect by boolean("Protect", true)
    protected val breakCrystal by boolean("BreakCrystal", true)
    protected val breakRange by float("BreakRange", 3.0f, 1.0f, 6.0f).visibleWhen { protect || breakCrystal }
    protected val assumeBreak by boolean("AssumeBreak", true).visibleWhen { breakCrystal }
    protected val breakTime by float("BreakTime", 0.7f, 0.05f, 2.0f, "s").visibleWhen { protect || breakCrystal }

    protected val airPlace by boolean("AirPlace", false)
    protected val support by int("Support", 2, 0, 5)
    protected val calcDelay by int("CalcDelay", 3, 0, 10)
    protected val multi by boolean("Multi", defaultMulti)
    protected val extend by enumChoice("Extend", HachimiExtendMode.DISABLE)

    protected val groundOnly by boolean("GroundOnly", false)
    protected val pauseOnFlying by boolean("PauseOnFlying", false)
    protected val pauseInFluid by boolean("PauseInFluid", false)
    protected val disableOnYDiff by boolean("DisableOnYDiff", false)
    protected val disableOnJump by boolean("DisableOnJump", true)
    protected val disableOnDeath by boolean("DisableOnDeath", true)
    protected val multitask by boolean("Multitask", true)

    protected val render by boolean("Render", true)
    protected val boxMode by enumChoice("BoxMode", HachimiBoxMode.BOTH).visibleWhen { render }
    protected val sideColor by color("SideColor", Color4b(90, 170, 255, 65)).visibleWhen { render }
    protected val lineColor by color("LineColor", Color4b(90, 170, 255, 160)).visibleWhen { render }
    protected val fadeTime by int("FadeTime", 350, 50, 1500, "ms").visibleWhen { render }

    private var startY = Double.NaN
    private var tickDelayCounter = 0
    private var calcDelayCounter = 0
    private var lastBreakMs = 0L
    private var cachedTargets: List<BlockPos> = emptyList()
    private val placedFades = CopyOnWriteArrayList<HachimiRender.FadeEntry>()
    private val pendingBrokenCrystalIds = HashSet<Int>()

    protected open fun shouldYield(): Boolean = false

    override fun onEnabled() {
        HachimiTracker.ensureInitialized()
        tickDelayCounter = 0
        calcDelayCounter = 0
        lastBreakMs = 0L
        cachedTargets = emptyList()
        placedFades.clear()
        pendingBrokenCrystalIds.clear()
        if (inGame) {
            startY = player.y
            if (center == HachimiCenterMode.ON_ACTIVATE || center == HachimiCenterMode.ALWAYS) {
                HachimiRotation.centerPlayer()
            }
        }
    }

    override fun onDisabled() {
        cachedTargets = emptyList()
        pendingBrokenCrystalIds.clear()
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        cachedTargets = emptyList()
        placedFades.clear()
        pendingBrokenCrystalIds.clear()
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (!inGame || event.origin != TransferOrigin.INCOMING) return@handler
        if (shouldYield()) return@handler

        when (val pkt = event.packet) {
            is ClientboundPlayerCombatKillPacket -> {
                if (disableOnDeath && pkt.playerId == player.id) {
                    enabled = false
                }
            }

            is ClientboundExplodePacket -> {
                if (timing == HachimiTimingMode.SEQUENTIAL && explosions) {
                    runPlacementPass(world, forceRecalc = true)
                }
            }

            is ClientboundAddEntityPacket -> {
                if (timing == HachimiTimingMode.SEQUENTIAL && spawn && pkt.type == EntityTypes.END_CRYSTAL) {
                    val pos = Vec3(pkt.x, pkt.y, pkt.z)
                    if (player.distanceToSqr(pos) <= (placeRange + 2.0) * (placeRange + 2.0)) {
                        runPlacementPass(world, forceRecalc = true)
                    }
                }
            }

            is ClientboundBlockUpdatePacket -> {
                if (timing == HachimiTimingMode.SEQUENTIAL && broke && pkt.blockState.isAir) {
                    if (cachedTargets.contains(pkt.pos)) {
                        runPlacementPass(world, forceRecalc = true)
                    }
                }
            }

            is ClientboundSectionBlocksUpdatePacket -> {
                if (timing == HachimiTimingMode.SEQUENTIAL && broke) {
                    var hit = false
                    pkt.runUpdates { p, st ->
                        if (st.isAir && cachedTargets.contains(p)) hit = true
                    }
                    if (hit) runPlacementPass(world, forceRecalc = true)
                }
            }
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (!inGame) return@handler
        if (disableOnDeath && !player.isAlive) {
            enabled = false
            return@handler
        }
        if (disableOnJump && (player.input.keyPresses.jump || (!player.onGround() && player.y - startY > 0.4))) {
            enabled = false
            return@handler
        }
        if (disableOnYDiff && !startY.isNaN() && abs(player.y - startY) > 0.35) {
            enabled = false
            return@handler
        }
        if (shouldYield()) return@handler
        if (groundOnly && !player.onGround()) return@handler
        if (pauseOnFlying && player.abilities.flying) return@handler
        if (pauseInFluid && (player.isInWater || player.isInLava)) return@handler
        if (!multitask && player.isUsingItem) return@handler

        if (center == HachimiCenterMode.ALWAYS && player.onGround()) {
            HachimiRotation.centerPlayer()
        }

        if (tickDelayCounter > 0) {
            tickDelayCounter--
            return@handler
        }

        val forceCalc = calcDelayCounter <= 0
        if (forceCalc) calcDelayCounter = calcDelay else calcDelayCounter--

        val placed = runPlacementPass(world, forceRecalc = forceCalc)
        if (placed > 0) {
            tickDelayCounter = delay
        }
    }

    private fun runPlacementPass(level: ClientLevel, forceRecalc: Boolean): Int {
        val blockSlot = HachimiInventory.findBlock(allowedBlocks, HachimiInventory.isHotbarOnly(swapAction))
        if (blockSlot < 0) return 0

        if (forceRecalc || cachedTargets.isEmpty()) {
            cachedTargets = computeTargetPositions(level)
        }
        if (cachedTargets.isEmpty()) return 0

        // Optional crystal protection around surround blocks
        if (protect) {
            protectAgainstCrystals(level, cachedTargets)
        }

        // Order: floor -> sides/head -> BFS support -> direct placement
        val ordered = LinkedHashSet<BlockPos>()
        val feetY = floor(player.y).toInt()
        for (p in cachedTargets) {
            if (p.y < feetY && HachimiBlock.isReplaceable(level, p)) ordered.add(p)
        }
        for (p in cachedTargets) {
            if (p.y >= feetY && HachimiBlock.isReplaceable(level, p)) ordered.add(p)
        }
        if (ordered.isEmpty()) return 0

        val eye = player.eyePosition
        val rangeSq = placeRange.toDouble() * placeRange.toDouble()
        var placedCount = 0
        pendingBrokenCrystalIds.clear()

        for (target in ordered) {
            if (placedCount >= bpt) break
            if (!HachimiBlock.isReplaceable(level, target)) continue
            if (eye.distanceToSqr(Vec3.atCenterOf(target)) > rangeSq) continue

            // Check blocking crystals
            val blockingCrystals = findBlockingCrystals(level, target)
            if (blockingCrystals.isNotEmpty()) {
                if (!breakCrystal) continue
                val brokeAny = tryBreakCrystals(level, blockingCrystals)
                if (!assumeBreak && !brokeAny) continue
            }

            if (HachimiBlock.isBlockedByAnyEntity(level, target, ignoreCrystals = assumeBreak && breakCrystal)) {
                continue
            }

            val chain = HachimiBlock.findSupportChain(level, target, support, placeRange.toDouble(), airPlace)
            if (chain.isEmpty()) continue

            for (stepPos in chain) {
                if (placedCount >= bpt) break
                if (!HachimiBlock.isReplaceable(level, stepPos)) continue
                if (HachimiBlock.isBlockedByAnyEntity(level, stepPos, ignoreCrystals = assumeBreak && breakCrystal)) {
                    continue
                }
                val slotNow = HachimiInventory.findBlock(allowedBlocks, HachimiInventory.isHotbarOnly(swapAction))
                if (slotNow < 0) return placedCount
                if (HachimiBlock.placeBlock(
                        pos = stepPos,
                        slot = slotNow,
                        swapAction = swapAction,
                        rotate = rotate,
                        airPlace = airPlace,
                        provider = this,
                    )
                ) {
                    placedCount++
                    placedFades.add(HachimiRender.FadeEntry(stepPos.immutable(), System.currentTimeMillis()))
                }
            }
        }

        // Re-check downward mine protection
        if (mineDownward && ModuleSpeedMine.running) {
            val downPos = player.blockPosition().below()
            val st = level.getBlockState(downPos)
            if (!st.isAir && HachimiTracker.isEnemyMining(downPos)) {
                for (dir in HachimiBlock.CARDINALS) {
                    val sideDown = downPos.relative(dir)
                    if (placedCount >= bpt) break
                    if (HachimiBlock.isReplaceable(level, sideDown)) {
                        val slotNow = HachimiInventory.findBlock(allowedBlocks, HachimiInventory.isHotbarOnly(swapAction))
                        if (slotNow >= 0 && HachimiBlock.placeBlock(sideDown, slotNow, swapAction, rotate, airPlace, provider = this)) {
                            placedCount++
                            placedFades.add(HachimiRender.FadeEntry(sideDown.immutable(), System.currentTimeMillis()))
                        }
                    }
                }
            }
        }

        return placedCount
    }

    private fun computeTargetPositions(level: ClientLevel): List<BlockPos> {
        val result = LinkedHashSet<BlockPos>()
        val feetY = floor(player.y).toInt()
        // OpenHachimi footprint: AABB(x ± 0.3, y .. y + 0.4, z ± 0.3)
        val fp = AABB(player.x - 0.3, player.y, player.z - 0.3, player.x + 0.3, player.y + 0.4, player.z + 0.3)
        val footBlocks = LinkedHashSet<BlockPos>()
        if (multi) {
            val minX = floor(fp.minX).toInt()
            val maxX = floor(fp.maxX).toInt()
            val minZ = floor(fp.minZ).toInt()
            val maxZ = floor(fp.maxZ).toInt()
            for (x in minX..maxX) {
                for (z in minZ..maxZ) {
                    footBlocks.add(BlockPos(x, feetY, z))
                }
            }
        } else {
            footBlocks.add(BlockPos(floor(player.x).toInt(), feetY, floor(player.z).toInt()))
        }

        // 1. Floor under footprint
        if (surround) {
            for (fb in footBlocks) {
                result.add(fb.below())
            }
        }

        // 2. Cardinal surround + floor under cardinal + optional extend
        if (surround) {
            for (fb in footBlocks) {
                for (dir in HachimiBlock.CARDINALS) {
                    val side = fb.relative(dir)
                    if (side in footBlocks) continue
                    result.add(side)
                    val shouldExt = when (extend) {
                        HachimiExtendMode.DISABLE -> false
                        HachimiExtendMode.ALWAYS -> true
                        HachimiExtendMode.MINING -> HachimiTracker.isEnemyMining(side)
                    }
                    if (shouldExt) {
                        for (extDir in HachimiBlock.CARDINALS) {
                            val ext = side.relative(extDir)
                            if (ext !in footBlocks) {
                                result.add(ext)
                            }
                        }
                        result.add(side.above())
                    }
                }
            }
        }

        // 3. SelfTrap chest-level ring (`Trap` = cardinal `.above()`, plus `TrapExtend`)
        if (hasTrapOptions && trap) {
            for (fb in footBlocks) {
                for (dir in HachimiBlock.CARDINALS) {
                    val upSide = fb.relative(dir).above()
                    if (BlockPos(upSide.x, feetY, upSide.z) in footBlocks) continue
                    result.add(upSide)
                    if (trapExtend && (extend == HachimiExtendMode.ALWAYS || HachimiTracker.isEnemyMining(upSide))) {
                        result.add(upSide.relative(dir))
                    }
                }
            }
        }

        // 4. Head cover (`StandHead` / `CrawlHead`)
        val isCrawling = player.isVisuallyCrawling || player.boundingBox.ysize < 1.2
        if (crawlHead && isCrawling) {
            for (fb in footBlocks) {
                result.add(fb.above())
            }
        } else if (standHead && !isCrawling) {
            for (fb in footBlocks) {
                result.add(fb.above(2))
            }
        }

        // Ensure support below air surround blocks when mining downward
        if (mineDownward) {
            val extra = ArrayList<BlockPos>()
            for (p in result) {
                if (p.y == feetY && HachimiBlock.isReplaceable(level, p.below())) {
                    extra.add(p.below())
                }
            }
            result.addAll(extra)
        }

        return result.toList()
    }

    private fun findBlockingCrystals(level: ClientLevel, pos: BlockPos): List<EndCrystal> {
        val box = AABB(pos)
        val out = ArrayList<EndCrystal>()
        for (e in level.entitiesForRendering()) {
            if (e is EndCrystal && e.isAlive && e.boundingBox.intersects(box)) {
                out.add(e)
            }
        }
        return out
    }

    private fun protectAgainstCrystals(level: ClientLevel, positions: List<BlockPos>) {
        val now = System.currentTimeMillis()
        if (now - lastBreakMs < (breakTime * 1000f).toLong()) return
        val brSq = breakRange.toDouble() * breakRange.toDouble()
        val selfHp = HachimiDamage.totalHealth(player)
        for (e in level.entitiesForRendering()) {
            if (e !is EndCrystal || !e.isAlive) continue
            if (player.eyePosition.distanceToSqr(e.boundingBox.center) > brSq) continue
            val nearPos = positions.any { p ->
                abs(e.blockPosition().x - p.x) <= 1 &&
                    abs(e.blockPosition().y - p.y) <= 1 &&
                    abs(e.blockPosition().z - p.z) <= 1
            }
            if (!nearPos) continue
            val selfDmg = HachimiDamage.crystalDamage(level, e.position(), player)
            if (selfDmg < selfHp) {
                HachimiBlock.attackCrystal(e, rotate = rotate, provider = this)
                lastBreakMs = now
                pendingBrokenCrystalIds.add(e.id)
                return
            }
        }
    }

    private fun tryBreakCrystals(level: ClientLevel, crystals: List<EndCrystal>): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastBreakMs < (breakTime * 1000f).toLong()) return false
        val brSq = breakRange.toDouble() * breakRange.toDouble()
        val selfHp = HachimiDamage.totalHealth(player)
        var attacked = false
        for (c in crystals) {
            if (player.eyePosition.distanceToSqr(c.boundingBox.center) > brSq) continue
            val selfDmg = HachimiDamage.crystalDamage(level, c.position(), player)
            if (selfDmg >= selfHp) continue
            HachimiBlock.attackCrystal(c, rotate = rotate, provider = this)
            pendingBrokenCrystalIds.add(c.id)
            lastBreakMs = now
            attacked = true
            break
        }
        return attacked
    }

    @Suppress("unused")
    private val renderHandler = handler<WorldRenderEvent> { event ->
        if (!render || !inGame || placedFades.isEmpty()) return@handler
        val now = System.currentTimeMillis()
        val dur = fadeTime.coerceAtLeast(50).toFloat()
        val iter = placedFades.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            val age = now - entry.createdMs
            if (age >= dur) {
                placedFades.remove(entry)
                continue
            }
            val alpha = 1f - age / dur
            HachimiRender.drawStyledBox(event, AABB(entry.pos), boxMode, sideColor, lineColor, alpha)
        }
    }
}

/**
 * OpenHachimi Surround (围脚)
 *
 * Registered as `HachimiSurround` (aliases `FeetTrap`, `围脚`) to avoid colliding with
 * LiquidBounce's built-in `World` `ModuleSurround` (`"Surround"`). Yields automatically
 * whenever [ModuleSelfTrap] is active.
 */
object ModuleHachimiSurround : HachimiTrapModule(
    name = "HachimiSurround",
    aliases = listOf("FeetTrap", "围脚"),
    defaultCenter = HachimiCenterMode.NEVER,
    defaultMulti = true,
    hasTrapOptions = false,
) {
    override fun shouldYield(): Boolean = ModuleSelfTrap.running
}
