/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Ported from OpenHachimi SelfTrap.
 */
package net.ccbluex.liquidbounce.features.module.modules.hachimi

/**
 * OpenHachimi SelfTrap (自围)
 *
 * Full OpenHachimi surround + chest-level `Trap` / `TrapExtend` ring + head cover (`StandHead`/`CrawlHead`).
 * Takes priority over [ModuleHachimiSurround] when both are enabled.
 */
object ModuleSelfTrap : HachimiTrapModule(
    name = "SelfTrap",
    aliases = listOf("自围"),
    defaultCenter = HachimiCenterMode.ON_ACTIVATE,
    defaultMulti = false,
    hasTrapOptions = true,
)
