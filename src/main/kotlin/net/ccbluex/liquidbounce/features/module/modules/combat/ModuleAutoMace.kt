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
package net.ccbluex.liquidbounce.features.module.modules.combat

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.MovementInputEvent
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.event.tickHandler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.utils.aiming.RotationManager
import net.ccbluex.liquidbounce.utils.aiming.RotationsValueGroup
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.block.SwingMode
import net.ccbluex.liquidbounce.utils.client.SilentHotbar
import net.ccbluex.liquidbounce.utils.client.notification
import net.ccbluex.liquidbounce.utils.combat.attackEntity
import net.ccbluex.liquidbounce.utils.combat.shouldBeAttacked
import net.ccbluex.liquidbounce.utils.entity.boxedDistanceTo
import net.ccbluex.liquidbounce.utils.entity.rotation
import net.ccbluex.liquidbounce.utils.entity.squaredBoxedDistanceTo
import net.ccbluex.liquidbounce.utils.inventory.ArmorItemSlot
import net.ccbluex.liquidbounce.utils.inventory.HotbarItemSlot
import net.ccbluex.liquidbounce.utils.inventory.InventoryItemSlot
import net.ccbluex.liquidbounce.utils.inventory.ItemSlot
import net.ccbluex.liquidbounce.utils.inventory.Slots
import net.ccbluex.liquidbounce.utils.inventory.useHotbarSlotOrOffhand
import net.ccbluex.liquidbounce.utils.item.getEnchantment
import net.ccbluex.liquidbounce.utils.item.isChestArmor
import net.ccbluex.liquidbounce.utils.kotlin.Priority
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.tags.ItemTags
import net.minecraft.util.Mth
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Automatic aerial Elytra + Firework Rocket sky-launch & Mace dive-smash combat module.
 *
 * Cycles through:
 *  `IDLE -> LAUNCH -> CLIMB -> DIVE -> SMASH -> REBOUND`
 * with configurable attack/rocket frequencies, apex/strip heights, lead prediction,
 * chestplate protection swap, and Wind Burst chain rebounding.
 */
@Suppress("MagicNumber", "TooManyFunctions")
object ModuleAutoMace : ClientModule("AutoMace", ModuleCategories.COMBAT) {

    enum class MacePreference(override val tag: String) : Tagged {
        SMART("Smart"),
        WIND_BURST("WindBurst"),
        BREACH("Breach"),
        DENSITY("Density"),
    }

    private enum class Stage {
        IDLE,
        LAUNCH,
        CLIMB,
        DIVE,
        SMASH,
        REBOUND,
    }

    // --- Target & Range Indices ---
    private val targetPlayersOnly by boolean("TargetPlayersOnly", true)
    private val targetRange by float("TargetRange", 42f, 8f..128f, "m")
    private val attackRange by float("AttackRange", 3.35f, 2.0f..6.0f, "m")
    private val throughWalls by boolean("ThroughWalls", false)
    private val multiTarget by boolean("MultiTarget", false)
    private val maxTargets by int("MaxTargets", 2, 1..6)

    // --- Frequency & Cadence Indices (可调节频率与节奏指数) ---
    private val attackFrequency by float("AttackFrequency", 4.0f, 0.5f..20.0f, "/s")
    private val frequencyJitter by float("FrequencyJitter", 0.15f, 0.0f..0.5f)
    private val fireworkFrequency by float("FireworkFrequency", 1.25f, 0.2f..5.0f, "/s")
    private val cycleDelay by int("CycleDelay", 2, 0..40, "ticks")
    private val swapCooldownTicks by int("SwapDelay", 1, 0..10, "ticks")

    // --- Sky-Climb & Dive Physics Indices (升空与俯冲指数) ---
    private val targetApexHeight by float("TargetApexHeight", 14.5f, 4.0f..48.0f, "m")
    private val unequipElytraHeight by float("UnequipElytraHeight", 8.0f, 2.5f..32.0f, "m")
    private val minSmashFallDistance by float("MinSmashFallDistance", 3.2f, 1.2f..30.0f, "m")
    private val diveRadius by float("DiveRadius", 5.5f, 1.5f..20.0f, "m")
    private val climbPitch by float("ClimbPitch", -58f, -86f..-18f, "°")
    private val chaseBoostDistance by float("ChaseBoostDistance", 12.0f, 4.0f..48.0f, "m")
    private val minBoostSpeed by float("MinBoostSpeed", 1.15f, 0.3f..2.6f, "m/t")
    private val diveRocketBoost by boolean("DiveRocketBoost", false)
    private val leadPrediction by float("LeadPrediction", 1.0f, 0.0f..2.5f)

