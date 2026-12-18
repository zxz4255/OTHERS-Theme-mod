/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Ported from OpenHachimi AntiCrawl.
 */
@file:Suppress("MagicNumber")

package net.ccbluex.liquidbounce.features.module.modules.hachimi

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.GameTickEvent
import net.ccbluex.liquidbounce.event.handler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.utils.client.inGame
import net.ccbluex.liquidbounce.utils.client.player
import net.ccbluex.liquidbounce.utils.client.world
import net.ccbluex.liquidbounce.utils.collection.blockSortedSetOf
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.Blocks
import kotlin.math.floor

/**
 * OpenHachimi AntiCrawl (反趴下)
 *
 * Detects low overhead blocks trapping the player in crawl pose and delegates mining
 * directly to [ModuleSpeedMine] (preferring blocks whose `.below()` is air).
 */
object ModuleAntiCrawl : ClientModule(
    name = "AntiCrawl",
    category = ModuleCategories.HACHIMI,
    aliases = listOf("反趴下"),
) {

    enum class WhileMode(override val tag: String) : Tagged {
        CRAWLING("Crawling"),
        MINING("Mining"),
        ALWAYS("Always"),
        SMART("Smart"),
    }

    private val selection by enumChoice("Selection", HachimiSelectionMode.ALL)
    private val whitelist by blocks(
        "Whitelist",
        blockSortedSetOf(Blocks.OBSIDIAN, Blocks.ENDER_CHEST, Blocks.CRYING_OBSIDIAN, Blocks.NETHERITE_BLOCK),
    ).visibleWhen { selection == HachimiSelectionMode.WHITELIST }
    private val blacklist by blocks(
        "Blacklist",
        blockSortedSetOf(Blocks.FIRE),
    ).visibleWhen { selection == HachimiSelectionMode.BLACKLIST }
    private val whileMode by enumChoice("While", WhileMode.SMART)
    private val priority by int("Priority", 10, 0, 10)

    override fun onEnabled() {
        HachimiTracker.ensureInitialized()
    }

    @Suppress("unused")
    private val tickHandler = handler<GameTickEvent> {
        if (!inGame || !ModuleSpeedMine.running) return@handler
        val level = world
        val crawling = player.isVisuallyCrawling || player.boundingBox.ysize < 1.2

        val shouldRun = when (whileMode) {
            WhileMode.CRAWLING -> crawling
            WhileMode.MINING -> ModuleSpeedMine.hasActiveTask()
            WhileMode.ALWAYS -> true
            WhileMode.SMART -> crawling || hasHeadBlockAboveFeet(level)
        }
        if (!shouldRun) return@handler

        val headY = floor(player.y + 1.5).toInt()
        val offsets = doubleArrayOf(-0.3, 0.3)
        val candidates = LinkedHashSet<BlockPos>()
        for (ox in offsets) {
            for (oz in offsets) {
                val p = BlockPos(
                    floor(player.x + ox).toInt(),
                    headY,
                    floor(player.z + oz).toInt(),
                )
                val state = level.getBlockState(p)
                if (state.isAir || state.getDestroySpeed(level, p) < 0f) continue
                if (state.getCollisionShape(level, p).isEmpty) continue
                if (!HachimiBlock.matchesSelection(state.block, selection, whitelist, blacklist)) continue
                candidates.add(p)
            }
        }

        if (candidates.isEmpty()) return@handler
        // If SpeedMine is already working on one of these overhead blocks, keep it going.
        if (candidates.any { ModuleSpeedMine.isMining(it) }) return@handler

        // Prefer overhead blocks with air directly beneath them (matches OpenHachimi AntiCrawl).
        val chosen = candidates.firstOrNull { level.getBlockState(it.below()).isAir } ?: candidates.first()
        ModuleSpeedMine.mine(chosen, priority = priority)
    }

    private fun hasHeadBlockAboveFeet(level: net.minecraft.client.multiplayer.ClientLevel): Boolean {
        val headY = floor(player.y + 1.5).toInt()
        val p = BlockPos(floor(player.x).toInt(), headY, floor(player.z).toInt())
        val st = level.getBlockState(p)
        return !st.isAir && !st.getCollisionShape(level, p).isEmpty && HachimiTracker.isEnemyMining(p.below())
    }
}
