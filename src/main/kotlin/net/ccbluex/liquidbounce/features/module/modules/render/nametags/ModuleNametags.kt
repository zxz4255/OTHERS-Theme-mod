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
package net.ccbluex.liquidbounce.features.module.modules.render.nametags

import net.ccbluex.fastutil.Pool
import net.ccbluex.fastutil.enumSetAllOf
import net.ccbluex.fastutil.enumSetOf
import net.ccbluex.liquidbounce.config.types.CurveValue.Axis.Companion.axis
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.OverlayRenderEvent
import net.ccbluex.liquidbounce.event.events.PerspectiveEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleCombineMobs
import net.ccbluex.liquidbounce.features.module.modules.render.pharos.ModulePharosHud
import net.ccbluex.liquidbounce.render.FontManager
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.combat.Targets
import net.ccbluex.liquidbounce.utils.combat.shouldBeShown
import net.ccbluex.liquidbounce.utils.entity.RenderedEntities
import net.ccbluex.liquidbounce.utils.kotlin.EventPriorityConvention.FIRST_PRIORITY
import net.ccbluex.liquidbounce.utils.render.entity
import net.ccbluex.liquidbounce.utils.render.isCustom
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import org.joml.Vector2f

/**
 * Nametags module
 *
 * Makes entity name tags more visible and adds useful information.
 */
object ModuleNametags : ClientModule("Nametags", ModuleCategories.RENDER) {

    init {
        tree(NametagTextFormatter)
        tree(NametagEquipment)
    }

    val entities by multiEnumChoice(
        "Entities",
        default = enumSetOf(
            Targets.PLAYERS,
            Targets.FRIENDS,
            Targets.HOSTILE,
            Targets.ANGERABLE,
            Targets.WATER_CREATURE,
            Targets.PASSIVE,
            Targets.INVISIBLE,
        ),
        choices = enumSetAllOf(),
    ).onChanged { _ ->
        if (running && inGame) {
            collectAndSortNametagsToRender()
        }
    }

    internal val borderWidth by float("BorderWidth", 1f, 0f..8f)
    internal val backgroundRadius by float("BackgroundRadius", 2f, 0f..16f)
    internal val scale = curve(
        "Scale",
        mutableListOf(Vector2f(0f, 1f), Vector2f(200f, 1f)),
        xAxis = "Distance" axis 0f..200f,
        yAxis = "Scale" axis 0.25f..4f,
    )

    val fontRenderer
        get() = FontManager.FONT_RENDERER

    private val nametagPool = Pool(::NametagRenderState, NametagRenderState::reset)

    private val nametagsToRender = mutableListOf<NametagRenderState>()

    fun shouldRenderEntity(entity: Entity?): Boolean {
        return entity is LivingEntity && entity.shouldBeShown(entities)
    }

    override fun onDisabled() {
        nametagPool.recycleAll(nametagsToRender)
        nametagsToRender.clear()
    }

    override fun onEnabled() {
        if (inGame) {
            collectAndSortNametagsToRender()
        }
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent>(priority = FIRST_PRIORITY) {
        if (inGame) {
            collectAndSortNametagsToRender(trackCombineMobs = true)
        }
    }

    @Suppress("unused")
    private val perspectiveHandler = handler<PerspectiveEvent> {
        if (inGame && Targets.SELF in entities) {
            collectAndSortNametagsToRender()
        }
    }

    @Suppress("unused")
    private val worldHandler = handler<WorldChangeEvent> {
        nametagPool.recycleAll(nametagsToRender)
        nametagsToRender.clear()
    }

    @Suppress("unused")
    private val overlayRenderHandler = handler<OverlayRenderEvent>(priority = FIRST_PRIORITY) { event ->
        if (ModulePharosHud.shouldOverrideOtherNametags()) {
            return@handler
        }
        if (nametagsToRender.isEmpty()) {
            return@handler
        }

        event.context.drawNametags(event.tickDelta)
    }

    private fun GuiGraphicsExtractor.drawNametags(tickDelta: Float) {
        for (nametagInfo in nametagsToRender) {
            val (x, y) = nametagInfo.calculateScreenPos(tickDelta) ?: continue

            drawNametag(nametagInfo, x, y)
        }
    }

    /**
     * Collects all entities that should be rendered, gets the screen position, where the name tag should be displayed,
     * add what should be rendered ([NametagRenderState]). The nametags are sorted in order of rendering.
     */
    private fun collectAndSortNametagsToRender(trackCombineMobs: Boolean = false) {
        nametagPool.recycleAll(nametagsToRender)
        nametagsToRender.clear()
        val level = mc.level ?: return
        val cameraPos = mc.gameRenderer.mainCamera().position()
        val shouldCheckCombineMobs = trackCombineMobs && ModuleCombineMobs.running && !RenderedEntities.running
        for (entity in level.entitiesForRendering()) {
            if (entity !is LivingEntity || !shouldRenderEntity(entity)) {
                continue
            }
            if (shouldCheckCombineMobs && ModuleCombineMobs.trackEntity(entity, true)) {
                continue
            }
            val distance = cameraPos.distanceTo(entity.position()).toFloat()
            val scale = scale.transform(distance)
            if (scale > 0.01f) {
                val nametag = nametagPool.borrow()
                nametag.update(entity, scale, distance)
                nametagsToRender += nametag
            }
        }
        nametagsToRender.sortWith(NAMETAG_COMPARATOR)
    }

    private val NAMETAG_COMPARATOR: Comparator<NametagRenderState> =
        Comparator { a, b -> a.distance compareTo b.distance }

    fun shouldRenderVanillaNametag(state: EntityRenderState): Boolean {
        val ent = state.entity ?: return true
        if (state.isCustom) return true
        if (running && shouldRenderEntity(ent)) return false
        if (ModulePharosHud.shouldSuppressVanillaNametag(ent)) return false
        return true
    }

}