    // --- Equipment, Wind Burst & Safety Indices ---
    private val autoElytra by boolean("AutoElytra", true)
    private val restoreChestplate by boolean("RestoreChestplate", true)
    private val searchInventory by boolean("SearchInventory", true)
    private val autoSwitchMace by boolean("AutoSwitchMace", true)
    private val macePreference by enumChoice("MacePreference", MacePreference.SMART)
    private val restoreWeaponSlot by boolean("RestoreWeaponSlot", true)
    private val windBurstRebound by boolean("WindBurstRebound", true)
    private val autoShieldBreak by boolean("AutoShieldBreak", true)
    private val groundFollowUp by boolean("GroundFollowUp", false)
    private val swingMode by enumChoice("SwingMode", SwingMode.DO_NOT_HIDE)

    // --- Rotations ---
    private val rotate by boolean("Rotate", true)
    private val rotations = tree(RotationsValueGroup(this))

    // --- Runtime State ---
    private var stage = Stage.IDLE
    private var currentTarget: LivingEntity? = null
    private var stageTicks = 0
    private var lastRocketMs = 0L
    private var nextAttackMs = 0L
    private var swapDelayLeft = 0
    private var cycleCooldownLeft = 0
    private var launchJumpQueued = false
    private var airTicks = 0
    private var peakRelativeY = 0.0
    private var simulatedFallStartY = Double.NaN
    private var savedHotbarSlot = -1
    private var diveBoostUsed = false
    private var warnedMissingGear = false

    override val tag: String
        get() = stage.name

    override fun onEnabled() {
        resetRuntime()
        warnedMissingGear = false
    }

    override fun onDisabled() {
        if (inGame) {
            if (restoreChestplate && isWearingElytra()) {
                equipChestProtection(force = true)
            }
            restoreSelectedSlot()
            SilentHotbar.resetSlot(this)
        }
        resetRuntime()
    }

    private fun resetRuntime() {
        stage = Stage.IDLE
        currentTarget = null
        stageTicks = 0
        lastRocketMs = 0L
        nextAttackMs = 0L
        swapDelayLeft = 0
        cycleCooldownLeft = 0
        launchJumpQueued = false
        airTicks = 0
        peakRelativeY = 0.0
        simulatedFallStartY = Double.NaN
        savedHotbarSlot = -1
        diveBoostUsed = false
    }

    @Suppress("unused")
    private val movementInputHandler = handler<MovementInputEvent> { event ->
        val target = currentTarget ?: return@handler
        if (mc.gui.screen() != null) return@handler

        when (stage) {
            Stage.LAUNCH -> {
                if (player.onGround() && launchJumpQueued) {
                    event.jump = true
                    event.directionalInput = event.directionalInput.copy(forwards = true)
                    launchJumpQueued = false
                }
            }
            Stage.DIVE, Stage.SMASH -> {
                // Steer gently toward the target horizontally during free-fall smash
                val hDist = hypot(target.x - player.x, target.z - player.z)
                if (!player.isFallFlying && hDist > 1.35) {
                    event.directionalInput = event.directionalInput.copy(forwards = true)
                }
            }
            else -> Unit
        }
    }

