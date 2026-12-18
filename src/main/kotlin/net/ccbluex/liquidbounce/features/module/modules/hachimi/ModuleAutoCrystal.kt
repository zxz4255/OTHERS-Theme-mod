/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Ported from OpenHachimi AutoCrystal (`AutoCrystal` + `AutoCrystalVec3dBlockPosManager`).
 */
@file:Suppress("TooManyFunctions", "MagicNumber", "ReturnCount", "LongMethod", "CyclomaticComplexMethod")

package net.ccbluex.liquidbounce.features.module.modules.hachimi

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.client.interaction
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.client.network
import net.ccbluex.liquidbounce.utils.client.player
import net.ccbluex.liquidbounce.utils.client.world
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundExplodePacket
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket
import net.minecraft.network.protocol.game.ClientboundSoundPacket
import net.minecraft.network.protocol.game.ServerboundAttackPacket
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * OpenHachimi AutoCrystal (水晶光环)
 *
 * All 7 OpenHachimi setting pages (`Place`, `Break`, `Rotate`, `Misc`, `Calc`, `Base`, `Render`)
 * wired with `visibleWhen`, async vanilla 3D exposure/damage solver, packet instant/sequential
 * break-place loops, `SpeedMine` integration (`SurroundFucker`/`AntiSurround`/`CevBomber`),
 * `Lethal-Totem` / `Lethal-DamageTick`, base obsidian support placement, latency/CPS telemetry,
 * and `Slider`/`Fade` box + 2D damage text rendering.
 */
