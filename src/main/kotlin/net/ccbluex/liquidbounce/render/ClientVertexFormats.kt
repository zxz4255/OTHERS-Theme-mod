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

package net.ccbluex.liquidbounce.render

import com.mojang.blaze3d.vertex.DefaultVertexFormat.COLOR_FORMAT
import com.mojang.blaze3d.vertex.DefaultVertexFormat.COLOR_SEMANTIC_NAME
import com.mojang.blaze3d.vertex.DefaultVertexFormat.LINE_WIDTH_FORMAT
import com.mojang.blaze3d.vertex.DefaultVertexFormat.LINE_WIDTH_SEMANTIC_NAME
import com.mojang.blaze3d.vertex.DefaultVertexFormat.NORMAL_SEMANTIC_NAME
import com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_FORMAT
import com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_SEMANTIC_NAME
import com.mojang.blaze3d.vertex.DefaultVertexFormat.UV0_FORMAT
import com.mojang.blaze3d.vertex.DefaultVertexFormat.UV0_SEMANTIC_NAME
import com.mojang.blaze3d.vertex.DefaultVertexFormat.UV1_FORMAT
import com.mojang.blaze3d.vertex.DefaultVertexFormat.UV1_SEMANTIC_NAME
import com.mojang.blaze3d.vertex.DefaultVertexFormat.UV2_FORMAT
import com.mojang.blaze3d.vertex.DefaultVertexFormat.UV2_SEMANTIC_NAME
import com.mojang.blaze3d.vertex.DefaultVertexFormat.UV3_SEMANTIC_NAME
import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.vertex.VertexFormat

object ClientVertexFormats {

    /**
     * Vertex format for GUI rounded rectangle shader.
     *
     * - UV0: Quad-local UV (0..1). Shader maps this into rect-local coordinates for SDF evaluation.
     * - Color: Fill color, interpolated from the top to the bottom edge. Strokes keep it solid.
     * - Size: Rect width/height encoded in UV1.x/UV1.y.
     * - Parameters: Corner radius encoded in UV2.x. UV2.y is reserved for future flags.
     * - StrokeWidth: Outline width in rect-local GUI units. 0 means fill.
     */
    @JvmField
    val GUI_ROUNDED_RECT: VertexFormat = VertexFormat.builder(0)
        .addAttribute(POSITION_SEMANTIC_NAME, POSITION_FORMAT)
        .addAttribute(UV0_SEMANTIC_NAME, UV0_FORMAT)
        .addAttribute(COLOR_SEMANTIC_NAME, COLOR_FORMAT)
        .addAttribute(UV1_SEMANTIC_NAME, UV1_FORMAT)
        .addAttribute(UV2_SEMANTIC_NAME, UV2_FORMAT)
        .addAttribute(LINE_WIDTH_SEMANTIC_NAME, LINE_WIDTH_FORMAT)
        .build()

    /**
     * Vertex format for the arraylist glow shader.
     *
     * - UV0: Vertex offset from the centre of the glowing rect, in GUI units.
     * - Color: Glow color, alpha already faded by the row animation.
     * - UV1: Half extents of the glowing rect, in GUI units.
     * - LineWidth: Gaussian sigma of the glow, in GUI units.
     */
    @JvmField
    val GUI_GLOW: VertexFormat = VertexFormat.builder(0)
        .addAttribute(POSITION_SEMANTIC_NAME, POSITION_FORMAT)
        .addAttribute(UV0_SEMANTIC_NAME, UV0_FORMAT)
        .addAttribute(COLOR_SEMANTIC_NAME, COLOR_FORMAT)
        .addAttribute(UV1_SEMANTIC_NAME, UV1_FORMAT)
        .addAttribute(LINE_WIDTH_SEMANTIC_NAME, LINE_WIDTH_FORMAT)
        .build()