    @Suppress("unused")
    private val combatTick = tickHandler {
        if (mc.gui.screen() is AbstractContainerScreen<*>) {
            return@tickHandler
        }

        if (swapDelayLeft > 0) swapDelayLeft--
        if (cycleCooldownLeft > 0) cycleCooldownLeft--

        if (player.onGround()) {
            airTicks = 0
            simulatedFallStartY = Double.NaN
        } else {
            airTicks++
            if (player.isFallFlying) {
                simulatedFallStartY = player.y
            } else if (simulatedFallStartY.isNaN() || player.y > simulatedFallStartY) {
                simulatedFallStartY = player.y
            }
        }

        val targets = collectTargets()
        val primary = targets.firstOrNull()
        currentTarget = primary

        if (primary == null) {
            if (stage != Stage.IDLE) {
                if (restoreChestplate && isWearingElytra() && player.onGround()) {
                    equipChestProtection(force = false)
                }
                restoreSelectedSlot()
                stage = Stage.IDLE
                stageTicks = 0
            }
            return@tickHandler
        }

        val hasMace = findBestMaceSlot(primary) != null
        val hasElytra = isWearingElytra() || findElytraSlot() != null
        val hasRockets = findFireworkSlot() != null

        if (!hasMace && !warnedMissingGear) {
            warnedMissingGear = true
            notification("AutoMace", "No Mace found in hotbar/inventory", NotificationEvent.Severity.ERROR)
        }
        if (!hasMace) return@tickHandler

        // Immediate Opportunistic Smash: if we are ALREADY falling fast onto a target, strike immediately!
        val effFall = effectiveFallDistance()
        if (!player.isFallFlying && effFall >= minSmashFallDistance && canReachAny(targets)) {
            stage = Stage.SMASH
            executeSmash(targets, effFall)
            return@tickHandler
        }

        stageTicks++
        val relY = player.y - primary.y
        if (relY > peakRelativeY) peakRelativeY = relY
        val horizDist = horizontalDistanceTo(primary)

        when (stage) {
            Stage.IDLE -> handleIdleStage(primary, hasElytra, hasRockets, effFall)
            Stage.LAUNCH -> handleLaunchStage(primary, hasElytra, hasRockets)
            Stage.CLIMB -> handleClimbStage(primary, relY, horizDist, hasRockets)
            Stage.DIVE -> handleDiveStage(targets, primary, relY, horizDist, effFall, hasRockets)
            Stage.SMASH -> handleSmashStage(targets, primary, relY, effFall)
            Stage.REBOUND -> handleReboundStage(primary, relY, hasElytra, hasRockets)
        }
    }

    private fun handleIdleStage(
        target: LivingEntity,
        hasElytra: Boolean,
        hasRockets: Boolean,
        effFall: Float,
    ) {
        if (cycleCooldownLeft > 0) return

        // If already high in the air above target, go straight to dive!
        if (!player.onGround() && (player.y - target.y) >= unequipElytraHeight) {
            transitionTo(Stage.DIVE)
            return
        }

        // If already fall-flying, go straight to climb!
        if (player.isFallFlying && hasRockets) {
            transitionTo(Stage.CLIMB)
            return
        }

        // Standard aerial Elytra + Firework launch
        if (autoElytra && hasElytra && hasRockets) {
            transitionTo(Stage.LAUNCH)
            return
        }

        // Optional melee fallback if user lacks Elytra/Rockets and enabled GroundFollowUp
        if (groundFollowUp && canReach(target) && (effFall >= minSmashFallDistance || player.onGround())) {
            executeSmash(listOf(target), effFall)
        }
    }

    private fun handleLaunchStage(
        target: LivingEntity,
        hasElytra: Boolean,
        hasRockets: Boolean,
    ) {
        if (!hasElytra || !hasRockets) {
            transitionTo(Stage.IDLE)
            return
        }

        // Ensure Elytra is equipped on chest slot
        if (!isWearingElytra()) {
            equipElytra()
            if (!isWearingElytra()) {
                if (stageTicks > 16) transitionTo(Stage.IDLE)
                return
            }
        }

        aimForClimb(target)

        if (player.isFallFlying) {
            tryFireRocket(force = true)
            transitionTo(Stage.CLIMB)
            return
        }

        if (player.onGround()) {
            launchJumpQueued = true
            return
        }

        // Airborne and wearing Elytra -> send START_FALL_FLYING once ascending slows or after 2 air ticks
        if (airTicks >= 2 && !player.abilities.flying && !player.isInWater && !player.onClimbable()) {
            network.send(
                ServerboundPlayerCommandPacket(
                    player,
                    ServerboundPlayerCommandPacket.Action.START_FALL_FLYING,
                )
            )
            player.startFallFlying()
            tryFireRocket(force = true)
            transitionTo(Stage.CLIMB)
            return
        }

        if (stageTicks > 30) {
            transitionTo(Stage.IDLE)
        }
    }