object ModuleAutoCrystal : ClientModule(
    name = "AutoCrystal",
    category = ModuleCategories.HACHIMI,
    aliases = listOf("HachimiCA", "水晶光环"),
) {

    enum class Page(override val tag: String) : Tagged {
        PLACE("Place"),
        BREAK("Break"),
        ROTATE("Rotate"),
        MISC("Misc"),
        CALC("Calc"),
        BASE("Base"),
        RENDER("Render"),
    }

    enum class PlacementProtocol(override val tag: String) : Tagged {
        NATIVE("Native"),
        PROTOCOL("Protocol"),
    }

    enum class SequentialMode(override val tag: String) : Tagged {
        NONE("None"),
        NORMAL("Normal"),
        STRICT("Strict"),
    }

    enum class RotateMode(override val tag: String) : Tagged {
        NONE("None"),
        PLACE("Place"),
        BREAK("Break"),
        NORMAL("Normal"),
        PACKET("Packet"),
        GRIM("Grim"),
    }

    enum class YawStepMode(override val tag: String) : Tagged {
        OFF("Off"),
        SEMI("Semi"),
        FULL("Full"),
    }

    enum class ShieldMode(override val tag: String) : Tagged {
        NONE("None"),
        BYPASS("Bypass"),
    }

    private data class PlaceCandidate(
        val basePos: BlockPos,
        val target: LivingEntity,
        val targetDamage: Float,
        val selfDamage: Float,
        val score: Float,
        val requiresBasePlace: Boolean = false,
    )

    private data class BreakCandidate(
        val crystal: EndCrystal,
        val target: LivingEntity,
        val targetDamage: Float,
        val selfDamage: Float,
        val score: Float,
    )

    private data class CalcResult(
        val bestPlace: PlaceCandidate?,
        val bestBreak: BreakCandidate?,
        val bestBase: PlaceCandidate?,
        val primaryTargetName: String?,
    )

    private val page by enumChoice("Page", Page.PLACE)

    // --- PLACE ---
    private val place by boolean("Place", true).visibleWhen { page == Page.PLACE }
    private val placeDelay by int("PlaceDelay", 100, 0, 1000, "ms").visibleWhen { page == Page.PLACE }
    private val placeRange by float("PlaceRange", 4.0f, 1.0f, 6.0f).visibleWhen { page == Page.PLACE }
    private val placeWallRange by float("PlaceWallRange", 4.0f, 0.0f, 6.0f).visibleWhen { page == Page.PLACE }
    private val swap by enumChoice("Swap", HachimiSwapMode.SILENT).visibleWhen { page == Page.PLACE }
    private val swapAction by enumChoice("SwapAction", HachimiSwapAction.HOTBAR).visibleWhen { page == Page.PLACE && swap != HachimiSwapMode.OFF }
    private val placements by enumChoice("Placements", PlacementProtocol.NATIVE).visibleWhen { page == Page.PLACE }
    private val sequential by enumChoice("Sequential", SequentialMode.NORMAL).visibleWhen { page == Page.PLACE }
    private val forcePlace by boolean("ForcePlace", false).visibleWhen { page == Page.PLACE }
    private val minHealth by float("MinHealth", 4.0f, 0.0f, 36.0f).visibleWhen { page == Page.PLACE }
    private val forceDamage by float("ForceDamage", 2.0f, 0.0f, 12.0f).visibleWhen { page == Page.PLACE }
    private val placeSwing by enumChoice("PlaceSwing", HachimiSwingMode.BOTH).visibleWhen { page == Page.PLACE }

    // --- BREAK ---
    private val instant by boolean("Instant", false).visibleWhen { page == Page.BREAK }
    private val instantDelay by int("InstantDelay", 50, 0, 500, "ms").visibleWhen { page == Page.BREAK && instant }
    private val inhibit by boolean("Inhibit", true).visibleWhen { page == Page.BREAK }
    private val breakDelay by int("BreakDelay", 50, 0, 1000, "ms").visibleWhen { page == Page.BREAK }
    private val attackDelay by int("AttackDelay", 0, 0, 5).visibleWhen { page == Page.BREAK }
    private val attackFactor by int("AttackFactor", 0, 0, 3).visibleWhen { page == Page.BREAK }
    private val attackLimit by float("AttackLimit", 1.5f, 0.1f, 3.0f).visibleWhen { page == Page.BREAK }
    private val timeout by boolean("Timeout", false).visibleWhen { page == Page.BREAK }
    private val breakTimeout by int("BreakTimeout", 3, 1, 20).visibleWhen { page == Page.BREAK && timeout }
    private val minTimeout by int("MinTimeout", 5, 1, 40).visibleWhen { page == Page.BREAK && timeout }
    private val ticksExisted by int("TicksExisted", 0, 0, 20).visibleWhen { page == Page.BREAK }
    private val breakRange by float("BreakRange", 4.0f, 1.0f, 6.0f).visibleWhen { page == Page.BREAK }
    private val breakWallRange by float("BreakWallRange", 4.0f, 0.0f, 6.0f).visibleWhen { page == Page.BREAK }
    private val breakSwing by enumChoice("BreakSwing", HachimiSwingMode.BOTH).visibleWhen { page == Page.BREAK }

    // --- ROTATE ---
    private val rotateMode by enumChoice("Rotate", RotateMode.NORMAL).visibleWhen { page == Page.ROTATE }
    private val yawStep by enumChoice("YawStep", YawStepMode.OFF).visibleWhen { page == Page.ROTATE && rotateMode != RotateMode.NONE }
    private val yawStepLimit by int("YawStep-Limit", 180, 10, 180).visibleWhen { page == Page.ROTATE && rotateMode != RotateMode.NONE && yawStep != YawStepMode.OFF }

    // --- MISC ---
    private val whileUsing by boolean("WhileUsing", false).visibleWhen { page == Page.MISC }
    private val whileMining by boolean("WhileMining", true).visibleWhen { page == Page.MISC }
    private val swapPenalty by int("SwapPenalty", 0, 0, 20).visibleWhen { page == Page.MISC }
    private val shieldMode by enumChoice("ShieldMode", ShieldMode.NONE).visibleWhen { page == Page.MISC }
    private val surroundFucker by boolean("SurroundFucker", false).visibleWhen { page == Page.MISC }
    private val antiSurround by boolean("AntiSurround", false).visibleWhen { page == Page.MISC }
    private val prePlacement by boolean("PrePlacement", false).visibleWhen { page == Page.MISC }
    private val cevBomber by boolean("CevBomber", false).visibleWhen { page == Page.MISC }
    private val cevDamage by float("CevDamage", 8.0f, 1.0f, 20.0f).visibleWhen { page == Page.MISC && cevBomber }
    private val miningProgress by int("MiningProgress", 80, 0, 100, "%").visibleWhen { page == Page.MISC }
    private val resetCrystal by boolean("ResetCrystal", false).visibleWhen { page == Page.MISC }
    private val armorBreaker by boolean("ArmorBreaker", true).visibleWhen { page == Page.MISC }
    private val armorScale by int("ArmorScale", 5, 1, 50, "%").visibleWhen { page == Page.MISC && armorBreaker }

    // --- CALC ---
    private val asynchronous by boolean("Asynchronous", true).visibleWhen { page == Page.CALC }
    private val enemyRange by float("EnemyRange", 10.0f, 2.0f, 16.0f).visibleWhen { page == Page.CALC }
    private val ignoreNakeds by boolean("IgnoreNakeds", false).visibleWhen { page == Page.CALC }
    private val minDamage by float("MinDamage", 4.0f, 0.5f, 20.0f).visibleWhen { page == Page.CALC }
    private val maxLocalDamage by float("MaxLocalDamage", 12.0f, 1.0f, 36.0f).visibleWhen { page == Page.CALC }
    private val damageRatio by float("DamageRatio", 1.2f, 0.0f, 5.0f).visibleWhen { page == Page.CALC }
    private val instantCalc by boolean("Instant-Calc", false).visibleWhen { page == Page.CALC }
    private val instantDamage by float("InstantDamage", 6.0f, 0.5f, 20.0f).visibleWhen { page == Page.CALC && instantCalc }
    private val instantMax by boolean("InstantMax", true).visibleWhen { page == Page.CALC && instantCalc }
    private val ignoreItem by boolean("IgnoreItem", false).visibleWhen { page == Page.CALC }
    private val assumeBestArmor by boolean("AssumeBestArmor", false).visibleWhen { page == Page.CALC }
    private val lethalMultiplier by float("LethalMultiplier", 1.5f, 0.0f, 5.0f).visibleWhen { page == Page.CALC }
    private val lethalTotem by boolean("Lethal-Totem", false).visibleWhen { page == Page.CALC }
    private val lethalDamageTick by boolean("Lethal-DamageTick", false).visibleWhen { page == Page.CALC }
    private val safety by boolean("Safety", true).visibleWhen { page == Page.CALC }
    private val safetyOverride by boolean("SafetyOverride", false).visibleWhen { page == Page.CALC }
    private val blockDestruction by boolean("BlockDestruction", false).visibleWhen { page == Page.CALC }
    private val selfExtrapolate by boolean("SelfExtrapolate", false).visibleWhen { page == Page.CALC }
    private val extrapolationTicks by int("ExtrapolationTicks", 0, 0, 10).visibleWhen { page == Page.CALC }
    private val targetPlayers by boolean("Players", true).visibleWhen { page == Page.CALC }
    private val targetMonsters by boolean("Monsters", false).visibleWhen { page == Page.CALC }
    private val targetNeutrals by boolean("Neutrals", false).visibleWhen { page == Page.CALC }
    private val targetAnimals by boolean("Animals", false).visibleWhen { page == Page.CALC }
    private val targetShulkers by boolean("Shulkers", false).visibleWhen { page == Page.CALC }

    // --- BASE ---
    private val supportBase by boolean("Support", false).visibleWhen { page == Page.BASE }
    private val baseRotate by boolean("Base-Rotate", false).visibleWhen { page == Page.BASE && supportBase }
    private val baseAirPlace by boolean("AirPlace", false).visibleWhen { page == Page.BASE && supportBase }
    private val baseDelay by int("Base-Delay", 4, 0, 20).visibleWhen { page == Page.BASE && supportBase }
    private val maxOverride by float("MaxOverride", 6.0f, 0.0f, 20.0f).visibleWhen { page == Page.BASE && supportBase }
    private val baseSwapAction by enumChoice("Base-SwapAction", HachimiSwapAction.HOTBAR).visibleWhen { page == Page.BASE && supportBase }

    // --- RENDER ---
    private val renderStyle by enumChoice("Render", HachimiRenderStyle.FADE).visibleWhen { page == Page.RENDER }
    private val boxMode by enumChoice("BoxMode", HachimiBoxMode.BOTH).visibleWhen { page == Page.RENDER && renderStyle != HachimiRenderStyle.OFF }
    private val lineColor by color("Line", Color4b(255, 255, 255, 100)).visibleWhen { page == Page.RENDER && renderStyle != HachimiRenderStyle.OFF }
    private val sideColor by color("Side", Color4b(255, 255, 255, 70)).visibleWhen { page == Page.RENDER && renderStyle != HachimiRenderStyle.OFF }
    private val shrink by boolean("Shrink", false).visibleWhen { page == Page.RENDER && renderStyle != HachimiRenderStyle.OFF }
    private val sliderSpeed by float("SliderSpeed", 0.5f, 0.05f, 1.0f).visibleWhen { page == Page.RENDER && renderStyle == HachimiRenderStyle.SLIDER }
    private val startFade by float("StartFade", 0.2f, 0.05f, 1.0f).visibleWhen { page == Page.RENDER && renderStyle == HachimiRenderStyle.SLIDER }
    private val fadeSpeed by float("FadeSpeed", 0.3f, 0.05f, 1.0f).visibleWhen { page == Page.RENDER && renderStyle == HachimiRenderStyle.SLIDER }
    private val fadeTime by int("Fade-Time", 250, 50, 1500, "ms").visibleWhen { page == Page.RENDER && renderStyle == HachimiRenderStyle.FADE }
    private val renderDamage by boolean("RenderDamage", false).visibleWhen { page == Page.RENDER }
    private val showTargetDamage by boolean("TargetDamage", true).visibleWhen { page == Page.RENDER && renderDamage }
    private val showSelfDamage by boolean("SelfDamage", false).visibleWhen { page == Page.RENDER && renderDamage }
    private val tagTargetName by boolean("TargetName", true).visibleWhen { page == Page.RENDER }
    private val tagDamage by boolean("Damage", true).visibleWhen { page == Page.RENDER }
    private val tagBreakMs by boolean("BreakMs", false).visibleWhen { page == Page.RENDER }
    private val tagSuffix by boolean("Suffix", true).visibleWhen { page == Page.RENDER }
    private val tagCps by boolean("CPS", false).visibleWhen { page == Page.RENDER }

    // --- Runtime state ---
    private val calcRunning = AtomicBoolean(false)

    @Volatile
    private var latestResult = CalcResult(null, null, null, null)

    @Volatile
    private var activeRenderPos: BlockPos? = null

    @Volatile
    private var activeTargetDamage = 0f

    @Volatile
    private var activeSelfDamage = 0f

    @Volatile
    private var activeTargetName: String? = null

    private var lastPlaceMs = 0L
    private var lastBreakMs = 0L
    private var lastInstantMs = 0L
    private var lastRenderNs = System.nanoTime()
    private var attackTickCounter = 0
    private var baseDelayCounter = 0
    private var attackWindowCounter = 0
    private var attackWindowStartMs = 0L
    private var timeoutCooldownTicks = 0
    private var stuckCrystalId = -1
    private var stuckTicks = 0

    private val attackedCrystalsMs = ConcurrentHashMap<Int, Long>()
    private val clearedCrystalIds = ConcurrentHashMap.newKeySet<Int>()
    private val placedBaseTimes = ConcurrentHashMap<Long, Long>()
    private val breakLatenciesMs = ConcurrentLinkedDeque<Long>()
    private val popTimestampsMs = ConcurrentLinkedDeque<Long>()
    private val fadeEntries = CopyOnWriteArrayList<HachimiRender.FadeEntry>()
    private val sliderState = HachimiRender.SliderState()

    override val tag: String?
        get() {
            val parts = ArrayList<String>(4)
            if (tagTargetName) {
                activeTargetName?.let { parts.add(it) }
            }
            if (tagDamage && activeTargetDamage > 0.05f) {
                val fmt = String.format(Locale.US, "%.1f", activeTargetDamage)
                parts.add(if (tagSuffix) "${fmt}dmg" else fmt)
            }
            if (tagBreakMs && breakLatenciesMs.isNotEmpty()) {
                val avg = breakLatenciesMs.average().toInt()
                parts.add(if (tagSuffix) "${avg}ms" else "$avg")
            }
            if (tagCps) {
                val now = System.currentTimeMillis()
                while (popTimestampsMs.peekFirst()?.let { now - it > 1000L } == true) {
                    popTimestampsMs.pollFirst()
                }
                val c = popTimestampsMs.size
                parts.add(if (tagSuffix) "${c}cps" else "$c")
            }
            return if (parts.isEmpty()) null else parts.joinToString(", ")
        }

    override fun onEnabled() {
        HachimiTracker.ensureInitialized()
        clearState()
    }

    override fun onDisabled() {
        clearState()
    }

    private fun clearState() {
        latestResult = CalcResult(null, null, null, null)
        activeRenderPos = null
        activeTargetDamage = 0f
        activeSelfDamage = 0f
        activeTargetName = null
        attackedCrystalsMs.clear()
        clearedCrystalIds.clear()
        placedBaseTimes.clear()
        breakLatenciesMs.clear()
        popTimestampsMs.clear()
        fadeEntries.clear()
        sliderState.reset()
        attackTickCounter = 0
        baseDelayCounter = 0
        timeoutCooldownTicks = 0
        stuckCrystalId = -1
        stuckTicks = 0
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        clearState()
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (!inGame || event.origin != TransferOrigin.INCOMING) return@handler
        val level = world
        val now = System.currentTimeMillis()

        when (val pkt = event.packet) {
            is ClientboundExplodePacket -> {
                markCrystalsDeadNear(level, pkt.center, 6.0)
            }

            is ClientboundSoundPacket -> {
                if (pkt.source == SoundSource.BLOCKS &&
                    pkt.sound.value() == SoundEvents.GENERIC_EXPLODE.value()
                ) {
                    markCrystalsDeadNear(level, Vec3(pkt.x, pkt.y, pkt.z), 6.0)
                }
            }

            is ClientboundRemoveEntitiesPacket -> {
                val ids = pkt.entityIds
                for (i in 0 until ids.size) {
                    val id = ids.getInt(i)
                    clearedCrystalIds.remove(id)
                    val sent = attackedCrystalsMs.remove(id)
                    if (sent != null) {
                        val lat = (now - sent).coerceIn(0L, 2000L)
                        breakLatenciesMs.addLast(lat)
                        while (breakLatenciesMs.size > 20) breakLatenciesMs.pollFirst()
                        popTimestampsMs.addLast(now)
                    }
                }
            }

            is ClientboundAddEntityPacket -> {
                if (pkt.type != EntityTypes.END_CRYSTAL) return@handler
                if (!instant && sequential != SequentialMode.NORMAL) return@handler
                if (isPaused()) return@handler

                val cPos = Vec3(pkt.x, pkt.y, pkt.z)
                val baseKey = BlockPos(floor(pkt.x).toInt(), floor(pkt.y).toInt() - 1, floor(pkt.z).toInt()).asLong()
                val placedByUs = placedBaseTimes.containsKey(baseKey)

                if (player.eyePosition.distanceToSqr(cPos.add(0.0, 1.0, 0.0)) > breakRange * breakRange) return@handler
                if (!HachimiDamage.canSee(level, player.eyePosition, cPos.add(0.0, 1.0, 0.0)) &&
                    player.eyePosition.distanceToSqr(cPos.add(0.0, 1.0, 0.0)) > breakWallRange * breakWallRange
                ) {
                    return@handler
                }

                if (instant && now - lastInstantMs >= instantDelay) {
                    val allowed = if (instantCalc) {
                        evaluateInstantCrystal(level, cPos)
                    } else {
                        placedByUs || latestResult.bestPlace?.basePos?.asLong() == baseKey
                    }
                    if (allowed && canSpendAttackBudget(now)) {
                        val targetRot = HachimiRotation.compute(player.eyePosition, cPos.add(0.0, 1.0, 0.0))
                        if (prepareRotation(targetRot, isPlace = false)) {
                            sendCrystalAttack(pkt.id, targetRot)
                            lastInstantMs = now
                            lastBreakMs = now
                            if (sequential == SequentialMode.NORMAL) {
                                latestResult.bestPlace?.let { cand ->
                                    if (now - lastPlaceMs >= placeDelay) {
                                        executePlace(level, cand, ignoreCrystalPos = cPos)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (!inGame) return@handler
        val level = world
        val now = System.currentTimeMillis()

        // Prune stale inhibition & placed-base maps
        attackedCrystalsMs.entries.removeIf { now - it.value > 500L }
        placedBaseTimes.entries.removeIf { now - it.value > 1500L }
        if (timeoutCooldownTicks > 0) timeoutCooldownTicks--
        if (baseDelayCounter > 0) baseDelayCounter--

        if (isPaused()) {
            activeRenderPos = null
            return@handler
        }

        // Schedule calculation (async snapshot or sync on client thread)
        if (asynchronous) {
            if (calcRunning.compareAndSet(false, true)) {
                HachimiExecutor.submit {
                    try {
                        if (inGame) {
                            latestResult = runCalculation(level)
                        }
                    } finally {
                        calcRunning.set(false)
                    }
                }
            }
        } else {
            latestResult = runCalculation(level)
        }

        val res = latestResult
        activeTargetName = res.primaryTargetName

        // Optional SpeedMine hooks: CevBomber & SurroundFucker
        if (ModuleSpeedMine.running && (cevBomber || surroundFucker)) {
            tickSpeedMineHooks(level)
        }

        // 1. Break phase
        var didBreak = false
        val bc = res.bestBreak
        if (bc != null && timeoutCooldownTicks <= 0) {
            if (attackTickCounter >= attackDelay && now - lastBreakMs >= breakDelay && canSpendAttackBudget(now)) {
                val c = bc.crystal
                if (c.isAlive && !clearedCrystalIds.contains(c.id)) {
                    if (c.id == stuckCrystalId) {
                        stuckTicks++
                    } else {
                        stuckCrystalId = c.id
                        stuckTicks = 0
                    }
                    if (timeout && stuckTicks >= breakTimeout) {
                        timeoutCooldownTicks = minTimeout
                        stuckTicks = 0
                    } else {
                        val rot = HachimiRotation.compute(player.eyePosition, c.boundingBox.center)
                        if (prepareRotation(rot, isPlace = false)) {
                            sendCrystalAttack(c.id, rot)
                            lastBreakMs = now
                            attackTickCounter = 0
                            didBreak = true
                            activeTargetDamage = bc.targetDamage
                            activeSelfDamage = bc.selfDamage
                            activeTargetName = bc.target.name.string
                            if (resetCrystal) {
                                c.remove(Entity.RemovalReason.KILLED)
                            }
                        }
                    }
                }
            } else {
                attackTickCounter++
            }
        } else {
            attackTickCounter = attackDelay
            stuckCrystalId = -1
            stuckTicks = 0
        }

        // 2. Sequential STRICT immediate re-place after attack
        val strictPingOk = !mc.isLocalServer && HachimiRotation.getPingMs() >= 50 || mc.isLocalServer
        val allowPlaceNow = place && (now - lastPlaceMs >= placeDelay || (didBreak && sequential == SequentialMode.STRICT && strictPingOk))

        val pc = res.bestPlace
        if (pc != null) {
            activeRenderPos = pc.basePos
            activeTargetDamage = pc.targetDamage
            activeSelfDamage = pc.selfDamage
            activeTargetName = pc.target.name.string
            if (allowPlaceNow) {
                executePlace(level, pc, ignoreCrystalPos = if (didBreak) bc?.crystal?.position() else null)
            }
        } else if (supportBase && res.bestBase != null && baseDelayCounter <= 0) {
            val baseCand = res.bestBase
            val obbySlot = HachimiInventory.findItem(Items.OBSIDIAN, HachimiInventory.isHotbarOnly(baseSwapAction))
            if (obbySlot >= 0 &&
                !HachimiBlock.isBlockedByAnyEntity(level, baseCand.basePos) &&
                HachimiBlock.placeBlock(
                    pos = baseCand.basePos,
                    slot = obbySlot,
                    swapAction = baseSwapAction,
                    rotate = baseRotate,
                    airPlace = baseAirPlace,
                    swingMode = placeSwing,
                    provider = this,
                )
            ) {
                baseDelayCounter = baseDelay
                activeRenderPos = baseCand.basePos
                activeTargetDamage = baseCand.targetDamage
                activeSelfDamage = baseCand.selfDamage
            }
        } else {
            if (bc == null) {
                activeRenderPos = null
                activeTargetDamage = 0f
                activeSelfDamage = 0f
            }
        }
    }

    private fun isPaused(): Boolean {
        if (!whileUsing && player.isUsingItem) {
            if (!(shieldMode == ShieldMode.BYPASS && player.useItem.item == Items.SHIELD)) {
                return true
            }
        }
        if (!whileMining && interaction.isDestroying) return true
        if (swapPenalty > 0 && System.currentTimeMillis() - HachimiTracker.lastSwapMs < swapPenalty * 25L) return true
        return false
    }

    private fun canSpendAttackBudget(now: Long): Boolean {
        val maxPerSec = (attackLimit * 10f).toInt().coerceAtLeast(1)
        if (now - attackWindowStartMs >= 1000L) {
            attackWindowStartMs = now
            attackWindowCounter = 0
        }
        return attackWindowCounter < maxPerSec
    }

    private fun markCrystalsDeadNear(level: ClientLevel, center: Vec3, radius: Double) {
        val rSq = radius * radius
        val now = System.currentTimeMillis()
        for (e in level.entitiesForRendering()) {
            if (e is EndCrystal && e.position().distanceToSqr(center) <= rSq) {
                clearedCrystalIds.add(e.id)
                val sent = attackedCrystalsMs.remove(e.id)
                if (sent != null) {
                    breakLatenciesMs.addLast((now - sent).coerceIn(0L, 2000L))
                    while (breakLatenciesMs.size > 20) breakLatenciesMs.pollFirst()
                    popTimestampsMs.addLast(now)
                }
            }
        }
    }

    private fun evaluateInstantCrystal(level: ClientLevel, crystalPos: Vec3): Boolean {
        val selfBox = if (selfExtrapolate) HachimiDamage.extrapolateBox(player, extrapolationTicks, level) else player.boundingBox
        val selfHp = HachimiDamage.totalHealth(player)
        val selfDmg = HachimiDamage.crystalDamage(level, crystalPos, player, selfBox, assumeBestArmor, blockDestruction)
        if (!passesSelfSafety(selfDmg, selfHp, bestTargetDmg = 0f, isLethal = false)) return false

        var best = 0f
        for (e in level.entitiesForRendering()) {
            if (!HachimiDamage.isValidTarget(
                    e, player, enemyRange.toDouble(),
                    targetPlayers, targetMonsters, targetNeutrals, targetAnimals, targetShulkers, ignoreNakeds,
                )
            ) {
                continue
            }
            val le = e as LivingEntity
            val box = HachimiDamage.extrapolateBox(le, extrapolationTicks, level)
            val d = HachimiDamage.crystalDamage(level, crystalPos, le, box, assumeBestArmor, blockDestruction)
            if (d > best) best = d
        }
        if (best < instantDamage) return false
        if (instantMax) {
            val cur = latestResult.bestBreak?.targetDamage ?: 0f
            if (best < cur - 1.0f) return false
        }
        return true
    }

    private fun passesSelfSafety(selfDmg: Float, selfHp: Float, bestTargetDmg: Float, isLethal: Boolean): Boolean {
        if (safety && selfDmg >= selfHp - 0.5f) {
            if (!(safetyOverride && isLethal && bestTargetDmg > selfDmg)) return false
        }
        if (selfDmg > maxLocalDamage) {
            if (!(safetyOverride && isLethal)) return false
        }
        if (damageRatio > 0f && selfDmg > 0.5f && bestTargetDmg > 0f && !isLethal) {
            if (bestTargetDmg / selfDmg < damageRatio) return false
        }
        return true
    }

    private fun effectiveMinDamage(target: LivingEntity): Float {
        val hp = HachimiDamage.totalHealth(target)
        if (forcePlace || hp <= minHealth) return min(minDamage, forceDamage)
        if (armorBreaker && HachimiDamage.hasLowArmor(target, armorScale)) return min(minDamage, forceDamage)
        if (lethalTotem && HachimiTracker.poppedWithin(target, 500L)) return min(minDamage, forceDamage)
        return minDamage
    }

    private fun isLethalDamage(target: LivingEntity, dmg: Float): Boolean {
        val hp = HachimiDamage.totalHealth(target)
        return dmg * (1f + lethalMultiplier) >= hp + 0.5f
    }

    private fun runCalculation(level: ClientLevel): CalcResult {
        val self = player
        val eye = self.eyePosition
        val selfHp = HachimiDamage.totalHealth(self)
        val selfBox = if (selfExtrapolate) HachimiDamage.extrapolateBox(self, extrapolationTicks, level) else self.boundingBox

        val targets = ArrayList<Pair<LivingEntity, AABB>>()
        for (e in level.entitiesForRendering()) {
            if (!HachimiDamage.isValidTarget(
                    e, self, enemyRange.toDouble(),
                    targetPlayers, targetMonsters, targetNeutrals, targetAnimals, targetShulkers, ignoreNakeds,
                )
            ) {
                continue
            }
            val le = e as LivingEntity
            if (lethalDamageTick && !HachimiTracker.canTakeDamageTick(le)) continue
            targets.add(le to HachimiDamage.extrapolateBox(le, extrapolationTicks, level))
        }
        if (targets.isEmpty()) return CalcResult(null, null, null, null)

        val primaryName = targets.minByOrNull { it.first.distanceToSqr(self) }?.first?.name?.string
        val ignoredMinePos: BlockPos? = run {
            val mp = ModuleSpeedMine.primaryPos
            if (mp != null && (antiSurround || prePlacement || cevBomber) &&
                ModuleSpeedMine.primaryProgress * 100f >= miningProgress
            ) {
                mp
            } else {
                null
            }
        }

        // --- Break evaluation ---
        val now = System.currentTimeMillis()
        val brSq = breakRange.toDouble() * breakRange.toDouble()
        val bwrSq = breakWallRange.toDouble() * breakWallRange.toDouble()
        var bestBreak: BreakCandidate? = null

        for (e in level.entitiesForRendering()) {
            if (e !is EndCrystal || !e.isAlive) continue
            if (clearedCrystalIds.contains(e.id)) continue
            if (e.tickCount < ticksExisted) continue
            if (inhibit && attackedCrystalsMs[e.id]?.let { now - it < max(40L, breakDelay.toLong()) } == true) continue

            val distSq = eye.distanceToSqr(e.boundingBox.center)
            if (distSq > brSq) continue
            if (distSq > bwrSq && !HachimiDamage.canSee(level, eye, e.boundingBox.center)) continue

            val cPos = e.position()
            val selfDmg = HachimiDamage.crystalDamage(level, cPos, self, selfBox, assumeBestArmor, blockDestruction)

            for ((target, tBox) in targets) {
                val tDmg = HachimiDamage.crystalDamage(level, cPos, target, tBox, assumeBestArmor, blockDestruction, ignorePos = ignoredMinePos)
                val lethal = isLethalDamage(target, tDmg)
                val reqMin = effectiveMinDamage(target)
                if (!lethal && tDmg < reqMin) continue
                if (!passesSelfSafety(selfDmg, selfHp, tDmg, lethal)) continue

                val score = tDmg - selfDmg * 0.5f + if (lethal) 25f else 0f
                if (bestBreak == null || score > bestBreak.score) {
                    bestBreak = BreakCandidate(e, target, tDmg, selfDmg, score)
                }
            }
        }

        // --- Place & Base-Support evaluation ---
        val rInt = ceil(placeRange.toDouble()).toInt()
        val prSq = placeRange.toDouble() * placeRange.toDouble()
        val pwrSq = placeWallRange.toDouble() * placeWallRange.toDouble()
        val pBlock = self.blockPosition()
        val cursor = BlockPos.MutableBlockPos()
        val is112 = placements == PlacementProtocol.PROTOCOL

        var bestPlace: PlaceCandidate? = null
        var bestBase: PlaceCandidate? = null

        if (place || supportBase) {
            for (dx in -rInt..rInt) {
                for (dy in -rInt..rInt) {
                    for (dz in -rInt..rInt) {
                        cursor.set(pBlock.x + dx, pBlock.y + dy, pBlock.z + dz)
                        if (!level.isInWorldBounds(cursor)) continue
                        val hitCenter = Vec3(cursor.x + 0.5, cursor.y + 1.0, cursor.z + 0.5)
                        val distSq = eye.distanceToSqr(hitCenter)
                        if (distSq > prSq) continue
                        if (distSq > pwrSq && !HachimiDamage.canSee(level, eye, hitCenter)) continue

                        val st = level.getBlockState(cursor)
                        val isObbyOrBedrock = st.block == Blocks.OBSIDIAN || st.block == Blocks.BEDROCK
                        val canBeBase = supportBase && HachimiBlock.isReplaceable(level, cursor) &&
                            HachimiBlock.findPlaceHit(level, cursor, baseAirPlace) != null

                        if (!isObbyOrBedrock && !canBeBase) continue

                        val up1 = cursor.above()
                        val up1State = level.getBlockState(up1)
                        val up1Ok = up1State.isAir || (ignoredMinePos != null && up1 == ignoredMinePos && prePlacement)
                        if (!up1Ok) continue
                        if (is112 && !level.getBlockState(up1.above()).isAir) continue

                        if (!isSpaceClearForCrystal(level, up1, ignoreItem)) continue

                        val crystalPos = Vec3(cursor.x + 0.5, cursor.y + 1.0, cursor.z + 0.5)
                        val immBase = cursor.immutable()
                        val virtObby = if (canBeBase) immBase else null
                        val selfDmg = HachimiDamage.crystalDamage(
                            level, crystalPos, self, selfBox, assumeBestArmor, blockDestruction,
                            ignorePos = ignoredMinePos, virtualObsidian = virtObby,
                        )

                        for ((target, tBox) in targets) {
                            if (tBox.center.distanceToSqr(crystalPos) > 144.0) continue
                            val tDmg = HachimiDamage.crystalDamage(
                                level, crystalPos, target, tBox, assumeBestArmor, blockDestruction,
                                ignorePos = ignoredMinePos, virtualObsidian = virtObby,
                            )
                            val lethal = isLethalDamage(target, tDmg)
                            val reqMin = effectiveMinDamage(target)
                            if (!lethal && tDmg < reqMin) continue
                            if (!passesSelfSafety(selfDmg, selfHp, tDmg, lethal)) continue

                            // CevBomber bonus on enemy head block being mined by SpeedMine
                            var bonus = if (lethal) 25f else 0f
                            if (cevBomber && ModuleSpeedMine.primaryPos == immBase && tDmg >= cevDamage) {
                                bonus += 15f
                            }
                            val score = tDmg - selfDmg * 0.5f + bonus

                            if (isObbyOrBedrock) {
                                if (bestPlace == null || score > bestPlace.score) {
                                    bestPlace = PlaceCandidate(immBase, target, tDmg, selfDmg, score, false)
                                }
                            } else if (canBeBase) {
                                if (!HachimiBlock.isBlockedByAnyEntity(level, immBase)) {
                                    if (bestBase == null || score > bestBase.score) {
                                        bestBase = PlaceCandidate(immBase, target, tDmg, selfDmg, score, true)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Only recommend base support if regular place falls below maxOverride
        val finalBase = if (bestPlace != null && bestPlace.targetDamage >= maxOverride) null else bestBase
        return CalcResult(bestPlace, bestBreak, finalBase, primaryName)
    }

    private fun isSpaceClearForCrystal(level: ClientLevel, airPos: BlockPos, skipItems: Boolean): Boolean {
        val box = AABB(
            airPos.x.toDouble(),
            airPos.y.toDouble(),
            airPos.z.toDouble(),
            airPos.x + 1.0,
            airPos.y + 2.0,
            airPos.z + 1.0,
        )
        for (e in level.entitiesForRendering()) {
            if (!e.isAlive || e.isSpectator) continue
            if (skipItems && e is ItemEntity) continue
            if (e is EndCrystal && clearedCrystalIds.contains(e.id)) continue
            if (e.boundingBox.intersects(box)) return false
        }
        return true
    }

    private fun executePlace(level: ClientLevel, cand: PlaceCandidate, ignoreCrystalPos: Vec3?) {
        val heldHand = HachimiInventory.holdingItem(Items.END_CRYSTAL)
        val slot = if (heldHand != null) {
            player.inventory.getSelectedSlot()
        } else {
            if (swap == HachimiSwapMode.OFF) return
            HachimiInventory.findItem(Items.END_CRYSTAL, HachimiInventory.isHotbarOnly(swapAction))
        }
        if (slot < 0) return

        // Re-verify space if not using Sequential ignore
        if (ignoreCrystalPos == null) {
            val up = cand.basePos.above()
            if (!level.getBlockState(up).isAir && !(prePlacement && ModuleSpeedMine.primaryPos == up)) return
        }

        val hitVec = Vec3(cand.basePos.x + 0.5, cand.basePos.y + 1.0, cand.basePos.z + 0.5)
        val face = if (player.eyePosition.y >= cand.basePos.y + 1.0) Direction.UP else Direction.DOWN
        val rot = HachimiRotation.compute(player.eyePosition, hitVec)
        if (!prepareRotation(rot, isPlace = true)) return

        val hand = heldHand ?: InteractionHand.MAIN_HAND
        val hit = BlockHitResult(hitVec, face, cand.basePos, false)
        val silent = swap == HachimiSwapMode.SILENT

        val releaseShield = shieldMode == ShieldMode.BYPASS && player.isUsingItem && player.useItem.item == Items.SHIELD
        if (releaseShield) {
            network.send(
                ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM,
                    BlockPos.ZERO,
                    Direction.DOWN,
                ),
            )
        }

        val doUse = {
            interaction.startPrediction(level) { seq ->
                ServerboundUseItemOnPacket(hand, hit, seq)
            }
            HachimiBlock.swing(placeSwing, hand, punch = false)
        }

        if (hand == InteractionHand.OFF_HAND) {
            doUse()
        } else {
            HachimiInventory.withSlot(slot, swapAction, silent) {
                doUse()
            }
        }

        if (rotateMode == RotateMode.GRIM) {
            HachimiRotation.restoreGrim()
        }

        val now = System.currentTimeMillis()
        lastPlaceMs = now
        placedBaseTimes[cand.basePos.asLong()] = now
        fadeEntries.removeIf { it.pos == cand.basePos }
        fadeEntries.add(HachimiRender.FadeEntry(cand.basePos, now, cand.targetDamage, cand.selfDamage))
    }

    private fun sendCrystalAttack(entityId: Int, rot: Rotation) {
        val releaseShield = shieldMode == ShieldMode.BYPASS && player.isUsingItem && player.useItem.item == Items.SHIELD
        if (releaseShield) {
            network.send(
                ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM,
                    BlockPos.ZERO,
                    Direction.DOWN,
                ),
            )
        }

        val extra = attackFactor.coerceAtLeast(0)
        repeat(1 + extra) {
            network.send(ServerboundAttackPacket(entityId))
            attackWindowCounter++
        }
        HachimiBlock.swing(breakSwing, InteractionHand.MAIN_HAND, punch = true)
        attackedCrystalsMs[entityId] = System.currentTimeMillis()

        if (rotateMode == RotateMode.GRIM) {
            HachimiRotation.restoreGrim()
        }
    }

    private fun prepareRotation(target: Rotation, isPlace: Boolean): Boolean {
        val shouldRotate = when (rotateMode) {
            RotateMode.NONE -> false
            RotateMode.PLACE -> isPlace
            RotateMode.BREAK -> !isPlace
            RotateMode.NORMAL, RotateMode.PACKET, RotateMode.GRIM -> true
        }
        if (!shouldRotate) return true

        val current = HachimiRotation.serverYawPitch()
        val (stepped, reached) = if (yawStep == YawStepMode.OFF) {
            target to true
        } else {
            HachimiRotation.stepYaw(current, target, yawStepLimit.toFloat())
        }

        when (rotateMode) {
            RotateMode.GRIM -> HachimiRotation.sendGrimFull(stepped)
            RotateMode.PACKET -> HachimiRotation.sendPacketRot(stepped)
            else -> {
                HachimiRotation.applyNormal(stepped, this)
                HachimiRotation.sendPacketRot(stepped)
            }
        }
        return when (yawStep) {
            YawStepMode.OFF -> true
            YawStepMode.SEMI -> reached || isPlace
            YawStepMode.FULL -> reached
        }
    }

    private fun tickSpeedMineHooks(level: ClientLevel) {
        if (ModuleSpeedMine.hasActiveTask()) return
        val self = player
        val nearest = level.players()
            .filter {
                it !== self && it.isAlive && !it.isCreative && !it.isSpectator &&
                    !net.ccbluex.liquidbounce.features.misc.FriendManager.isFriend(it) &&
                    it.distanceToSqr(self) <= enemyRange * enemyRange &&
                    !(ignoreNakeds && HachimiDamage.isNaked(it))
            }
            .minByOrNull { it.distanceToSqr(self) } ?: return

        val foot = nearest.blockPosition()
        if (cevBomber) {
            val headCover = foot.above(2)
            val st = level.getBlockState(headCover)
            if (st.block == Blocks.OBSIDIAN && level.getBlockState(headCover.above()).isAir) {
                val cPos = Vec3(headCover.x + 0.5, headCover.y + 1.0, headCover.z + 0.5)
                val dmg = HachimiDamage.crystalDamage(level, cPos, nearest, ignorePos = headCover)
                if (dmg >= cevDamage && ModuleSpeedMine.mine(headCover, priority = 7)) {
                    return
                }
            }
        }
        if (surroundFucker) {
            for (dir in HachimiBlock.CARDINALS) {
                val side = foot.relative(dir)
                val st = level.getBlockState(side)
                if (st.block == Blocks.OBSIDIAN || st.block == Blocks.ENDER_CHEST) {
                    if (ModuleSpeedMine.mine(side, priority = 6)) return
                }
            }
        }
    }

    @Suppress("unused")
    private val worldRenderHandler = handler<WorldRenderEvent> { event ->
        if (!inGame || renderStyle == HachimiRenderStyle.OFF) return@handler
        val nowNs = System.nanoTime()
        val dtSec = ((nowNs - lastRenderNs) * 1e-9f).coerceIn(0.001f, 0.1f)
        lastRenderNs = nowNs

        when (renderStyle) {
            HachimiRenderStyle.SLIDER -> {
                val box = sliderState.update(activeRenderPos, sliderSpeed, startFade, fadeSpeed, dtSec) ?: return@handler
                val finalBox = if (shrink) HachimiRender.scaleBoxFromCenter(box, sliderState.alpha.toDouble()) else box
                HachimiRender.drawStyledBox(event, finalBox, boxMode, sideColor, lineColor, sliderState.alpha)
            }

            HachimiRenderStyle.FADE -> {
                val now = System.currentTimeMillis()
                val dur = fadeTime.coerceAtLeast(50).toFloat()
                // Keep active target visible even between placements
                val cur = activeRenderPos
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
        val pos = activeRenderPos ?: return@handler
        val lines = ArrayList<String>(2)
        if (showTargetDamage && activeTargetDamage > 0.05f) {
            lines.add(String.format(Locale.US, "%.1f", activeTargetDamage))
        }
        if (showSelfDamage && activeSelfDamage > 0.05f) {
            lines.add(String.format(Locale.US, "%.1f", activeSelfDamage))
        }
        if (lines.isNotEmpty()) {
            HachimiRender.drawWorldText(event, Vec3.atCenterOf(pos), lines)
        }
    }
}
