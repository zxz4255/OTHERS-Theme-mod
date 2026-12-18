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
@file:Suppress("MagicNumber")

package net.ccbluex.liquidbounce.features.module.modules.render.deltaknife

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.vertex.PoseStack
import net.ccbluex.liquidbounce.config.types.group.ValueGroup
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.KeyboardKeyEvent
import net.ccbluex.liquidbounce.event.events.MouseButtonEvent
import net.ccbluex.liquidbounce.event.events.PacketEvent
import net.ccbluex.liquidbounce.event.events.TransferOrigin
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.misc.SelfDestruct.isDestructed
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.item.isAxe
import net.ccbluex.liquidbounce.utils.item.isSword
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState
import net.minecraft.client.renderer.state.level.PlayerRenderState
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.player.PlayerModelType
import net.minecraft.world.item.ItemStack
import kotlin.math.hypot

/**
 * Delta Force (`三角洲行动`) `w01` **"重塑" (Reshape)** Melee Knife Module (`ModuleDeltaKnife`).
 *
 * Bundled 100% internally (`first_person.bin`, `world.bin`, `animations.bin`,
 * `third_person_animations.bin`, `hands.bin`, `camera.bin`, `playback.json`, `effects.json`,
 * 6 HD PBR/energy/screen textures, and all 42 `.ogg` sound samples):
 * - Hardware-skinned 5-sampler PBR metallic blade (`mra.png` + DX `normal.png` + thin-film iridescence)
 * - Scrolling cyber-energy veins (`energy_pattern.png` + `special_mask.png`) & sweeping cyan scanline (`ScanManualProgress`)
 * - Animated scrolling cyber-HUD screen (`screen02.png` + `ScreenEmissiveStr` curve)
 * - Articulated 2-segment Minecraft player skin arms (`RBH2` `hands.bin` retargeting, Classic & Slim + sleeves)
 * - Full `equip` / `equip_special`, `attack1 -> attack2 -> attack3` combo, `walk`/`run`/`sprint` locomotion,
 *   and 13.67s `inspect` transformation flourish with frame-accurate `.ogg` audio & `stopOnSequenceExit`.
 */