    private fun handleClimbStage(
        target: LivingEntity,
        relY: Double,
        horizDist: Double,
        hasRockets: Boolean,
    ) {
        // Reached target apex height and close enough horizontally -> transition to DIVE!
        val apexReached = relY >= targetApexHeight.toDouble()
        if (apexReached && horizDist <= max(diveRadius.toDouble() * 2.1, 9.0)) {
            diveBoostUsed = false
            transitionTo(Stage.DIVE)
            return
        }

        if (!player.isFallFlying) {
            if (player.onGround()) {
                cycleCooldownLeft = cycleDelay
                transitionTo(Stage.IDLE)
            } else if (isWearingElytra() && airTicks >= 2 && hasRockets) {
                network.send(
                    ServerboundPlayerCommandPacket(
                        player,
                        ServerboundPlayerCommandPacket.Action.START_FALL_FLYING,
                    )
                )
                player.startFallFlying()
            } else if (relY >= unequipElytraHeight.toDouble()) {
                transitionTo(Stage.DIVE)
            }
            return
        }

        // Steer climb: if far horizontally (> chaseBoostDistance), pitch shallower toward target;
        // if close horizontally, pitch steeply upward at ClimbPitch while circling/tracking target!
        if (apexReached && horizDist > diveRadius.toDouble() * 1.6) {
            aimAtPredicted(target, yOffset = targetApexHeight * 0.65)
        } else {
            aimForClimb(target)
        }

        val currentSpeed = player.deltaMovement.length()
        val needClimbBoost = relY < targetApexHeight.toDouble() && player.deltaMovement.y < 0.75
        val needChaseBoost = horizDist > chaseBoostDistance.toDouble() && currentSpeed < minBoostSpeed.toDouble()
        if (hasRockets && (needClimbBoost || needChaseBoost || currentSpeed < minBoostSpeed.toDouble())) {
            tryFireRocket(force = false)
        }

        if (stageTicks > 120) {
            transitionTo(Stage.DIVE)
        }
    }

    private fun handleDiveStage(
        targets: List<LivingEntity>,
        primary: LivingEntity,
        relY: Double,
        horizDist: Double,
        effFall: Float,
        hasRockets: Boolean,
    ) {
        aimAtPredicted(primary, yOffset = primary.bbHeight * 0.62)

        // Optional rocket-assisted high-speed dive while still gliding above strip height
        if (diveRocketBoost && !diveBoostUsed && player.isFallFlying && hasRockets &&
            relY > unequipElytraHeight + 3.0 && horizDist <= diveRadius * 2.4
        ) {
            if (tryFireRocket(force = false)) {
                diveBoostUsed = true
            }
        }

        // Strip Elytra -> Chestplate once inside dive cylinder or below UnequipElytraHeight
        // so Minecraft accumulates genuine free-fall fallDistance for full Mace multiplier!
        val shouldStripElytra = isWearingElytra() && (
            horizDist <= diveRadius.toDouble() ||
                relY <= unequipElytraHeight.toDouble() ||
                stageTicks > 35
            )
        if (shouldStripElytra) {
            equipChestProtection(force = false)
        }

        // Pre-equip Mace on approach so weapon cooldown is ready for critical impact
        if (!player.isFallFlying && relY <= max(6.5, attackRange.toDouble() + 2.5)) {
            selectCombatWeapon(primary, effFall)
        }

        if (!player.isFallFlying && canReachAny(targets) && effFall >= minSmashFallDistance) {
            transitionTo(Stage.SMASH)
            executeSmash(targets, effFall)
            return
        }

        if (player.onGround() && stageTicks > 4) {
            restoreSelectedSlot()
            cycleCooldownLeft = cycleDelay
            transitionTo(Stage.IDLE)
        }
    }

