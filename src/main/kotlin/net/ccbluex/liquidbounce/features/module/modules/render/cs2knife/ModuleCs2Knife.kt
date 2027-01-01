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

package net.ccbluex.liquidbounce.features.module.modules.render.cs2knife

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
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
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

/**
 * CS:GO / CS2 Knife module faithfully restoring all 10 knives from `CS2 Knifes Pack v1.0.1`:
 * - Exact Bedrock Geo 3D models, per-face HD UV textures (plus M9 variants), cube rotations & inflate
 * - Exact linear + Catmull-Rom keyframe animations (`draw`, rare `draw_1`, `inspect`, rare `inspect_1`/`inspect_2`,
 *   `melee_1`/`melee_2`/`melee_3`, `static_idle` + Classic Knife alternating `static_idle_1`)
 * - Exact TACZ `idle_view` first-person camera framing & animated Minecraft player skin arms (Slim & Classic + sleeves)
 * - Exact timed OGG sound effects from the pack
 * - Exact third-person hand transforms
 */
object ModuleCs2Knife : ClientModule("CS2Knife", ModuleCategories.RENDER) {

    enum class ReplaceTarget(override val tag: String) : Tagged {
        SWORDS("Swords"),
        WEAPONS("Weapons"),
        SWORDS_AND_EMPTY("SwordsAndEmpty"),
        ALL_ITEMS("AllItems"),
        ALWAYS("Always"),
    }

    private val knife by enumChoice("Knife", Cs2KnifeType.BUTTERFLY)
    private val m9Skin by enumChoice("M9Skin", Cs2M9Skin.DEFAULT)
    private val replaceTarget by enumChoice("Replace", ReplaceTarget.SWORDS)
    private val inspectKey by key("InspectKey", InputConstants.KEY_R)
    private val rightClickHeavyStab by boolean("RightClickHeavyStab", true)
    private val sound by boolean("Sound", true)
    private val soundVolume by float("SoundVolume", 0.85f, 0.0f..2.0f)
    private val showHands by boolean("ShowHands", true)
    private val hideOffhand by boolean("HideOffhand", true)
    private val thirdPerson by boolean("ThirdPerson", true)
    private val leftHanded by boolean("LeftHanded", false)
    private val animationSpeed by float("AnimationSpeed", 1.0f, 0.25f..2.5f)
    private val sway by float("Sway", 1.0f, 0.0f..2.0f)

    private object Viewmodel : ValueGroup("Viewmodel") {
        val scale by float("Scale", 1.0f, 0.5f..1.6f)
        val offsetX by float("OffsetX", 0.0f, -0.5f..0.5f)
        val offsetY by float("OffsetY", 0.0f, -0.5f..0.5f)
        val offsetZ by float("OffsetZ", 0.0f, -0.5f..0.5f)
    }

    init {
        tree(Viewmodel)
    }

    private val stateMachine = Cs2KnifeStateMachine()
    private var activeKnifeType: Cs2KnifeType? = null
    private var lastSelectedSlot: Int = -1
    private var wasHoldingMatch: Boolean = false
    private var lastAttackTriggerMs: Long = 0L

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L

    override fun onEnabled() {
        super.onEnabled()
        activeKnifeType = null
        lastSelectedSlot = -1
        wasHoldingMatch = false
        lastAttackTriggerMs = 0L
        val local = mc.player
        if (local != null && matchesItem(local.mainHandItem)) {
            ensureKnifeLoadedAndSync(triggerDraw = true)
            lastSelectedSlot = local.inventory.selectedSlot
            wasHoldingMatch = true
        }
    }

    override fun onDisabled() {
        activeKnifeType = null
        lastSelectedSlot = -1
        wasHoldingMatch = false
        super.onDisabled()
    }

    fun matchesItem(stack: ItemStack): Boolean = when (replaceTarget) {
        ReplaceTarget.SWORDS -> !stack.isEmpty && stack.isSword
        ReplaceTarget.WEAPONS -> !stack.isEmpty && (stack.isSword || stack.isAxe)
        ReplaceTarget.SWORDS_AND_EMPTY -> stack.isEmpty || stack.isSword
        ReplaceTarget.ALL_ITEMS -> !stack.isEmpty
        ReplaceTarget.ALWAYS -> true
    }

    private fun isHoldingMatchingKnife(): Boolean {
        val local = mc.player ?: return false
        return matchesItem(local.mainHandItem)
    }

    private fun ensureKnifeLoadedAndSync(triggerDraw: Boolean): LoadedCs2Knife? {
        val desired = knife
        val loaded = Cs2KnifeRenderer.getOrLoad(desired) ?: return null
        if (activeKnifeType != desired) {
            activeKnifeType = desired
            stateMachine.resetForKnife(desired, loaded.animations, triggerDraw, sound, soundVolume)
        } else if (triggerDraw) {
            stateMachine.triggerDraw(loaded.animations, sound, soundVolume)
        }
        return loaded
    }

    private fun triggerAttackLeftDebounced() {
        if (!running || !isHoldingMatchingKnife()) return
        val now = nowMs()
        if (now - lastAttackTriggerMs < 110L) return
        lastAttackTriggerMs = now
        val loaded = ensureKnifeLoadedAndSync(triggerDraw = false) ?: return
        stateMachine.triggerAttackLeft(loaded.animations, sound, soundVolume)
    }

