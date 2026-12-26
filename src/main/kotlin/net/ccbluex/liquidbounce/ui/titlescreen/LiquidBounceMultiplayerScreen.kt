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

package net.ccbluex.liquidbounce.ui.titlescreen

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component

/**
 * 100% native reproduction of Web LiquidBounce's `Multiplayer.svelte` screen.
 *
 * Shares the animated LiquidBounce / Flux shader background, Header logo & Account widget,
 * and hosts the full-width [NativeServerBrowser] with smooth fly-in animation.
 */
class LiquidBounceMultiplayerScreen(
    private val parent: Screen,
) : LiquidBounceMenuScreen(Component.literal("LiquidBounce Multiplayer")) {

    private var browser: NativeServerBrowser? = null

    private fun panelRect(): RectF {
        val y = MARGIN_Y + 98f + 44f
        val w = (virtualW - MARGIN_X * 2f).coerceAtMost(1820f).coerceAtLeast(640f)
        val x = (virtualW - w) * 0.5f
        val h = (virtualH - y - MARGIN_Y).coerceAtLeast(360f)
        return RectF(x, y, w, h)
    }

    override fun init() {
        super.init()
        if (browser == null) {
            browser = NativeServerBrowser(
                hostScreen = this,
                compactMode = false,
                onToast = { showToast(it) },
            )
        }
    }

    override fun tick() {
        super.tick()
        browser?.tick()
    }

    override fun removed() {
        super.removed()
        browser?.dispose()
        browser = null
    }

    override fun onClose() {
        mc.gui.setScreen(parent)
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        updateVirtualMetrics()
        val dt = stepDeltaTime()
        val vx = toVirtualX(mouseX.toDouble())
        val vy = toVirtualY(mouseY.toDouble())

        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.scale(virtualScale, virtualScale)
            pose.translate(originX, originY)

            renderHeader(graphics, vx, vy, showAccount = true)

            val fly = easeOutCubic(((elapsedSinceOpenSec() - 0.04f) / 0.22f).coerceIn(0f, 1f))
            val rect = panelRect()
            val slideX = (1f - fly) * 44f

            pose.pushMatrix()
            try {
                pose.translate(rect.x + slideX, rect.y)
                browser?.render(
                    ctx = graphics,
                    w = rect.w,
                    h = rect.h,
                    localMouseX = vx - rect.x,
                    localMouseY = vy - rect.y,
                    dt = dt,
                    alpha = fly,
                    drawPanelBackground = true,
                    footerBackAction = true,
                )
            } finally {
                pose.popMatrix()
            }

            renderToast(graphics)
        } finally {
            pose.popMatrix()
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        updateVirtualMetrics()
        val vx = toVirtualX(event.x())
        val vy = toVirtualY(event.y())
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && handleHeaderClick(vx, vy)) return true
        val rect = panelRect()
        val handled = browser?.mouseClicked(
            localX = vx - rect.x,
            localY = vy - rect.y,
            button = event.button(),
            doubleClick = doubleClick,
            onBack = { onClose() },
        ) ?: false
        return handled || super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        updateVirtualMetrics()
        val vx = toVirtualX(event.x())
        val rect = panelRect()
        browser?.mouseDragged(vx - rect.x)
        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        browser?.mouseReleased()
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        updateVirtualMetrics()
        val vx = toVirtualX(mouseX)
        val vy = toVirtualY(mouseY)
        val rect = panelRect()
        if (browser?.mouseScrolled(vx - rect.x, vy - rect.y, verticalAmount) == true) {
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (browser?.keyPressed(event) == true) {
            return true
        }
        if (event.key() == InputConstants.KEY_ESCAPE) {
            onClose()
            return true
        }
        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (browser?.charTyped(event) == true) {
            return true
        }
        return super.charTyped(event)
    }
}