    private fun handleSmashStage(
        targets: List<LivingEntity>,
        primary: LivingEntity,
        relY: Double,
        effFall: Float,
    ) {
        aimAtPredicted(primary, yOffset = primary.bbHeight * 0.55)

        if (!player.isFallFlying && canReachAny(targets) &&
            (effFall >= minSmashFallDistance || (groundFollowUp && player.onGround()))
        ) {
            executeSmash(targets, effFall)
        }

        // Check Wind Burst upward bounce right after landing a hit!
        if (windBurstRebound && player.deltaMovement.y > 0.42) {
            simulatedFallStartY = player.y
            transitionTo(Stage.REBOUND)
            return
        }

        if (player.onGround() || (relY < -2.5 && stageTicks > 8) || stageTicks > 16) {
            restoreSelectedSlot()
            cycleCooldownLeft = cycleDelay
            transitionTo(Stage.REBOUND)
        }
    }

    private fun handleReboundStage(
        target: LivingEntity,
        relY: Double,
        hasElytra: Boolean,
        hasRockets: Boolean,
    ) {
        aimAtPredicted(target, yOffset = target.bbHeight * 0.6)

        // Wind Burst propelled us high enough for another free-fall Mace chain without fireworks!
        if (!player.onGround() && windBurstRebound) {
            if (player.deltaMovement.y > 0.08) {
                // Still rising from Wind Burst
                if (restoreChestplate && isWearingElytra()) {
                    equipChestProtection(force = false)
                }
                return
            }
            if (relY >= minSmashFallDistance.toDouble() + 0.6) {
                transitionTo(Stage.DIVE)
                return
            }
            // Wind Burst peak was lower than desired apex -> deploy Elytra mid-air and rocket back up!
            if (autoElytra && hasElytra && hasRockets && relY < targetApexHeight * 0.65) {
                equipElytra()
                transitionTo(Stage.LAUNCH)
                return
            }
        }

        if (player.onGround() && cycleCooldownLeft <= 0) {
            restoreSelectedSlot()
            if (autoElytra && hasElytra && hasRockets) {
                transitionTo(Stage.LAUNCH)
            } else {
                transitionTo(Stage.IDLE)
            }
            return
        }

        if (stageTicks > 28) {
            transitionTo(Stage.IDLE)
        }
    }

    private fun executeSmash(targets: List<LivingEntity>, effFall: Float) {
        val now = System.currentTimeMillis()
        if (now < nextAttackMs) return

        val reachable = targets.filter { canReach(it) }
        if (reachable.isEmpty()) return

        val primary = reachable.first()
        if (!selectCombatWeapon(primary, effFall)) return

        if (rotate) {
            aimAtPredicted(primary, yOffset = primary.bbHeight * 0.55)
        }

        val toHit = if (multiTarget) reachable.take(maxTargets) else listOf(primary)
        for (entity in toHit) {
            attackEntity(entity, swingMode, keepSprint = true)
        }

        // Schedule next strike according to AttackFrequency (/s) + optional humanization jitter
        val baseIntervalMs = (1000.0 / attackFrequency.coerceAtLeast(0.5f)).roundToInt()
        val jitterFactor = if (frequencyJitter > 0f) {
            1.0 + Random.nextDouble(-frequencyJitter.toDouble(), frequencyJitter.toDouble())
        } else {
            1.0
        }
        nextAttackMs = now + max(35L, (baseIntervalMs * jitterFactor).toLong())
    }

    private fun transitionTo(next: Stage) {
        stage = next
        stageTicks = 0
        if (next == Stage.LAUNCH || next == Stage.CLIMB) {
            peakRelativeY = 0.0
        }
    }

    // --- Aiming & Prediction ---

    private fun aimForClimb(target: LivingEntity) {
        if (!rotate) return
        val predicted = predictPosition(target)
        val dx = predicted.x - player.x
        val dz = predicted.z - player.z
        val hDist = hypot(dx, dz)

        val yaw = if (hDist > 0.65) {
            Math.toDegrees(atan2(dz, dx)).toFloat() - 90f
        } else {
            player.yRot
        }

        // Blend pitch slightly shallower when chasing a distant moving player
        val chaseBlend = ((hDist - diveRadius) / max(4.0, chaseBoostDistance.toDouble())).coerceIn(0.0, 1.0).toFloat()
        val desiredPitch = Mth.lerp(chaseBlend * 0.45f, climbPitch, -24f).coerceIn(-88f, 88f)

        RotationManager.setRotationTarget(
            Rotation(yaw, desiredPitch),
            considerInventory = false,
            valueGroup = rotations,
            priority = Priority.IMPORTANT_FOR_USAGE_2,
            provider = this,
        )
    }