    private fun triggerAttackRightDebounced() {
        if (!running || !rightClickHeavyStab || !isHoldingMatchingKnife()) return
        val now = nowMs()
        if (now - lastAttackTriggerMs < 140L) return
        lastAttackTriggerMs = now
        val loaded = ensureKnifeLoadedAndSync(triggerDraw = false) ?: return
        stateMachine.triggerAttackRight(loaded.animations, sound, soundVolume)
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        activeKnifeType = null
        lastSelectedSlot = -1
        wasHoldingMatch = false
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        val local = mc.player
        if (local == null || mc.level == null) {
            wasHoldingMatch = false
            lastSelectedSlot = -1
            return@handler
        }

        val slot = local.inventory.selectedSlot
        val holding = matchesItem(local.mainHandItem)

        if (holding) {
            val switchedIntoKnife = !wasHoldingMatch || (lastSelectedSlot != -1 && slot != lastSelectedSlot)
            val modelSwitched = activeKnifeType != knife
            if (switchedIntoKnife || modelSwitched) {
                ensureKnifeLoadedAndSync(triggerDraw = true)
            }
        }

        lastSelectedSlot = slot
        wasHoldingMatch = holding
    }

    @Suppress("unused")
    private val keyHandler = handler<KeyboardKeyEvent> { event ->
        if (!event.isPressed || event.screen != null || mc.gui.screen() != null) return@handler
        if (inspectKey == InputConstants.UNKNOWN) return@handler
        if (event.key != inspectKey) return@handler
        if (!isHoldingMatchingKnife()) return@handler

        val loaded = ensureKnifeLoadedAndSync(triggerDraw = false) ?: return@handler
        stateMachine.triggerInspect(loaded.animations, sound, soundVolume)
    }

    @Suppress("unused")
    private val mouseHandler = handler<MouseButtonEvent> { event ->
        if (!event.isPressed || event.screen != null || mc.gui.screen() != null) return@handler
        if (!isHoldingMatchingKnife()) return@handler

        if (inspectKey != InputConstants.UNKNOWN && event.key == inspectKey) {
            val loaded = ensureKnifeLoadedAndSync(triggerDraw = false) ?: return@handler
            stateMachine.triggerInspect(loaded.animations, sound, soundVolume)
            return@handler
        }

        when {
            event.isLeftButton -> triggerAttackLeftDebounced()
            event.isRightButton && rightClickHeavyStab -> triggerAttackRightDebounced()
        }
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> { event ->
        if (event.isCancelled) return@handler
        triggerAttackLeftDebounced()
    }

    @Suppress("unused")
    private val packetHandler = handler<PacketEvent> { event ->
        if (event.isCancelled || event.origin != TransferOrigin.OUTGOING) return@handler
        if (event.packet is ServerboundPunchPacket) {
            mc.execute {
                if (running) triggerAttackLeftDebounced()
            }
        }
    }

    /**
     * Hook called from `MixinCs2KnifeFirstPerson` at the head of
     * `FirstPersonHandsAndItemsRenderer.submitHandsWithItems(...)`.
     *
     * @return `true` if the CS2 knife handled rendering and vanilla first-person hands should be skipped.
     */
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

        val loaded = ensureKnifeLoadedAndSync(triggerDraw = false) ?: return false
        stateMachine.update(loaded.animations, animationSpeed, sound, soundVolume)

        val swayX = (state.viewXRot - state.xBob) * 0.1f * sway
        val swayY = (state.viewYRot - state.yBob) * 0.1f * sway
        val skinTexture = avatar.skin.body().texturePath()
        val isSlim = avatar.skin.model() == PlayerModelType.SLIM
        val knifeTexture = loaded.type.resolveTexture(m9Skin)

        Cs2KnifeRenderer.renderFirstPerson(
            loaded = loaded,
            stateMachine = stateMachine,
            knifeTexture = knifeTexture,
            skinTexture = skinTexture,
            isSlimSkin = isSlim,
            showHands = showHands,
            showRightSleeve = avatar.showRightSleeve,
            showLeftSleeve = avatar.showLeftSleeve,
            playerInvisible = avatar.isInvisible,
            leftHanded = leftHanded,
            swayXDeg = swayX,
            swayYDeg = swayY,
            offsetX = Viewmodel.offsetX,
            offsetY = Viewmodel.offsetY,
            offsetZ = Viewmodel.offsetZ,
            viewmodelScale = Viewmodel.scale,
            poseStack = poseStack,
            collector = collector,
            lightCoords = avatar.lightCoords,
        )

        return true
    }

    @JvmStatic
    fun shouldSuppressVanillaOffhand(state: FirstPersonHandsAndItemsRenderState): Boolean =
        hideOffhand || state.offHandItem.isEmpty

    /**
     * Hook called from `MixinItemInHandLayer` for third-person rendering of the local player's held knife.
     *
     * @return `true` if the CS2 knife rendered in place of the vanilla item.
     */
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
        if (entity !== local) return false
        if (itemStack.isEmpty || !matchesItem(itemStack)) return false

        val loaded = Cs2KnifeRenderer.getOrLoad(knife) ?: return false
        val knifeTexture = loaded.type.resolveTexture(m9Skin)
        Cs2KnifeRenderer.renderThirdPerson(
            loaded = loaded,
            knifeTexture = knifeTexture,
            arm = arm,
            poseStack = poseStack,
            collector = collector,
            lightCoords = lightCoords,
        )
        return true
    }
}
