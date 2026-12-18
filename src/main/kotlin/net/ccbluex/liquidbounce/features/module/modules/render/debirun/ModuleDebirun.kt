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
package net.ccbluex.liquidbounce.features.module.modules.render.debirun

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.AttackEntityEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.events.WorldRenderEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories

/**
 * Debirun Shoulder Companion (`德比伦肩宠` — protagonist of *Devil Connection* / 恶魔连结).
 *
 * Hand-written shoulder companion using official HD animated *Devil Connection* artwork:
 *   - `Normal` (`刚开局的德比伦`): starting mana-depleted chibi Debirun flapping on the player's shoulder,
 *   - `Magical` (`通关后有魔力的德比伦`): post-clear full-mana true-form Debirun (`デカでび` / 贝尔芬格)
 *     surrounded by swirling pink & mint Emotional-Mana aura and floating 4-point magical stars,
 *   - `NeoMana` (`超魔力神化德比伦`): overflowing cosmic mana form (`ネオでびるん`),
 *   - `OfficialHD` (`官方超清立绘`): ultra-crisp official Evil-Eye keyart.
 */
object ModuleDebirun : ClientModule(
    name = "Debirun",
    category = ModuleCategories.RENDER,
    aliases = listOf("DebirunShoulder", "Devilun", "DevilConnection", "德比伦", "德比伦肩宠", "恶魔连结"),
) {

    enum class DebirunForm(override val tag: String, val hasMagicalAura: Boolean) : Tagged {
        NORMAL("Normal", false),
        MAGICAL("Magical", true),
        NEO_MANA("NeoMana", true),
        OFFICIAL_HD("OfficialHD", false),
    }

    enum class ShoulderSide(override val tag: String, val sign: Float) : Tagged {
        RIGHT("Right", 1.0f),
        LEFT("Left", -1.0f),
    }

    val form by enumChoice("State", DebirunForm.NORMAL)
    val shoulder by enumChoice("Shoulder", ShoulderSide.RIGHT)
    val scale by float("Scale", 0.58f, 0.25f..1.50f)
    val animSpeed by float("AnimSpeed", 1.0f, 0.25f..2.5f, "x")
    val followSmoothness by float("FollowSmooth", 12.0f, 3.0f..28.0f)
    val hoverBob by float("HoverBob", 100f, 0f..200f, "%")
    val offsetSide by float("ShoulderOffsetX", 0.48f, 0.20f..1.10f, "m")
    val offsetHeight by float("ShoulderOffsetY", 1.56f, 1.00f..2.30f, "m")
    val offsetBack by float("ShoulderOffsetZ", -0.06f, -0.60f..0.60f, "m")

    val magicalAura by boolean("MagicalAura", true)
    val auraIntensity by float("AuraIntensity", 100f, 0f..200f, "%")
        .visibleWhen { magicalAura }

    val showInFirstPerson by boolean("ShowInFirstPerson", true)
    val firstPersonScale by float("FirstPersonScale", 86f, 40f..180f, "px")
        .visibleWhen { showInFirstPerson }
    val firstPersonMarginX by float("FirstPersonMarginX", 18f, 0f..240f, "px")
        .visibleWhen { showInFirstPerson }
    val firstPersonMarginY by float("FirstPersonMarginY", 26f, 0f..240f, "px")
        .visibleWhen { showInFirstPerson }
    val mirrorFacing by boolean("MirrorOnLeft", true)

    override val tag: String
        get() = form.tag

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        DebirunRenderer.reset()
    }

    @Suppress("unused")
    private val attackHandler = handler<AttackEntityEvent> {
        DebirunRenderer.onPlayerAttack()
    }

    @Suppress("unused")
    private val worldRenderHandler = handler<WorldRenderEvent> { event ->
        DebirunRenderer.renderWorld(event)
    }

    @Suppress("unused")
    private val overlayRenderHandler = handler<OverlayRenderEvent> { event ->
        DebirunRenderer.renderFirstPersonOverlay(event.context)
    }

    override fun onEnabled() {
        DebirunRenderer.reset()
    }

    override fun onDisabled() {
        DebirunRenderer.reset()
    }

}