    private fun aimAtPredicted(target: LivingEntity, yOffset: Double) {
        if (!rotate) return
        val eye = player.eyePosition
        val predicted = predictPosition(target).add(0.0, yOffset, 0.0)
        val diff = predicted.subtract(eye)
        val hDist = hypot(diff.x, diff.z)
        if (hDist < 1.0e-4 && kotlin.math.abs(diff.y) < 1.0e-4) return

        val yaw = Math.toDegrees(atan2(diff.z, diff.x)).toFloat() - 90f
        val pitch = (-Math.toDegrees(atan2(diff.y, max(hDist, 1.0e-4)))).toFloat().coerceIn(-89.5f, 89.5f)

        RotationManager.setRotationTarget(
            Rotation(yaw, pitch),
            considerInventory = false,
            valueGroup = rotations,
            priority = Priority.IMPORTANT_FOR_USAGE_2,
            provider = this,
        )
    }

    private fun predictPosition(target: LivingEntity): Vec3 {
        if (leadPrediction <= 0.01f) return target.position()
        val vx = target.x - target.xo
        val vz = target.z - target.zo
        val vy = if (target.onGround()) 0.0 else (target.y - target.yo) * 0.5
        val dist = player.distanceTo(target).coerceIn(0f, 32f)
        val lookaheadTicks = (dist * 0.22 * leadPrediction).coerceIn(0.0, 10.0)
        return target.position().add(vx * lookaheadTicks, vy * lookaheadTicks, vz * lookaheadTicks)
    }

    // --- Firework Rocket Firing ---

    private fun tryFireRocket(force: Boolean): Boolean {
        val now = System.currentTimeMillis()
        val minIntervalMs = (1000.0 / fireworkFrequency.coerceAtLeast(0.2f)).toLong()
        if (!force && now - lastRocketMs < minIntervalMs) {
            return false
        }

        var rocketSlot = Slots.OffhandWithHotbar.findSlot(Items.FIREWORK_ROCKET)
        if (rocketSlot == null && searchInventory) {
            val invRocket = Slots.Inventory.findSlot(Items.FIREWORK_ROCKET)
            val destHotbar = findSpareHotbarSlot()
            if (invRocket != null && destHotbar != null && swapDelayLeft <= 0) {
                swapToHotbar(invRocket, destHotbar)
                rocketSlot = destHotbar
            }
        }

        val usableRocket = rocketSlot ?: return false
        useHotbarSlotOrOffhand(
            usableRocket,
            ticksUntilReset = 2,
            yRot = RotationManager.currentRotation?.yaw ?: player.rotation.yaw,
            xRot = RotationManager.currentRotation?.pitch ?: player.rotation.pitch,
        )
        lastRocketMs = now
        return true
    }

    // --- Equipment & Inventory Management ---

    private fun isWearingElytra(): Boolean =
        player.getItemBySlot(EquipmentSlot.CHEST).item == Items.ELYTRA && !isUselessBroken(player.getItemBySlot(EquipmentSlot.CHEST))

    private fun isUselessBroken(stack: ItemStack): Boolean =
        stack.isDamageableItem && stack.maxDamage > 0 && stack.damageValue >= stack.maxDamage - 1

    private fun findElytraSlot(): ItemSlot? {
        val pool = if (searchInventory) Slots.HotbarAndInventory else Slots.Hotbar
        return pool
            .filter { it.itemStack.item == Items.ELYTRA && !isUselessBroken(it.itemStack) }
            .maxByOrNull { it.itemStack.maxDamage - it.itemStack.damageValue }
    }

    private fun findChestplateSlot(): ItemSlot? {
        val pool = if (searchInventory) Slots.HotbarAndInventory else Slots.Hotbar
        return pool
            .filter { it.itemStack.isChestArmor && it.itemStack.item != Items.ELYTRA && !isUselessBroken(it.itemStack) }
            .maxByOrNull { estimateChestArmorValue(it.itemStack) }
    }

    private fun findFireworkSlot(): ItemSlot? {
        Slots.OffhandWithHotbar.findSlot(Items.FIREWORK_ROCKET)?.let { return it }
        return if (searchInventory) Slots.Inventory.findSlot(Items.FIREWORK_ROCKET) else null
    }