    /**
     * Vertex format for GUI circle LUT shader.
     *
     * - UV0: Quad-local UV (0..1). Shader remaps this to [-1,1] to evaluate circle SDF.
     * - UV2.x: LUT row index in [net.ccbluex.liquidbounce.render.gui.GuiCircleLutAtlas].
     * - UV2.y: Encoded inner radius ratio (0..32767 => 0..1).
     */
    @JvmField
    val GUI_CIRCLE_LUT: VertexFormat = VertexFormat.builder(0)
        .addAttribute(POSITION_SEMANTIC_NAME, POSITION_FORMAT)
        .addAttribute(UV0_SEMANTIC_NAME, UV0_FORMAT)
        .addAttribute(UV2_SEMANTIC_NAME, UV2_FORMAT)
        .build()

    /**
     * Vertex format for gradient circle shader.
     *
     * - UV0: Quad-local UV (0..1). Shader remaps this to [-1,1] to evaluate circle SDF.
     * - OuterColor: Packed outer ring RG/BA channels in UV1.x/UV1.y.
     * - InnerColor: Packed inner ring RG/BA channels in UV2.x/UV2.y.
     * - InnerRatio: Inner radius ratio in [0,1] (innerRadius / outerRadius).
     */
    @JvmField
    val GRADIENT_CIRCLE: VertexFormat = VertexFormat.builder(0)
        .addAttribute(POSITION_SEMANTIC_NAME, POSITION_FORMAT)
        .addAttribute(UV0_SEMANTIC_NAME, UV0_FORMAT)
        .addAttribute(UV1_SEMANTIC_NAME, UV1_FORMAT)
        .addAttribute(UV2_SEMANTIC_NAME, UV2_FORMAT)
        .addAttribute(LINE_WIDTH_SEMANTIC_NAME, LINE_WIDTH_FORMAT)
        .build()

    /**
     * Vertex format for the dual-texture Rain-on-Glass frosted UI shader (`rain_glass.vsh` / `rain_glass.fsh`).
     */
    @JvmField
    val GUI_RAIN_GLASS: VertexFormat = VertexFormat.builder(0)
        .addAttribute(POSITION_SEMANTIC_NAME, POSITION_FORMAT)
        .addAttribute(UV0_SEMANTIC_NAME, UV0_FORMAT)
        .addAttribute(COLOR_SEMANTIC_NAME, COLOR_FORMAT)
        .addAttribute(UV1_SEMANTIC_NAME, UV1_FORMAT)
        .addAttribute(UV2_SEMANTIC_NAME, UV2_FORMAT)
        .addAttribute(UV3_SEMANTIC_NAME, GpuFormat.RG32_FLOAT)
        .addAttribute(NORMAL_SEMANTIC_NAME, GpuFormat.RGBA8_SNORM)
        .addAttribute(LINE_WIDTH_SEMANTIC_NAME, LINE_WIDTH_FORMAT)
        .build()

    /**
     * Hardware-skinned vertex format for `ModuleDeltaKnife` (`delta_knife.vsh` / `delta_knife.fsh`).
     * Pure IEEE-754 float layout avoids integer/snorm vertex-attribute issues on mobile/ANGLE/Zink drivers.
     * Stride = 84 bytes (Position 12B + UV0 8B + Normal 16B + Tangent 16B + BoneIdx01 8B + BoneIdx23 8B + BoneWeights 16B).
     */
    @JvmField
    val DELTA_KNIFE: VertexFormat = VertexFormat.builder(0)
        .addAttribute(POSITION_SEMANTIC_NAME, GpuFormat.RGB32_FLOAT)
        .addAttribute(UV0_SEMANTIC_NAME, GpuFormat.RG32_FLOAT)
        .addAttribute(NORMAL_SEMANTIC_NAME, GpuFormat.RGBA32_FLOAT)
        .addAttribute(UV3_SEMANTIC_NAME, GpuFormat.RGBA32_FLOAT)
        .addAttribute(UV1_SEMANTIC_NAME, GpuFormat.RG32_FLOAT)
        .addAttribute(UV2_SEMANTIC_NAME, GpuFormat.RG32_FLOAT)
        .addAttribute(COLOR_SEMANTIC_NAME, GpuFormat.RGBA32_FLOAT)
        .build()
}
