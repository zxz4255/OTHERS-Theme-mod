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

package net.ccbluex.liquidbounce.features.module.modules.render

import it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.events.WorldChangeEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.ui.common.RiseTheme
import net.ccbluex.liquidbounce.ui.common.RiseThemeManager
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.MobCategory
import net.minecraft.world.entity.animal.Animal
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

/**
 * EntityEmission (实体自发光)
 *
 * Realistic, soft, adjustable GLSL shader-based entity self-illumination:
 * - Samples real entity surface colors from the lit scene buffer (`SelfColorMix`)
 * - Dual-scale separable hardware-bilinear Gaussian bloom (tight near corona + wide atmospheric scatter)
 * - Soft physical core self-illumination lift & inward subsurface rim wrap inside the silhouette
 * - Warm/cool color temperature shift, optional breathing pulse, and ACES filmic shoulder roll-off
 *   so overlapping bright glows stay silky, creamy, and natural — never harsh clipped neon.
 *
 * Uses its own reserved RGBA8 outline key `(247, 5, 249, 255)` so it coexists cleanly with GlowESP.
 */
object ModuleEntityEmission : ClientModule(
    name = "EntityEmission",
    category = ModuleCategories.RENDER,
    aliases = listOf("SelfGlow", "EntityGlow"),
) {
    /** Reserved outline mask key distinct from GlowESP `(3, 249, 7)` for clean multi-module coexistence. */
    val maskColor: Color4b = Color4b(247, 5, 249, 255)

    val intensity by float("Intensity", 0.85f, 0.05f..2.5f)
    val coreBrightness by float("CoreBrightness", 0.28f, 0f..1.2f)
    val rimGlow by float("RimGlow", 0.42f, 0f..1.5f)
    val innerRadius by float("InnerRadius", 7f, 2f..18f, "px")
    val outerRadius by float("OuterRadius", 16f, 4f..32f, "px")
    val softness by float("Softness", 1.15f, 0.45f..2.4f)
    enum class ColorMode(override val tag: String) : Tagged {
        CUSTOM("Custom"),
        GLOBAL_RISE("Follow Theme"),
        RISE_THEME("Preset Theme"),
    }

    val selfColorMix by float("SelfColorMix", 0.78f, 0f..1f)
    val colorMode by enumChoice("ColorMode", ColorMode.CUSTOM)
    val riseTheme by enumChoice("RiseTheme", RiseTheme.WATER)
        .visibleWhen { colorMode == ColorMode.RISE_THEME }
    val tintColor by color("TintColor", Color4b(255, 232, 198, 255))
        .visibleWhen { colorMode == ColorMode.CUSTOM }

    val effectiveTintColor: Color4b
        get() = when (colorMode) {
            ColorMode.CUSTOM -> tintColor
            ColorMode.GLOBAL_RISE -> RiseThemeManager.activeTheme.accentColor4b(0.0, 0.0, 255)
            ColorMode.RISE_THEME -> riseTheme.accentColor4b(0.0, 0.0, 255)
        }
    val warmth by float("Warmth", 0.12f, -1f..1f)
    val lumaThreshold by float("LumaThreshold", 0.10f, 0f..0.75f)
    val pulse by boolean("Pulse", false)
    val pulseSpeed by float("PulseSpeed", 1.4f, 0.2f..5f)
    val pulseDepth by float("PulseDepth", 0.18f, 0.02f..0.6f)

    val throughWalls by boolean("ThroughWalls", false)
    val maxDistance by float("MaxDistance", 64f, 8f..160f, "m")

    val allTargets by boolean("All", false)
    val self by boolean("Self", false)
    val players by boolean("Players", true)
    val droppedItems by boolean("Items", true)
    val animals by boolean("Animals", false)
    val otherLiving by boolean("Mobs", true)
    val otherEntities by boolean("Other", false)

    private val animalCategories = setOf(
        MobCategory.CREATURE,
        MobCategory.AMBIENT,
        MobCategory.AXOLOTLS,
        MobCategory.UNDERGROUND_WATER_CREATURE,
        MobCategory.WATER_CREATURE,
        MobCategory.WATER_AMBIENT,
    )

    private val wantsFrameCache = Int2ByteOpenHashMap(128).apply { defaultReturnValue(0) }
    private val losCache = Int2IntOpenHashMap(128).apply { defaultReturnValue(-1) }
    private var tickCounter = 0
    private var lastLosCamX = Double.NaN
    private var lastLosCamY = Double.NaN
    private var lastLosCamZ = Double.NaN

    @Volatile
    private var entityTaggedThisFrame = false
    @Volatile
    private var foreignOutlineThisFrame = false

    internal const val FLAG_HAS_OURS = 1
    internal const val FLAG_HAS_FOREIGN = 2

    @JvmStatic
    fun markEntityTagged() {
        entityTaggedThisFrame = true
    }

    @JvmStatic
    fun markForeignOutline() {
        foreignOutlineThisFrame = true
    }

    internal fun consumeFrameFlags(): Int {
        var bits = 0
        if (entityTaggedThisFrame) bits = bits or FLAG_HAS_OURS
        if (foreignOutlineThisFrame) bits = bits or FLAG_HAS_FOREIGN
        entityTaggedThisFrame = false
        foreignOutlineThisFrame = false
        wantsFrameCache.clear()
        return bits
    }

    @JvmStatic
    fun resetFrameFlags() {
        entityTaggedThisFrame = false
        foreignOutlineThisFrame = false
        wantsFrameCache.clear()
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        tickCounter++
    }

    @Suppress("unused")
    private val worldChangeHandler = handler<WorldChangeEvent> {
        resetFrameFlags()
        losCache.clear()
        lastLosCamX = Double.NaN
    }

    override fun onEnabled() {
        resetFrameFlags()
        losCache.clear()
        lastLosCamX = Double.NaN
    }

    override fun onDisabled() {
        resetFrameFlags()
        losCache.clear()
    }

    fun wants(entity: Entity?): Boolean {
        if (!running || intensity <= 0.001f || entity == null) return false
        val localPlayer = mc.player ?: return false
        val level = mc.level ?: return false

        val id = entity.id
        val cached = wantsFrameCache.get(id)
        if (cached != 0.toByte()) {
            return cached == 2.toByte()
        }

        val result = computeWants(entity, localPlayer, level)
        wantsFrameCache.put(id, if (result) 2.toByte() else 1.toByte())
        return result
    }

    private fun computeWants(entity: Entity, localPlayer: Player, level: Level): Boolean {
        val selected = allTargets || when {
            entity === localPlayer -> self
            entity is Player -> players
            entity is ItemEntity -> droppedItems
            entity is Animal || (entity is LivingEntity && entity.type.category in animalCategories) -> animals
            entity is LivingEntity -> otherLiving
            else -> otherEntities
        }
        if (!selected) return false

        val eye = mc.gameRenderer.mainCamera().position()
        val dx = entity.x - eye.x
        val dy = entity.y - eye.y
        val dz = entity.z - eye.z
        val maxD = maxDistance.toDouble()
        if (dx * dx + dy * dy + dz * dz > maxD * maxD) return false

        if (throughWalls || entity === localPlayer) return true

        val cdx = eye.x - lastLosCamX
        val cdy = eye.y - lastLosCamY
        val cdz = eye.z - lastLosCamZ
        if (lastLosCamX.isNaN() || cdx * cdx + cdy * cdy + cdz * cdz > 0.1225) {
            losCache.clear()
            lastLosCamX = eye.x
            lastLosCamY = eye.y
            lastLosCamZ = eye.z
        } else {
            val packed = losCache.get(entity.id)
            if (packed >= 0 && (tickCounter - (packed ushr 1)) <= 2) {
                return (packed and 1) != 0
            }
        }

        val visible = isEntityVisible(level, localPlayer, eye, entity)
        losCache.put(entity.id, (tickCounter shl 1) or (if (visible) 1 else 0))
        return visible
    }

    private fun isEntityVisible(level: Level, localPlayer: Player, eye: Vec3, entity: Entity): Boolean {
        val box = entity.boundingBox
        val cx = (box.minX + box.maxX) * 0.5
        val cy = (box.minY + box.maxY) * 0.5
        val cz = (box.minZ + box.maxZ) * 0.5
        return rayMisses(level, localPlayer, eye, cx, cy, cz) ||
            rayMisses(level, localPlayer, eye, cx, box.maxY, cz) ||
            rayMisses(level, localPlayer, eye, cx, box.minY, cz) ||
            rayMisses(level, localPlayer, eye, box.minX, cy, cz) ||
            rayMisses(level, localPlayer, eye, box.maxX, cy, cz) ||
            rayMisses(level, localPlayer, eye, cx, cy, box.minZ) ||
            rayMisses(level, localPlayer, eye, cx, cy, box.maxZ)
    }

    private fun rayMisses(level: Level, player: Player, eye: Vec3, tx: Double, ty: Double, tz: Double): Boolean =
        level.clip(ClipContext(eye, Vec3(tx, ty, tz), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
            .type == HitResult.Type.MISS
}
