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

import net.ccbluex.liquidbounce.render.ClientRenderPipelines
import net.ccbluex.liquidbounce.render.drawCustomElement
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiIcons
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.resources.Identifier

/**
 * Official LiquidBounce menu icon renderer for the Title Screen & Multiplayer screens.
 *
 * All icons are high-DPI PNG textures rasterized directly from the official
 * LiquidBounce `src-theme/public/img/menu` SVG assets and rendered with
 * intrinsic aspect-ratio preservation and full ARGB tinting.
 */
object TitleVectorIcons {

    enum class Icon(val texture: Identifier) {
        SINGLEPLAYER(UiIcons.MENU_SINGLEPLAYER),
        MULTIPLAYER(UiIcons.MENU_MULTIPLAYER),
        REALMS(UiIcons.MENU_REALMS),
        LIQUIDBOUNCE(UiIcons.MENU_LIQUIDBOUNCE),
        OPTIONS(UiIcons.MENU_OPTIONS),
        PROXYMANAGER(UiIcons.MENU_PROXYMANAGER),
        CLICKGUI(UiIcons.MENU_CLICKGUI),
        SCRIPTS(UiIcons.MENU_SCRIPTS),
        CARDS_3D(UiIcons.MENU_CUSTOMIZE),
        SHADER(UiIcons.MENU_CHANGE_BACKGROUND),
        BASIC_MODE(UiIcons.MENU_EYE),
        EYE(UiIcons.MENU_EYE),
        EXIT(UiIcons.MENU_EXIT),
        BACK(UiIcons.MENU_BACK),
        BACK_LARGE(UiIcons.MENU_BACK_LARGE),
        SEARCH(UiIcons.MENU_SEARCH),
        PLUS(UiIcons.MENU_PLUS_CIRCLE),
        DIRECT(UiIcons.MENU_PLANE),
        REFRESH(UiIcons.MENU_REFRESH),
        PLAY(UiIcons.MENU_PLAY),
        EDIT(UiIcons.MENU_PEN_2),
        PEN(UiIcons.MENU_PEN),
        TRASH(UiIcons.MENU_TRASH),
        COPY(UiIcons.MENU_CLIPBOARD),
        RANDOM(UiIcons.MENU_RANDOM),
        FORUM(UiIcons.MENU_NODEBB),
        GITHUB(UiIcons.MENU_GITHUB),
        DISCORD(UiIcons.MENU_DISCORD),
        TWITTER(UiIcons.MENU_TWITTER),
        YOUTUBE(UiIcons.MENU_YOUTUBE),
        WEBSITE(UiIcons.MENU_LIQUIDBOUNCE_NET),
        GLOBE(UiIcons.MENU_SERVER),
        SERVER(UiIcons.MENU_SERVER),
        EXPAND(UiIcons.MENU_LIQUIDBOUNCE_NET),
        STAR(UiIcons.MENU_STAR),
        CHECK(UiIcons.MENU_CHECK),
        CLOSE(UiIcons.MENU_CLOSE),
        INFO(UiIcons.MENU_INFO),
        LOCK(UiIcons.MENU_LOCK),
    }

    /**
     * Draws an official LiquidBounce icon centered at `(cx, cy)` inside a `size x size`
     * bounding box while preserving its exact intrinsic SVG aspect ratio.
     */
    fun draw(
        ctx: GuiGraphicsExtractor,
        icon: Icon,
        cx: Float,
        cy: Float,
        size: Float,
        argb: Int,
    ) {
        if (size <= 0.5f || (argb ushr 24) == 0) return

        val aspect = UiIcons.aspectRatio(icon.texture)
        val drawW: Float
        val drawH: Float
        if (aspect >= 1f) {
            drawW = size
            drawH = size / aspect
        } else {
            drawH = size
            drawW = size * aspect
        }

        UiDraw.drawTextureRect(
            ctx = ctx,
            id = icon.texture,
            x = cx - drawW * 0.5f,
            y = cy - drawH * 0.5f,
            w = drawW,
            h = drawH,
            argb = argb,
            pixelated = false,
        )
    }

    /**
     * Fills an arbitrary 2D projected quad (used by [TitleCard3DRenderer] for extruded 3D prism faces).
     */
    fun fillQuad(
        ctx: GuiGraphicsExtractor,
        x0: Float, y0: Float,
        x1: Float, y1: Float,
        x2: Float, y2: Float,
        x3: Float, y3: Float,
        c0: Int,
        c1: Int = c0,
        c2: Int = c0,
        c3: Int = c0,
    ) {
        if (((c0 or c1 or c2 or c3) ushr 24) == 0) return
        val minX = minOf(x0, x1, x2, x3)
        val minY = minOf(y0, y1, y2, y3)
        val maxX = maxOf(x0, x1, x2, x3)
        val maxY = maxOf(y0, y1, y2, y3)
        ctx.drawCustomElement(
            pipeline = ClientRenderPipelines.GUI.triangles(false),
            bounds = ctx.getBounds(minX, minY, maxX, maxY),
        ) { pose ->
            addVertexWith2DPose(pose, x0, y0).setColor(c0)
            addVertexWith2DPose(pose, x1, y1).setColor(c1)
            addVertexWith2DPose(pose, x2, y2).setColor(c2)

            addVertexWith2DPose(pose, x0, y0).setColor(c0)
            addVertexWith2DPose(pose, x2, y2).setColor(c2)
            addVertexWith2DPose(pose, x3, y3).setColor(c3)
        }
    }
}