object ModuleDeltaKnife : ClientModule(
    name = "DeltaKnife",
    category = ModuleCategories.RENDER,
    aliases = listOf("WeaponModel", "ReshapeKnife", "BlockDeltaKnife"),
) {

    enum class ReplaceTarget(override val tag: String) : Tagged {
        SWORDS("Swords"),
        WEAPONS("Weapons"),
        SWORDS_AND_EMPTY("SwordsAndEmpty"),
        ALL_ITEMS("AllItems"),
        ALWAYS("Always"),
    }

    private val replaceTarget by enumChoice("Replace", ReplaceTarget.WEAPONS)
    private val inspectKey by key("InspectKey", InputConstants.KEY_Y)
    private val alwaysSpecialEquip by boolean("AlwaysSpecialEquip", false)
    private val specialEquipChance by float("SpecialEquipChance", 0.35f, 0.0f..1.0f)
    private val locomotionAnim by boolean("LocomotionAnim", true)
    private val metallicPbr by boolean("MetallicPBR", true)
    private val cyberEnergy by boolean("CyberEnergy", true)
    private val iridescence by float("Iridescence", 1.0f, 0.0f..1.5f)
    private val enchantGlint by boolean("EnchantGlint", true)
    private val glintStrength by float("GlintStrength", 0.85f, 0.1f..1.5f, "x")
    private val cameraMotion by float("CameraMotion", 0.55f, 0.0f..1.5f, "x")
    private val sound by boolean("Sound", true)
    private val soundVolume by float("SoundVolume", 0.85f, 0.0f..1.5f, "x")
    private val showHands by boolean("ShowHands", true)
    private val showLeftArm by boolean("ShowLeftArm", true)
    private val hideOffhand by boolean("HideOffhand", true)
    private val thirdPerson by boolean("ThirdPerson", true)
    private val leftHanded by boolean("LeftHanded", false)
    private val weaponScale by float("WeaponScale", 1.0f, 0.5f..1.8f, "x")
    private val handScale by float("HandScale", 1.0f, 0.6f..1.5f, "x")
    private val animationSpeed by float("AnimationSpeed", 1.0f, 0.4f..2.2f, "x")
    private val attackLimitCps by int("AttackLimit", 20, 1..20, " CPS")
    private val sway by float("Sway", 0.85f, 0.0f..2.0f)

    private object Viewmodel : ValueGroup("Viewmodel") {
        val offsetX by float("OffsetX", 0.0f, -0.5f..0.5f)
        val offsetY by float("OffsetY", 0.0f, -0.5f..0.5f)
        val offsetZ by float("OffsetZ", 0.0f, -0.5f..0.5f)
    }

    init {
        tree(Viewmodel)
    }

    override val tag: String
        get() = "w01 重塑"

    override val running: Boolean
        get() = super.running && inGame && !isDestructed

    private val stateMachine = DeltaKnifeStateMachine()
    private var lastSelectedSlot = -1
    private var wasHoldingMatch = false
    private var lastAttackTriggerMs = 0L

    fun matchesItem(stack: ItemStack): Boolean = when (replaceTarget) {
        ReplaceTarget.SWORDS -> !stack.isEmpty && stack.isSword
        ReplaceTarget.WEAPONS -> !stack.isEmpty && (stack.isSword || stack.isAxe)
        ReplaceTarget.SWORDS_AND_EMPTY -> stack.isEmpty || stack.isSword
        ReplaceTarget.ALL_ITEMS -> !stack.isEmpty
        ReplaceTarget.ALWAYS -> true
    }

    private fun isHoldingMatch(): Boolean {
        val p = mc.player ?: return false
        if (p.isSpectator) return false
        return matchesItem(p.mainHandItem)
    }

    override fun onEnabled() {
        val p = mc.player
        lastSelectedSlot = p?.inventory?.selectedSlot ?: -1
        wasHoldingMatch = false
        stateMachine.reset()
        if (p != null && isHoldingMatch()) {
            val loaded = DeltaKnifeRenderer.getOrLoadWeapon()
            if (loaded != null) {
                wasHoldingMatch = true
                stateMachine.triggerEquip(loaded, specialEquipChance, alwaysSpecialEquip, sound, soundVolume)
            }
        }
    }

    override fun onDisabled() {
        stateMachine.reset()
        wasHoldingMatch = false
        lastSelectedSlot = -1
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        stateMachine.reset()
        wasHoldingMatch = false
        lastSelectedSlot = -1
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val p = mc.player ?: return@handler
        val holding = isHoldingMatch()
        val slot = p.inventory.selectedSlot

        if (holding) {
            val loaded = DeltaKnifeRenderer.getOrLoadWeapon() ?: return@handler
            if (!wasHoldingMatch || slot != lastSelectedSlot) {
                stateMachine.triggerEquip(loaded, specialEquipChance, alwaysSpecialEquip, sound, soundVolume)
            }
        } else if (wasHoldingMatch) {
            DeltaKnifeSoundRegistry.stopSequenceSounds()
        }

        lastSelectedSlot = slot
        wasHoldingMatch = holding
    }

    @Suppress("unused")
    private val keyHandler = handler<KeyboardKeyEvent> { event ->
        if (!event.isPressed || event.screen != null || mc.gui.screen() != null) return@handler
        if (inspectKey == InputConstants.UNKNOWN || event.key != inspectKey) return@handler
        if (!isHoldingMatch()) return@handler
        val loaded = DeltaKnifeRenderer.getOrLoadWeapon() ?: return@handler
        stateMachine.triggerInspect(loaded, sound, soundVolume)
    }

    @Suppress("unused")
    private val mouseHandler = handler<MouseButtonEvent> { event ->
        if (!event.isPressed || event.screen != null || mc.gui.screen() != null) return@handler
        if (!isHoldingMatch()) return@handler

        if (inspectKey != InputConstants.UNKNOWN && event.key == inspectKey) {
            val loaded = DeltaKnifeRenderer.getOrLoadWeapon() ?: return@handler
            stateMachine.triggerInspect(loaded, sound, soundVolume)
            return@handler
        }

        if (event.isLeftButton) {
            triggerAttackDebounced()
        }
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        if (!event.isCancelled) {
            triggerAttackDebounced()
        }
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (event.isCancelled || event.origin != TransferOrigin.OUTGOING) return@handler
        if (event.packet is ServerboundPunchPacket) {
            mc.execute {
                if (running) triggerAttackDebounced()
            }
        }
    }

    private fun triggerAttackDebounced() {
        if (!isHoldingMatch()) return
        val now = System.currentTimeMillis()
        if (now - lastAttackTriggerMs < 45L) return
        lastAttackTriggerMs = now
        val loaded = DeltaKnifeRenderer.getOrLoadWeapon() ?: return
        stateMachine.triggerAttack(loaded, attackLimitCps, sound, soundVolume)
    }

    @JvmStatic
    fun renderFirstPerson(
        poseStack: PoseStack,
        collector: SubmitNodeCollector,
        playerState: PlayerRenderState,
        state: FirstPersonHandsAndItemsRenderState,
    ): Boolean {
        if (!running) return false
        val avatar = playerState.avatarRenderState ?: return false
        if (state.isScoping) return false
        if (state.handRenderSelection == null || !state.handRenderSelection.renderMainHand) return false
        if (!matchesItem(state.mainHandItem)) return false

        val loaded = DeltaKnifeRenderer.getOrLoadWeapon() ?: return false
        val p = mc.player
        val horizSpeed = if (p != null) hypot(p.x - p.xo, p.z - p.zo).toFloat() else 0f
        val sprinting = p?.isSprinting == true
        val inWater = p?.isInWater == true

        val handPose = stateMachine.evaluate(
            weapon = loaded,
            speed = animationSpeed,
            playSounds = sound,
            volume = soundVolume,
            locomotionAnim = locomotionAnim,
            horizontalSpeed = horizSpeed,
            sprinting = sprinting,
            inWater = inWater,
            cameraMotionStrength = cameraMotion,
        )

        val swayX = (state.viewXRot - state.xBob) * 0.1f * sway
        val swayY = (state.viewYRot - state.yBob) * 0.1f * sway
        val skinTexture = avatar.skin.body().texturePath()
        val isSlim = avatar.skin.model() == PlayerModelType.SLIM
        val glintVal = if (enchantGlint && state.mainHandItem.hasFoil()) glintStrength else 0.0f

        DeltaKnifeRenderer.recordFirstPersonAndSubmitArms(
            weapon = loaded,
            handPose = handPose,
            stateMachine = stateMachine,
            skinTexture = skinTexture,
            isSlimSkin = isSlim,
            showHands = showHands,
            showLeftArm = showLeftArm,
            showRightSleeve = avatar.showRightSleeve,
            showLeftSleeve = avatar.showLeftSleeve,
            playerInvisible = avatar.isInvisible,
            leftHanded = leftHanded,
            swayXDeg = swayX,
            swayYDeg = swayY,
            offsetX = Viewmodel.offsetX,
            offsetY = Viewmodel.offsetY,
            offsetZ = Viewmodel.offsetZ,
            weaponScale = weaponScale,
            handScale = handScale,
            metallic = metallicPbr,
            cyberEnergy = cyberEnergy,
            iridescence = iridescence,
            glintStrength = glintVal,
            poseStack = poseStack,
            collector = collector,
            lightCoords = avatar.lightCoords,
        )

        return true
    }

    @JvmStatic
    fun shouldSuppressVanillaOffhand(state: FirstPersonHandsAndItemsRenderState): Boolean =
        hideOffhand || state.offHandItem.isEmpty

    @JvmStatic
    fun renderThirdPerson(
        entity: Entity?,
        itemStack: ItemStack,
        arm: HumanoidArm,
        poseStack: PoseStack,
        collector: SubmitNodeCollector,
        lightCoords: Int,
    ): Boolean {
        if (!running || !thirdPerson) return false
        val local = mc.player ?: return false
        if (entity !== local || local.isInvisible) return false
        if (itemStack.isEmpty || !matchesItem(itemStack)) return false
        // Only replace main-hand weapon in third person
        if (arm != local.mainArm) return false

        val loaded = DeltaKnifeRenderer.getOrLoadWeapon() ?: return false
        DeltaKnifeRenderer.renderThirdPerson(
            weapon = loaded,
            clipName = stateMachine.currentClip,
            elapsedSec = stateMachine.currentElapsedSeconds(animationSpeed),
            weaponScale = weaponScale,
            arm = arm,
            poseStack = poseStack,
            collector = collector,
            lightCoords = lightCoords,
        )
        return true
    }
}