    private fun equipElytra() {
        if (isWearingElytra() || swapDelayLeft > 0) return
        val elytraSlot = findElytraSlot() ?: return
        swapArmorChestWith(elytraSlot)
    }

    private fun equipChestProtection(force: Boolean) {
        if (!isWearingElytra()) return
        if (!force && swapDelayLeft > 0) return

        val chestSlot = findChestplateSlot()
        if (chestSlot != null) {
            swapArmorChestWith(chestSlot)
            return
        }

        // No chestplate available: move Elytra into an empty inventory/hotbar slot so free-fall distance builds!
        val emptySlot = (if (searchInventory) Slots.Inventory.findSlot { it.isEmpty } else null)
            ?: Slots.Hotbar.findSlot { it.isEmpty }
        if (emptySlot != null) {
            swapArmorChestWith(emptySlot)
        }
    }

    private fun swapArmorChestWith(sourceSlot: ItemSlot) {
        val chestMenuSlot = ArmorItemSlot.CHEST.getIdForServer(null) ?: return
        when (sourceSlot) {
            is HotbarItemSlot -> {
                val hotbarIdx = sourceSlot.hotbarIndex ?: return
                interaction.handleContainerInput(0, chestMenuSlot, hotbarIdx, ContainerInput.SWAP, player)
                swapDelayLeft = swapCooldownTicks
            }
            is InventoryItemSlot -> {
                val invMenuSlot = sourceSlot.getIdForServer(null)
                interaction.handleContainerInput(0, invMenuSlot, 0, ContainerInput.PICKUP, player)
                interaction.handleContainerInput(0, chestMenuSlot, 0, ContainerInput.PICKUP, player)
                if (!player.containerMenu.carried.isEmpty) {
                    interaction.handleContainerInput(0, invMenuSlot, 0, ContainerInput.PICKUP, player)
                }
                swapDelayLeft = swapCooldownTicks
            }
            else -> Unit
        }
    }

    private fun findSpareHotbarSlot(): HotbarItemSlot? =
        Slots.Hotbar.findSlot { it.isEmpty }
            ?: Slots.Hotbar.firstOrNull {
                val item = it.itemStack.item
                item != Items.MACE && item != Items.ELYTRA && !it.itemStack.isChestArmor && !it.itemStack.`is`(ItemTags.AXES)
            }

    private fun swapToHotbar(invSlot: InventoryItemSlot, hotbarSlot: HotbarItemSlot) {
        val menuSlot = invSlot.getIdForServer(null)
        val hbIdx = hotbarSlot.hotbarIndex ?: return
        interaction.handleContainerInput(0, menuSlot, hbIdx, ContainerInput.SWAP, player)
        swapDelayLeft = swapCooldownTicks
    }

    private fun selectCombatWeapon(target: LivingEntity, effFall: Float): Boolean {
        // Optional shield break with Axe if target is actively blocking and we're close to low-fall impact
        if (autoShieldBreak && target.isBlocking && effFall < 7.0f) {
            val axeSlot = Slots.Hotbar.firstOrNull { it.itemStack.`is`(ItemTags.AXES) }
            if (axeSlot != null) {
                selectHotbar(axeSlot)
                return true
            }
        }

        if (!autoSwitchMace) {
            return player.mainHandItem.item == Items.MACE
        }

        var maceHotbar = Slots.Hotbar
            .filter { it.itemStack.item == Items.MACE }
            .maxByOrNull { scoreMace(it.itemStack, target) }

        if (maceHotbar == null && searchInventory) {
            val invMace = Slots.Inventory
                .filter { it.itemStack.item == Items.MACE }
                .maxByOrNull { scoreMace(it.itemStack, target) }
            val dest = findSpareHotbarSlot()
            if (invMace != null && dest != null && swapDelayLeft <= 0) {
                swapToHotbar(invMace, dest)
                maceHotbar = dest
            }
        }

        val chosen = maceHotbar ?: return player.mainHandItem.item == Items.MACE
        selectHotbar(chosen)
        return true
    }

    private fun selectHotbar(slot: HotbarItemSlot) {
        val idx = slot.hotbarIndex ?: return
        if (savedHotbarSlot == -1) {
            savedHotbarSlot = player.inventory.selectedSlot
        }
        player.inventory.selectedSlot = idx
        SilentHotbar.selectSlotSilently(this, slot, 3)
    }

    private fun restoreSelectedSlot() {
        if (!restoreWeaponSlot || savedHotbarSlot !in 0..8) {
            savedHotbarSlot = -1
            return
        }
        player.inventory.selectedSlot = savedHotbarSlot
        savedHotbarSlot = -1
    }

    private fun findBestMaceSlot(target: LivingEntity): ItemSlot? {
        val pool = if (searchInventory) Slots.HotbarAndInventory else Slots.Hotbar
        return pool
            .filter { it.itemStack.item == Items.MACE }
            .maxByOrNull { scoreMace(it.itemStack, target) }
    }

    private fun scoreMace(stack: ItemStack, target: LivingEntity): Float {
        if (stack.item != Items.MACE) return -1f
        val wind = stack.getEnchantment(Enchantments.WIND_BURST)
        val breach = stack.getEnchantment(Enchantments.BREACH)
        val density = stack.getEnchantment(Enchantments.DENSITY)
        val armorScore = target.armorValue.toFloat()

        return when (macePreference) {
            MacePreference.WIND_BURST -> wind * 100f + breach * 15f + density * 12f
            MacePreference.BREACH -> breach * 100f + wind * 25f + density * 10f
            MacePreference.DENSITY -> density * 100f + wind * 25f + breach * 10f
            MacePreference.SMART -> {
                val armorWeight = if (armorScore >= 12f) breach * 32f + density * 14f else density * 28f + breach * 14f
                val windWeight = if (windBurstRebound) wind * 38f else wind * 12f
                10f + armorWeight + windWeight
            }
        }
    }

    private fun estimateChestArmorValue(stack: ItemStack): Int {
        val prot = stack.getEnchantment(Enchantments.PROTECTION) * 4
        val unbreaking = stack.getEnchantment(Enchantments.UNBREAKING)
        val hasEquip = if (stack.has(DataComponents.EQUIPPABLE)) 10 else 0
        val materialBonus = when (stack.item) {
            Items.NETHERITE_CHESTPLATE -> 100
            Items.DIAMOND_CHESTPLATE -> 80
            Items.IRON_CHESTPLATE -> 60
            Items.CHAINMAIL_CHESTPLATE, Items.GOLDEN_CHESTPLATE, Items.COPPER_CHESTPLATE -> 45
            else -> 25
        }
        return materialBonus + prot + unbreaking + hasEquip
    }

    // --- Target Discovery & Physics Helpers ---

    private fun collectTargets(): List<LivingEntity> {
        val rangeSq = (targetRange * targetRange).toDouble()
        return world.entitiesForRendering()
            .filterIsInstance<LivingEntity>()
            .filter { entity ->
                entity !== player &&
                    entity.isAlive &&
                    (!targetPlayersOnly || entity is Player) &&
                    entity.shouldBeAttacked() &&
                    player.squaredBoxedDistanceTo(entity) <= rangeSq &&
                    (throughWalls || player.hasLineOfSight(entity))
            }
            .sortedWith(
                compareBy<LivingEntity> { entity ->
                    // Prefer players & closer horizontal distance
                    val playerBias = if (entity is Player) 0.0 else 1000.0
                    playerBias + horizontalDistanceTo(entity)
                }.thenBy { it.health }
            )
    }

    private fun effectiveFallDistance(): Float {
        val vanillaFall = player.fallDistance.toFloat()
        val simFall = if (!simulatedFallStartY.isNaN()) {
            max(0.0, simulatedFallStartY - player.y).toFloat()
        } else {
            0f
        }
        return max(vanillaFall, min(simFall, vanillaFall + 1.5f))
    }

    private fun horizontalDistanceTo(entity: LivingEntity): Double =
        hypot(entity.x - player.x, entity.z - player.z)

    private fun canReach(entity: LivingEntity): Boolean =
        player.boxedDistanceTo(entity) <= attackRange.toDouble() &&
            (throughWalls || player.hasLineOfSight(entity))

    private fun canReachAny(targets: List<LivingEntity>): Boolean =
        targets.any { canReach(it) }
}
