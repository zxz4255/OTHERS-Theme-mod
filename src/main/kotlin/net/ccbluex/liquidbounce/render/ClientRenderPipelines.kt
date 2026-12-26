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

@file:Suppress("NOTHING_TO_INLINE", "TooManyFunctions")
package net.ccbluex.liquidbounce.render

import com.mojang.renderpearl.api.GpuFormat
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import com.mojang.renderpearl.api.pipeline.BindGroupLayout
import com.mojang.renderpearl.api.pipeline.BlendFactor
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.CompareOp
import com.mojang.renderpearl.api.pipeline.DepthStencilState
import com.mojang.renderpearl.api.pipeline.RenderPipeline
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.renderpearl.api.pipeline.UniformType
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap
import net.ccbluex.fastutil.fastIterator
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.utils.client.gpuDevice
import net.ccbluex.liquidbounce.utils.client.logger
import net.ccbluex.liquidbounce.utils.kotlin.optional
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.resources.Identifier
import net.minecraft.util.Util

object ClientRenderPipelines {

    private val renderPipelines = Object2ObjectOpenHashMap<Identifier, RenderPipeline>()

    internal inline fun newPipeline(
        name: String,
        builderAction: RenderPipeline.Builder.() -> Unit,
    ): RenderPipeline {
        val id = LiquidBounce.identifier("pipeline/$name")
        return RenderPipeline.Builder()
            .withLocation(id)
            .apply(builderAction)
            .build().also { r ->
                RenderPipelines.register(r)
                renderPipelines.put(id, r)?.let { error("Duplicated render pipeline: $id") }
            }
    }

    private inline fun RenderPipeline.Builder.bgraPosTexColorQuads() {
        withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
        withBindGroupLayout(BindGroupLayouts.PROJECTION)
        withVertexShader("core/position_tex_color")
        withFragmentShader(ClientShaders.Fragment.BgraPosTex)
        withBindGroupLayout(BindGroupLayouts.SAMPLER0)
        withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
    }

    inline fun RenderPipeline.Builder.withBindGroupLayout(block: BindGroupLayout.Builder.() -> Unit) =
        this.withBindGroupLayout(BindGroupLayout.builder().apply(block).build())

    inline fun BindGroupLayout.Builder.withSampler(name: String) =
        this.withUniform(name, UniformType.COMBINED_IMAGE_SAMPLER)

    inline fun BindGroupLayout.Builder.withUniformBuffer(define: ClientUniformDefine) = define.appendTo(this)

    inline fun RenderPipeline.Builder.withUniformBuffer(define: ClientUniformDefine) =
        withBindGroupLayout(define.bindGroupLayout)

    private inline fun RenderPipeline.Builder.forWorldRender(noDepthTest: Boolean = true) {
        withCull(false)
        withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        if (noDepthTest) withDepthStencilState(optional())
    }

    inline fun RenderPipeline.Builder.screenQuadSnippet() = apply {
        withVertexShader("core/screenquad")
        withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
    }

    private fun RenderPipeline.Builder.posColorSnippet(mode: PrimitiveTopology) {
        withSnippet(RenderPipelines.DEBUG_FILLED_SNIPPET)
        withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
        withPrimitiveTopology(mode)
    }

    private inline fun RenderPipeline.Builder.relativePosSnippet(mode: PrimitiveTopology) {
        withVertexShader(ClientShaders.Vertex.PosRelativeToCamera)
        withFragmentShader(ClientShaders.Fragment.PosRelativeToCamera)
        withVertexBinding(0, DefaultVertexFormat.POSITION)
        withPrimitiveTopology(mode)
    }

    private inline fun RenderPipeline.Builder.relativePosColorSnippet(mode: PrimitiveTopology) {
        withVertexShader(ClientShaders.Vertex.PosColorRelativeToCamera)
        withFragmentShader("core/position_color")
        withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
        withPrimitiveTopology(mode)
    }

    // Browsers paint with premultiplied alpha
    object BROWSER {
        @JvmField
        val Texture = newPipeline("browser/texture") {
            withSnippet(RenderPipelines.GUI_TEXTURED_SNIPPET)
            withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
        }

        @JvmField
        val BgraTexture = newPipeline("browser/bgra_texture") {
            bgraPosTexColorQuads()
            withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
        }
    }

    object GUI {
        private fun RenderPipeline.Builder.guiPosColorSnippet(mode: PrimitiveTopology) {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
            withPrimitiveTopology(mode)
        }

        private val CircleLut = newPipeline("gui/circle_lut") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.GuiCircleLut)
            withFragmentShader(ClientShaders.Fragment.GuiCircleLut)
            withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            withVertexBinding(0, ClientVertexFormats.GUI_CIRCLE_LUT)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
        }

        private val RoundedRect = newPipeline("gui/rounded_rect") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.GuiRoundedRect)
            withFragmentShader(ClientShaders.Fragment.GuiRoundedRect)
            withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
        }

        private val CssBox = newPipeline("gui/css_box") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.GuiCssBox)
            withFragmentShader(ClientShaders.Fragment.GuiCssBox)
            withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
        }

        private val RoundedTex = newPipeline("gui/rounded_tex") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.GuiRoundedTex)
            withFragmentShader(ClientShaders.Fragment.GuiRoundedTex)
            withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
        }

        private val InkReveal = newPipeline("gui/ink_reveal") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.GuiInkReveal)
            withFragmentShader(ClientShaders.Fragment.GuiInkReveal)
            withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
        }

        private val ClickGuiLiquidGlass = newPipeline("gui/clickgui_liquid_glass") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.ClickGuiLiquidGlass)
            withFragmentShader(ClientShaders.Fragment.ClickGuiLiquidGlass)
            withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
        }

        private val LightPollutionGlass = newPipeline("gui/light_pollution_glass") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.ClickGuiLiquidGlass)
            withFragmentShader(ClientShaders.Fragment.LightPollutionGlass)
            withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
        }

        private val CentricPanel = newPipeline("gui/centric_panel") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.ClickGuiLiquidGlass)
            withFragmentShader(ClientShaders.Fragment.CentricPanel)
            withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
        }

        private val RainGlass = newPipeline("gui/rain_glass") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.RainGlass)
            withFragmentShader(ClientShaders.Fragment.RainGlass)
            withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1)
            withVertexBinding(0, ClientVertexFormats.GUI_RAIN_GLASS)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
        }

        private val PharosHud = newPipeline("gui/pharos_hud") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.PharosHud)
            withFragmentShader(ClientShaders.Fragment.PharosHud)
            withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
        }

        private val World3dHolo = newPipeline("gui/world3d_holo") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.World3dHolo)
            withFragmentShader(ClientShaders.Fragment.World3dHolo)
            withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
        }

        private val World3dHoloSolid = newPipeline("gui/world3d_holo_solid") {
            withSnippet(RenderPipelines.GUI_SNIPPET)
            withVertexShader(ClientShaders.Vertex.World3dHolo)
            withFragmentShader(ClientShaders.Fragment.World3dHoloSolid)
            withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
        }

        private val Lines = newPipeline("gui/lines") {
            guiPosColorSnippet(PrimitiveTopology.DEBUG_LINES)
        }

        private val Triangles = newPipeline("gui/triangles") {
            guiPosColorSnippet(PrimitiveTopology.TRIANGLES)
        }

        private val LinesNoCull = newPipeline("gui/lines_no_cull") {
            guiPosColorSnippet(PrimitiveTopology.DEBUG_LINES)
            withCull(false)
        }

        private val TrianglesNoCull = newPipeline("gui/triangles_no_cull") {
            guiPosColorSnippet(PrimitiveTopology.TRIANGLES)
            withCull(false)
        }

        @JvmField
        val SmoothTexture = newPipeline("gui/smooth_texture") {
            withSnippet(RenderPipelines.GUI_TEXTURED_SNIPPET)
            withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
            withDepthStencilState(optional())
        }

        @JvmField
        val PremultipliedTexture = newPipeline("gui/premultiplied_texture") {
            withSnippet(RenderPipelines.GUI_TEXTURED_SNIPPET)
            withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
            withDepthStencilState(optional())
            withCull(false)
        }

        @JvmField
        val TexQuadNoCull = newPipeline("gui/tex_quad_no_cull") {
            withSnippet(RenderPipelines.GUI_TEXTURED_SNIPPET)
            withCull(false)
        }

        @JvmField
        val FontMask = newPipeline("gui/font_mask") {
            withSnippet(RenderPipelines.GUI_TEXTURED_SNIPPET)
            withFragmentShader(ClientShaders.Fragment.FontMask)
        }

        @JvmStatic
        fun lines(cull: Boolean) = if (cull) Lines else LinesNoCull

        @JvmStatic
        fun triangles(cull: Boolean) = if (cull) Triangles else TrianglesNoCull

        @JvmStatic
        fun circleLut() = CircleLut

        @JvmStatic
        fun roundedRect() = RoundedRect

        @JvmStatic
        fun cssBox() = CssBox

        @JvmStatic
        fun roundedTex() = RoundedTex

        @JvmStatic
        fun inkReveal() = InkReveal

        @JvmStatic
        fun clickGuiLiquidGlass() = ClickGuiLiquidGlass

        @JvmStatic
        fun centricPanel() = CentricPanel

        @JvmStatic
        fun lightPollutionGlass() = LightPollutionGlass

        @JvmStatic
        fun rainGlass() = RainGlass

        @JvmStatic
        fun pharosHud() = PharosHud

        @JvmStatic
        fun world3dHolo() = World3dHolo

        @JvmStatic
        fun world3dHoloSolid() = World3dHoloSolid
    }

    /**
     * @see RenderPipelines.LINES_TRANSLUCENT
     */
    @JvmField
    val LinesWithWidth = newPipeline("lines_with_width") {
        withSnippet(RenderPipelines.LINES_SNIPPET)
        forWorldRender()
    }

    private val Lines = newPipeline("lines") {
        posColorSnippet(PrimitiveTopology.DEBUG_LINES)
        forWorldRender()
    }

    private val LinesDepthTested = newPipeline("lines_depth_tested") {
        posColorSnippet(PrimitiveTopology.DEBUG_LINES)
        forWorldRender(noDepthTest = false)
    }

    @JvmStatic
    fun lines(noDepthTest: Boolean) = if (noDepthTest) Lines else LinesDepthTested

    private val LinesRelativeToCamera = newPipeline("lines_relative_to_camera") {
        withSnippet(RenderPipelines.DEBUG_FILLED_SNIPPET)
        relativePosColorSnippet(PrimitiveTopology.DEBUG_LINES)
        withUniformBuffer(ClientUniformDefine.MESH_BASE_BLOCK_POS)
        withUniformBuffer(ClientUniformDefine.DISTANCE_FADE)
        forWorldRender()
    }

    private val LinesRelativeToCameraNoColor = newPipeline("lines_relative_to_camera_no_color") {
        withSnippet(RenderPipelines.DEBUG_FILLED_SNIPPET)
        relativePosSnippet(PrimitiveTopology.DEBUG_LINES)
        withUniformBuffer(ClientUniformDefine.MESH_BASE_BLOCK_POS)
        withUniformBuffer(ClientUniformDefine.DISTANCE_FADE)
        forWorldRender()
    }

    @JvmStatic
    fun relativeLines(useColor: Boolean) = if (useColor) LinesRelativeToCamera else LinesRelativeToCameraNoColor

    @JvmField
    val LineStrip = newPipeline("line_strip") {
        posColorSnippet(PrimitiveTopology.DEBUG_LINE_STRIP)
        forWorldRender()
    }

    private val Triangles = newPipeline("triangles") {
        posColorSnippet(PrimitiveTopology.TRIANGLES)
        forWorldRender()
    }

    private val TrianglesDepthTested = newPipeline("triangles_depth_tested") {
        posColorSnippet(PrimitiveTopology.TRIANGLES)
        forWorldRender(noDepthTest = false)
    }

    @JvmStatic
    fun triangles(noDepthTest: Boolean) = if (noDepthTest) Triangles else TrianglesDepthTested

    private val TriangleStrip = newPipeline("triangle_strip") {
        posColorSnippet(PrimitiveTopology.TRIANGLE_STRIP)
        forWorldRender(noDepthTest = false)
    }

    private val TriangleStripNoDepthTest = newPipeline("triangle_strip_no_depth_test") {
        posColorSnippet(PrimitiveTopology.TRIANGLE_STRIP)
        forWorldRender(noDepthTest = true)
    }

    @JvmStatic
    fun triangleStrip(noDepthTest: Boolean) = if (noDepthTest) TriangleStripNoDepthTest else TriangleStrip

    private val Quads = newPipeline("quads") {
        posColorSnippet(PrimitiveTopology.QUADS)
        forWorldRender()
    }

    private val QuadsDepthTested = newPipeline("quads_depth_tested") {
        posColorSnippet(PrimitiveTopology.QUADS)
        forWorldRender(noDepthTest = false)
    }

    @JvmStatic
    fun quads(noDepthTest: Boolean) = if (noDepthTest) Quads else QuadsDepthTested

    private val QuadsAdditive = newPipeline("quads_additive") {
        posColorSnippet(PrimitiveTopology.QUADS)
        withCull(false)
        withColorTargetState(ColorTargetState(BlendFunction.ADDITIVE))
        withDepthStencilState(optional())
    }

    private val QuadsAdditiveDepthTested = newPipeline("quads_additive_depth_tested") {
        posColorSnippet(PrimitiveTopology.QUADS)
        withCull(false)
        withColorTargetState(ColorTargetState(BlendFunction.ADDITIVE))
        withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
    }

    @JvmStatic
    fun quadsAdditive(noDepthTest: Boolean) = if (noDepthTest) QuadsAdditive else QuadsAdditiveDepthTested

    private val QuadsRelativeToCamera = newPipeline("quads_relative_to_camera") {
        withSnippet(RenderPipelines.DEBUG_FILLED_SNIPPET)
        relativePosColorSnippet(PrimitiveTopology.QUADS)
        withUniformBuffer(ClientUniformDefine.MESH_BASE_BLOCK_POS)
        withUniformBuffer(ClientUniformDefine.DISTANCE_FADE)
        forWorldRender()
    }

    private val QuadsRelativeToCameraNoColor = newPipeline("quads_relative_to_camera_no_color") {
        withSnippet(RenderPipelines.DEBUG_FILLED_SNIPPET)
        relativePosSnippet(PrimitiveTopology.QUADS)
        withUniformBuffer(ClientUniformDefine.MESH_BASE_BLOCK_POS)
        withUniformBuffer(ClientUniformDefine.DISTANCE_FADE)
        forWorldRender()
    }

    @JvmStatic
    fun relativeQuads(useColor: Boolean) = if (useColor) QuadsRelativeToCamera else QuadsRelativeToCameraNoColor

    /**
     * @see net.ccbluex.liquidbounce.features.module.modules.render.ModuleStorageESP
     * @see net.ccbluex.liquidbounce.features.module.modules.render.ModuleBlockESP
     */
    private val OutlineQuads = newPipeline("outline_quads") {
        withSnippet(RenderPipelines.DEBUG_FILLED_SNIPPET)
        withVertexShader(ClientShaders.Vertex.PosColorRelativeToCamera)
        withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
        withUniformBuffer(ClientUniformDefine.MESH_BASE_BLOCK_POS)
        withUniformBuffer(ClientUniformDefine.DISTANCE_FADE)
        forWorldRender()
    }

    private val OutlineQuadsNoColor = newPipeline("outline_quads_no_color") {
        withSnippet(RenderPipelines.DEBUG_FILLED_SNIPPET)
        withVertexShader(ClientShaders.Vertex.PosRelativeToCamera)
        withFragmentShader(ClientShaders.Fragment.PosRelativeToCamera)
        withVertexBinding(0, DefaultVertexFormat.POSITION)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
        withUniformBuffer(ClientUniformDefine.MESH_BASE_BLOCK_POS)
        withUniformBuffer(ClientUniformDefine.DISTANCE_FADE)
        forWorldRender()
    }

    @JvmStatic
    fun outlineQuads(useColor: Boolean) = if (useColor) OutlineQuads else OutlineQuadsNoColor

    private val TexQuads = newPipeline("tex_quads") {
        withSnippet(RenderPipelines.GUI_TEXTURED_SNIPPET)
        withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
        forWorldRender()
    }

    private val TexQuadsDepthTested = newPipeline("tex_quads_depth_tested") {
        withSnippet(RenderPipelines.GUI_TEXTURED_SNIPPET)
        withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
        forWorldRender(noDepthTest = false)
        withDepthStencilState(DepthStencilState.DEFAULT)
    }

    @JvmStatic
    fun texQuads(noDepthTest: Boolean) = if (noDepthTest) TexQuads else TexQuadsDepthTested

    @JvmField
    val FontMaskQuads = newPipeline("font_mask_quads") {
        withSnippet(RenderPipelines.GUI_TEXTURED_SNIPPET)
        withFragmentShader(ClientShaders.Fragment.FontMask)
        withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
        forWorldRender()
    }

    private fun RenderPipeline.Builder.roundedRectSnippet() {
        withSnippet(RenderPipelines.DEBUG_FILLED_SNIPPET)
        withVertexShader(ClientShaders.Vertex.Circle)
        withFragmentShader(ClientShaders.Fragment.RoundedRect)
        withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
        withUniformBuffer(ClientUniformDefine.ROUNDED_RECT)
    }

    private fun RenderPipeline.Builder.gradientCircleSnippet() {
        withSnippet(RenderPipelines.DEBUG_FILLED_SNIPPET)
        withVertexShader(ClientShaders.Vertex.GradientCircle)
        withFragmentShader(ClientShaders.Fragment.GradientCircle)
        withVertexBinding(0, ClientVertexFormats.GRADIENT_CIRCLE)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
    }

    private val RoundedRect = newPipeline("rounded_rect") {
        roundedRectSnippet()
        forWorldRender(noDepthTest = false)
    }

    private val RoundedRectNoDepthTest = newPipeline("rounded_rect_no_depth_test") {
        roundedRectSnippet()
        forWorldRender(noDepthTest = true)
    }

    fun roundedRect(noDepthTest: Boolean) = if (noDepthTest) RoundedRectNoDepthTest else RoundedRect

    private val GradientCircle = newPipeline("gradient_circle") {
        gradientCircleSnippet()
        forWorldRender(noDepthTest = false)
    }

    private val GradientCircleNoDepthTest = newPipeline("gradient_circle_no_depth_test") {
        gradientCircleSnippet()
        forWorldRender(noDepthTest = true)
    }

    fun gradientCircle(noDepthTest: Boolean) =
        if (noDepthTest) GradientCircleNoDepthTest else GradientCircle

    private fun RenderPipeline.Builder.heartSdfSnippet() {
        withSnippet(RenderPipelines.DEBUG_FILLED_SNIPPET)
        withVertexShader(ClientShaders.Vertex.Circle)
        withFragmentShader(ClientShaders.Fragment.HeartSDF)
        withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
    }

    private val Heart = newPipeline("heart") {
        heartSdfSnippet()
        forWorldRender(noDepthTest = false)
    }

    private val HeartNoDepthTest = newPipeline("heart_no_depth_test") {
        heartSdfSnippet()
        forWorldRender(noDepthTest = true)
    }

    fun heart(noDepthTest: Boolean) = if (noDepthTest) HeartNoDepthTest else Heart

    // Special

    /**
     * @see RenderPipelines.ENTITY_OUTLINE_BLIT
     * @see RenderPipelines.OUTLINE_SNIPPET
     */
    @JvmField
    val Outline = newPipeline("outline") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.EntityOutline)
        withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
        withColorTargetState(
            ColorTargetState(
                optional(BlendFunction.ENTITY_OUTLINE_BLIT),
                GpuFormat.RGBA8_UNORM,
                ColorTargetState.WRITE_COLOR,
            )
        )
        withDepthStencilState(optional())
    }

    @JvmField
    val ChamsImage = newPipeline("chams/image_blit") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.Chams)
        withBindGroupLayout {
            withSampler("entityColor")
            withSampler("entityDepth")
            withSampler("sceneDepth")
            withSampler("image")
        }
        withUniformBuffer(ClientUniformDefine.CHAMS)
        withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        withDepthStencilState(optional())
    }

    @JvmField
    val ItemChams = newPipeline("item_chams") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.Glow)
        withBindGroupLayout {
            withSampler("texture0")
            withSampler("image")
            withUniformBuffer(ClientUniformDefine.HAND_ITEM_LIGHTMAP)
        }
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    /** Erase only the reserved GlowESP key when other outline consumers coexist this frame. */
    @JvmField
    val GlowEspRemoveMask = newPipeline("glow_esp/remove_mask") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.GlowEspRemoveMask)
        withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    /** Half-res 2x2 box silhouette mask extractor for GlowESP. */
    @JvmField
    val GlowEspExtract = newPipeline("glow_esp/extract") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.GlowEspExtract)
        withBindGroupLayout {
            withSampler("outlineTex")
            withSampler("depthTex")
            withUniformBuffer(ClientUniformDefine.GLOW_ESP)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    /** Half-res separable 1D hardware-bilinear Gaussian blur for GlowESP (H & V passes). */
    @JvmField
    val GlowEspBlur = newPipeline("glow_esp/blur") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.GlowEspBlur)
        withBindGroupLayout {
            withSampler("blurSrc")
            withUniformBuffer(ClientUniformDefine.GLOW_ESP)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    @JvmField
    val GlowEspHalo = newPipeline("glow_esp/halo") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.GlowEspComposite)
        withBindGroupLayout {
            withSampler("blurTex")
            withSampler("outlineTex")
            withSampler("depthTex")
            withUniformBuffer(ClientUniformDefine.GLOW_ESP)
        }
        withCull(false)
        withColorTargetState(ColorTargetState(BlendFunction.ADDITIVE))
        withDepthStencilState(optional())
    }

    @JvmField
    val GlowEspShadow = newPipeline("glow_esp/shadow") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.GlowEspComposite)
        withBindGroupLayout {
            withSampler("blurTex")
            withSampler("outlineTex")
            withSampler("depthTex")
            withUniformBuffer(ClientUniformDefine.GLOW_ESP)
        }
        withCull(false)
        withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        withDepthStencilState(optional())
    }

    /** Erase only the reserved EntityEmission key (247, 5, 249) when other outline consumers coexist. */
    @JvmField
    val EntityEmissionRemoveMask = newPipeline("entity_emission/remove_mask") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.EntityEmissionRemoveMask)
        withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    /** Half-res real-color emissive mask extractor for EntityEmission. */
    @JvmField
    val EntityEmissionExtract = newPipeline("entity_emission/extract") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.EntityEmissionExtract)
        withBindGroupLayout {
            withSampler("outlineTex")
            withSampler("sceneTex")
            withUniformBuffer(ClientUniformDefine.ENTITY_EMISSION)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    /** Separable 1D hardware-bilinear RGBA Gaussian blur for EntityEmission (near & wide). */
    @JvmField
    val EntityEmissionBlur = newPipeline("entity_emission/blur") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.EntityEmissionBlur)
        withBindGroupLayout {
            withSampler("blurSrc")
            withUniformBuffer(ClientUniformDefine.ENTITY_EMISSION)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    /** Half-to-quarter-res 4-tap bilinear downsample for EntityEmission wide atmospheric scatter. */
    @JvmField
    val EntityEmissionDownsample = newPipeline("entity_emission/downsample") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.EntityEmissionDownsample)
        withBindGroupLayout {
            withSampler("srcTex")
            withUniformBuffer(ClientUniformDefine.ENTITY_EMISSION)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    /** Additive dual-scale ACES-softened EntityEmission composite. */
    @JvmField
    val EntityEmissionComposite = newPipeline("entity_emission/composite") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.EntityEmissionComposite)
        withBindGroupLayout {
            withSampler("nearBloom")
            withSampler("wideBloom")
            withSampler("outlineTex")
            withSampler("sceneTex")
            withUniformBuffer(ClientUniformDefine.ENTITY_EMISSION)
        }
        withCull(false)
        withColorTargetState(ColorTargetState(BlendFunction.ADDITIVE))
        withDepthStencilState(optional())
    }

    @JvmField
    val EspPharosExtract = newPipeline("esp/pharos_extract") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.EspPharosExtract)
        withBindGroupLayout {
            withSampler("outlineTex")
            withUniformBuffer(ClientUniformDefine.ESP_PHAROS_GLOW)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    @JvmField
    val EspPharosGlow = newPipeline("esp/pharos_glow") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.EspPharosGlow)
        withBindGroupLayout {
            withSampler("outlineTex")
            withSampler("nearBloomTex")
            withSampler("wideBloomTex")
            withUniformBuffer(ClientUniformDefine.ESP_PHAROS_GLOW)
        }
        withCull(false)
        withColorTargetState(ColorTargetState(BlendFunction(
            BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_ALPHA, BlendFactor.ZERO, BlendFactor.ONE)))
        withDepthStencilState(optional())
    }

    /**
     * Additive effect layer (flow, trail, glow, chromatic, scanlines) drawn over the held item.
     */
    @JvmField
    val ItemChamsEffects = newPipeline("item_chams/effects") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.ItemChamsEffects)
        withBindGroupLayout {
            withSampler("capture")
            withSampler("depthTex")
            withSampler("trail")
            withUniformBuffer(ClientUniformDefine.ITEM_CHAMS_EFFECTS)
        }
        withColorTargetState(ColorTargetState(BlendFunction.ADDITIVE))
        withDepthStencilState(optional())
    }

    /**
     * Recovers the held item from the capture with an animated hue/brightness shift.
     */
    @JvmField
    val ItemChamsRecolor = newPipeline("item_chams/recolor") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.ItemChamsRecolor)
        withBindGroupLayout {
            withSampler("capture")
            withSampler("depthTex")
            withUniformBuffer(ClientUniformDefine.ITEM_CHAMS_EFFECTS)
        }
        withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        withDepthStencilState(optional())
    }

    /**
     * Accumulates the captured held item into the trail history buffer with decay.
     */
    @JvmField
    val ItemChamsTrail = newPipeline("item_chams/trail") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.ItemChamsTrail)
        withBindGroupLayout {
            withSampler("capture")
            withSampler("depthTex")
            withSampler("history")
            withUniformBuffer(ClientUniformDefine.ITEM_CHAMS_EFFECTS)
        }
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    @JvmField
    val ChamsBlit: RenderPipeline = newPipeline("chams/blit") {
        screenQuadSnippet()
        withFragmentShader("core/blit_screen")
        withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
        withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        withDepthStencilState(optional())
    }

    @JvmField
    val GuiBlurH = newPipeline("blur_h") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.GuiBlurH)
        withBindGroupLayout {
            withSampler("texture0")
            withUniformBuffer(ClientUniformDefine.GUI_BLUR_KERNEL)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    @JvmField
    val GuiBlurV = newPipeline("blur_v") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.GuiBlurV)
        withBindGroupLayout {
            withSampler("texture0")
            withSampler("overlay")
            withUniformBuffer(ClientUniformDefine.GUI_BLUR)
            withUniformBuffer(ClientUniformDefine.GUI_BLUR_KERNEL)
        }
        withCull(false)
        withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
        withDepthStencilState(optional())
    }

    /**
     * @see RenderPipelines.ENTITY_OUTLINE_BLIT
     */
    @JvmField
    val GuiBlurBlit = newPipeline("blur_blit") {
        screenQuadSnippet()
        withFragmentShader("core/blit_screen")
        withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
        withColorTargetState(
            ColorTargetState(
                optional(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA),
                GpuFormat.RGBA8_UNORM,
                ColorTargetState.WRITE_COLOR,
            )
        )
        withDepthStencilState(optional())
    }

    @JvmField
    val Blend = newPipeline("blend") {
        withVertexShader(ClientShaders.Vertex.PlainPosTex)
        withFragmentShader(ClientShaders.Fragment.Blend)
        withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
        withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        withBindGroupLayout {
            withSampler("texture0")
        }
        withUniformBuffer(ClientUniformDefine.BLEND)
        withColorTargetState(ColorTargetState.DEFAULT)
    }

    /** Health-scaled red screen-edge vignette, evaluated by a dedicated shader pair. */
    @JvmField
    val LowHealthVignette = newPipeline("gui/low_health_vignette") {
        withSnippet(RenderPipelines.GUI_SNIPPET)
        withVertexShader(ClientShaders.Vertex.LowHealthVignette)
        withFragmentShader(ClientShaders.Fragment.LowHealthVignette)
        withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
        withCull(false)
    }

    /** Rounded SDF shadow for Onyx HUD cards; one quad with a continuous falloff. */
    @JvmField
    val OnyxSoftShadow = newPipeline("onyx/soft_shadow") {
        withSnippet(RenderPipelines.GUI_SNIPPET)
        withVertexShader(ClientShaders.Vertex.OnyxSoftShadow)
        withFragmentShader(ClientShaders.Fragment.OnyxSoftShadow)
        withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
    }

    /** Opai-only exterior shadow; body cutout prevents a dark inner ring on translucent shells. */
    @JvmField
    val OpaiIslandShadow = newPipeline("opai/island_shadow") {
        withSnippet(RenderPipelines.GUI_SNIPPET)
        withVertexShader(ClientShaders.Vertex.OnyxSoftShadow)
        withFragmentShader(ClientShaders.Fragment.OpaiIslandShadow)
        withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
        withCull(false)
    }

    /**
     * Music panel shadow. Same vertex layout as [OnyxSoftShadow] but a softer, dithered profile that
     * follows the corner radius, so the halo of a large card no longer shows the concentric rings the
     * layered rounded rectangles produced.
     *
     * @see ClientVertexFormats.GUI_ROUNDED_RECT
     */
    @JvmField
    val MusicPanelShadow = newPipeline("music/panel_shadow") {
        withSnippet(RenderPipelines.GUI_SNIPPET)
        withVertexShader(ClientShaders.Vertex.MusicPanelShadow)
        withFragmentShader(ClientShaders.Fragment.MusicPanelShadow)
        withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
    }

    /**
     * Analytic glow for the arraylist module. One quad per row, no stacked shadow layers.
     *
     * @see ClientVertexFormats.GUI_GLOW
     */
    @JvmField
    val ArrayListGlow = newPipeline("arraylist/glow") {
        withSnippet(RenderPipelines.GUI_SNIPPET)
        withVertexShader(ClientShaders.Vertex.ArrayListGlow)
        withFragmentShader(ClientShaders.Fragment.ArrayListGlow)
        withVertexBinding(0, ClientVertexFormats.GUI_GLOW)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
    }

    /**
     * Vertical half of the arraylist backdrop blur, mirrors [GuiBlurH] but along the other axis.
     */
    @JvmField
    val ArrayListBackdropBlurV = newPipeline("arraylist/backdrop_blur_v") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.ArrayListBackdropBlurV)
        withBindGroupLayout {
            withSampler("texture0")
            withUniformBuffer(ClientUniformDefine.GUI_BLUR_KERNEL)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    /**
     * Palette glow quad. Same closed form gaussian as [ArrayListGlow], but the fragment stage also
     * disperses the colour channels and boosts the edge, so the glow takes the palette colour.
     *
     * @see ClientVertexFormats.GUI_GLOW
     */
    @JvmField
    val ArrayListGlowTone = newPipeline("arraylist/glow_tone") {
        withSnippet(RenderPipelines.GUI_SNIPPET)
        withVertexShader(ClientShaders.Vertex.ArrayListGlow)
        withFragmentShader(ClientShaders.Fragment.ArrayListGlow2)
        withVertexBinding(0, ClientVertexFormats.GUI_GLOW)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
    }


    /**
     * SDF surface of an arraylist row, drawn by `shaders/gui/arraylist_row.fsh`.
     *
     * @see ClientVertexFormats.GUI_ROUNDED_RECT
     */
    @JvmField
    val ArraylistRow = newPipeline("arraylist/row") {
        withSnippet(RenderPipelines.GUI_SNIPPET)
        withVertexShader(ClientShaders.Vertex.ArrayListShape)
        withFragmentShader(ClientShaders.Fragment.ArrayListRow)
        withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
    }

    /**
     * Tilted light sweep of an arraylist row.
     *
     * @see ClientVertexFormats.GUI_ROUNDED_RECT
     */
    @JvmField
    val ArraylistSheen = newPipeline("arraylist/sheen") {
        withSnippet(RenderPipelines.GUI_SNIPPET)
        withVertexShader(ClientShaders.Vertex.ArrayListShape)
        withFragmentShader(ClientShaders.Fragment.ArrayListSheen)
        withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
    }

    /**
     * SDF stroke that follows the row outline.
     *
     * @see ClientVertexFormats.GUI_ROUNDED_RECT
     */
    @JvmField
    val ArraylistRim = newPipeline("arraylist/rim") {
        withSnippet(RenderPipelines.GUI_SNIPPET)
        withVertexShader(ClientShaders.Vertex.ArrayListShape)
        withFragmentShader(ClientShaders.Fragment.ArrayListRim)
        withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
    }

    // Music uses dedicated targets/pipelines; shared HUD blur is untouched.
    @JvmField
    val MusicBoxH = newPipeline("music/box_h") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.MusicBoxH)
        withBindGroupLayout { withSampler("texture0") }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    @JvmField
    val MusicBoxV = newPipeline("music/box_v") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.MusicBoxV)
        withBindGroupLayout { withSampler("texture0") }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    @JvmField
    val MusicFrost = newPipeline("music/frost") {
        withSnippet(RenderPipelines.GUI_SNIPPET)
        withVertexShader(ClientShaders.Vertex.MusicFrost)
        withFragmentShader(ClientShaders.Fragment.MusicFrost)
        withBindGroupLayout(BindGroupLayouts.SAMPLER0)
        withVertexBinding(0, ClientVertexFormats.GUI_ROUNDED_RECT)
        withPrimitiveTopology(PrimitiveTopology.QUADS)
    }

    @JvmField
    val ClickGuiGlassBlurH = newPipeline("clickgui/glass_blur_h") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.ClickGuiGlassBlurH)
        withBindGroupLayout {
            withSampler("texture0")
            withUniformBuffer(ClientUniformDefine.CLICKGUI_GLASS_BLUR)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    @JvmField
    val ClickGuiGlassBlurV = newPipeline("clickgui/glass_blur_v") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.ClickGuiGlassBlurV)
        withBindGroupLayout {
            withSampler("texture0")
            withUniformBuffer(ClientUniformDefine.CLICKGUI_GLASS_BLUR)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    @JvmField
    val MotionBlur = newPipeline("motionblur/accumulate") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.MotionBlur)
        withBindGroupLayout {
            withSampler("texture0")
            withSampler("historyTexture")
            withUniformBuffer(ClientUniformDefine.MOTION_BLUR)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    @JvmField
    val AtmosphereBlit = newPipeline("atmosphere/blit") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.AtmosphereBlit)
        withBindGroupLayout {
            withSampler("texture0")
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    @JvmField
    val MonochromeWorld = newPipeline("monochrome_world/composite") {
        screenQuadSnippet()
        withFragmentShader(ClientShaders.Fragment.MonochromeWorld)
        withBindGroupLayout {
            withSampler("SceneSampler")
            withSampler("DepthSampler")
            withUniformBuffer(ClientUniformDefine.MONOCHROME_WORLD)
        }
        withCull(false)
        withColorTargetState(ColorTargetState.DEFAULT)
        withDepthStencilState(optional())
    }

    object IceVaporBlade {
        @JvmField
        val Blur = newPipeline("ice_vapor_blade/blur") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.IceVaporBladeBlur)
            withBindGroupLayout {
                withSampler("SrcItemTex")
                withSampler("SrcSwordTex")
                withUniformBuffer(ClientUniformDefine.ICE_VAPOR_BLUR)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Sim = newPipeline("ice_vapor_blade/sim") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.IceVaporBladeSim)
            withBindGroupLayout {
                withSampler("PrevSmoke")
                withSampler("SwordCapture")
                withSampler("HaloField")
                withUniformBuffer(ClientUniformDefine.ICE_VAPOR_BLADE)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Composite = newPipeline("ice_vapor_blade/composite") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.IceVaporBladeComposite)
            withBindGroupLayout {
                withSampler("ItemCapture")
                withSampler("SwordCapture")
                withSampler("HaloField")
                withSampler("SmokeTex")
                withUniformBuffer(ClientUniformDefine.ICE_VAPOR_BLADE)
            }
            withCull(false)
            withColorTargetState(ColorTargetState(BlendFunction(
                BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_ALPHA, BlendFactor.ZERO, BlendFactor.ONE)))
            withDepthStencilState(optional())
        }
    }

    object TitleScreenBg {
        @JvmField
        val Aurora = newPipeline("titlescreen/aurora") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.TitleBgAurora)
            withBindGroupLayout {
                withUniformBuffer(ClientUniformDefine.THEME_BACKGROUND)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val FluxBlob = newPipeline("titlescreen/flux_blob") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.TitleBgFluxBlob)
            withBindGroupLayout {
                withUniformBuffer(ClientUniformDefine.THEME_BACKGROUND)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val FluxBubble = newPipeline("titlescreen/flux_bubble") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.TitleBgFluxBubble)
            withBindGroupLayout {
                withUniformBuffer(ClientUniformDefine.THEME_BACKGROUND)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }
    }

    object Skybox {
        @JvmField
        val Dome = newPipeline("skybox/dome") {
            withVertexShader(ClientShaders.Vertex.SkyboxDome)
            withFragmentShader(ClientShaders.Fragment.SkyboxDome)
            withBindGroupLayout {
                withUniformBuffer(ClientUniformDefine.SKYBOX)
            }
            withVertexBinding(0, DefaultVertexFormat.POSITION)
            withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val TokyoDome = newPipeline("skybox/tokyo_dome") {
            withVertexShader(ClientShaders.Vertex.SkyboxDome)
            withFragmentShader(ClientShaders.Fragment.TokyoSkyboxDome)
            withBindGroupLayout {
                withUniformBuffer(ClientUniformDefine.SKYBOX)
                withSampler("TokyoSkyTex")
            }
            withVertexBinding(0, DefaultVertexFormat.POSITION)
            withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Blit = newPipeline("skybox/blit") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.Blit)
            withBindGroupLayout {
                withSampler("texture0")
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }
    }

    object DeltaKnife {
        @JvmField
        val BladeOpaque = newPipeline("delta_knife/blade_opaque") {
            withVertexShader(ClientShaders.Vertex.DeltaKnife)
            withFragmentShader(ClientShaders.Fragment.DeltaKnife)
            withBindGroupLayout {
                withSampler("BaseSampler")
                withSampler("MraSampler")
                withSampler("NormalSampler")
                withSampler("MaskSampler")
                withSampler("PatternSampler")
                withUniformBuffer(ClientUniformDefine.DELTA_KNIFE)
            }
            withVertexBinding(0, ClientVertexFormats.DELTA_KNIFE)
            withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, true))
        }

        @JvmField
        val ScreenTranslucent = newPipeline("delta_knife/screen_translucent") {
            withVertexShader(ClientShaders.Vertex.DeltaKnife)
            withFragmentShader(ClientShaders.Fragment.DeltaKnife)
            withBindGroupLayout {
                withSampler("BaseSampler")
                withSampler("MraSampler")
                withSampler("NormalSampler")
                withSampler("MaskSampler")
                withSampler("PatternSampler")
                withUniformBuffer(ClientUniformDefine.DELTA_KNIFE)
            }
            withVertexBinding(0, ClientVertexFormats.DELTA_KNIFE)
            withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            withCull(false)
            withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
            withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        }
    }

    object NeoRaven {
        @JvmField
        val HitAfterimageComposite = newPipeline("neoraven/hit_afterimage_composite") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.HitAfterimageComposite)
            withBindGroupLayout {
                withSampler("coreTex")
                withSampler("coreDepth")
                withSampler("shellTex")
                withSampler("shellDepth")
                withSampler("sceneDepth")
                withUniformBuffer(ClientUniformDefine.BLEND)
            }
            withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
            withDepthStencilState(optional())
        }
    }

    object KawaseBlur {
        @JvmField
        val Down = newPipeline("kawase_blur/down") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.KawaseDown)
            withBindGroupLayout {
                withSampler("Sampler0")
                withUniformBuffer(ClientUniformDefine.KAWASE_BLUR_PASS)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Up = newPipeline("kawase_blur/up") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.KawaseUp)
            withBindGroupLayout {
                withSampler("Sampler0")
                withUniformBuffer(ClientUniformDefine.KAWASE_BLUR_PASS)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }
    }

    object HazeFilter {
        @JvmField
        val Composite = newPipeline("haze_filter/composite") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.HazeFilterComposite)
            withBindGroupLayout {
                withSampler("SceneSampler")
                withSampler("BlurSampler")
                withSampler("DepthSampler")
                withUniformBuffer(ClientUniformDefine.HAZE_FILTER)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }
    }

    object JelloRain {
        @JvmField
        val Trace = newPipeline("jello_rain/trace") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.JelloRainTrace)
            withBindGroupLayout {
                withSampler("DepthSampler")
                withSampler("SceneSampler")
                withSampler("ExposureSampler")
                withUniformBuffer(ClientUniformDefine.JELLO_RAIN)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Composite = newPipeline("jello_rain/composite") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.JelloRainComposite)
            withBindGroupLayout {
                withSampler("SceneSampler")
                withSampler("ReflectionSampler")
                withSampler("DepthSampler")
                withUniformBuffer(ClientUniformDefine.JELLO_RAIN_COMP)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }
    }

    object GroundReflection {
        @JvmField
        val Surface = newPipeline("ground_reflection/surface") {
            withVertexShader(ClientShaders.Vertex.GroundReflectionSurface)
            withFragmentShader(ClientShaders.Fragment.GroundReflection)
            withBindGroupLayout {
                withSampler("SceneSampler")
                withSampler("WorldMapSampler")
                withUniformBuffer(ClientUniformDefine.GROUND_REFLECTION)
            }
            withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
            withColorTargetState(
                ColorTargetState(
                    BlendFunction(
                        BlendFactor.ONE,
                        BlendFactor.ONE_MINUS_SRC_ALPHA,
                        BlendFactor.ZERO,
                        BlendFactor.ONE,
                    )
                )
            )
            withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        }

        @JvmField
        val SurfaceStdZ = newPipeline("ground_reflection/surface_stdz") {
            withVertexShader(ClientShaders.Vertex.GroundReflectionSurface)
            withFragmentShader(ClientShaders.Fragment.GroundReflection)
            withBindGroupLayout {
                withSampler("SceneSampler")
                withSampler("WorldMapSampler")
                withUniformBuffer(ClientUniformDefine.GROUND_REFLECTION)
            }
            withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
            withColorTargetState(
                ColorTargetState(
                    BlendFunction(
                        BlendFactor.ONE,
                        BlendFactor.ONE_MINUS_SRC_ALPHA,
                        BlendFactor.ZERO,
                        BlendFactor.ONE,
                    )
                )
            )
            withDepthStencilState(DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL, false))
        }
    }

    object HandWater {
        @JvmField
        val Mask = newPipeline("hand_water/mask") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.HandWaterMask)
            withBindGroupLayout {
                withSampler("CaptureColor")
                withSampler("CaptureDepth")
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Expand = newPipeline("hand_water/expand") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.HandWaterExpand)
            withBindGroupLayout {
                withSampler("Sampler0")
                withUniformBuffer(ClientUniformDefine.HAND_WATER_FILTER)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Smooth = newPipeline("hand_water/smooth") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.HandWaterSmooth)
            withBindGroupLayout {
                withSampler("Sampler0")
                withUniformBuffer(ClientUniformDefine.HAND_WATER_FILTER)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Aurora = newPipeline("hand_water/aurora") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.HandWaterAurora)
            withBindGroupLayout {
                withSampler("Sampler0")
                withSampler("OriginalMask")
                withUniformBuffer(ClientUniformDefine.HAND_WATER_AURORA)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val TrailCopy = newPipeline("hand_water/trail_copy") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.HandWaterTrail)
            withBindGroupLayout {
                withSampler("Sampler0")
                withUniformBuffer(ClientUniformDefine.HAND_WATER_TRAIL)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val TrailAdd = newPipeline("hand_water/trail_add") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.HandWaterTrail)
            withBindGroupLayout {
                withSampler("Sampler0")
                withUniformBuffer(ClientUniformDefine.HAND_WATER_TRAIL)
            }
            withCull(false)
            withColorTargetState(ColorTargetState(BlendFunction(BlendFactor.ONE, BlendFactor.ONE)))
            withDepthStencilState(optional())
        }

        @JvmField
        val BlitPremult = newPipeline("hand_water/blit_premult") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.HandWaterBlit)
            withBindGroupLayout {
                withSampler("Sampler0")
            }
            withCull(false)
            withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
            withDepthStencilState(optional())
        }
    }

    object Music {
        @JvmField
        val SonnetAdditiveQuads = newPipeline("music/sonnet_additive_quads") {
            withSnippet(RenderPipelines.GUI_TEXTURED_SNIPPET)
            withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
            withColorTargetState(
                ColorTargetState(
                    BlendFunction(BlendFactor.SRC_ALPHA, BlendFactor.ONE, BlendFactor.ZERO, BlendFactor.ONE)
                )
            )
            withDepthStencilState(optional())
        }
    }

    object WorldSprites {
        @JvmField
        val TranslucentDepthRead = newPipeline("world_sprites/translucent_depth_read") {
            withSnippet(RenderPipelines.GUI_TEXTURED_SNIPPET)
            withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
            withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
            withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        }

        @JvmField
        val AdditiveDepthRead = newPipeline("world_sprites/additive_depth_read") {
            withSnippet(RenderPipelines.GUI_TEXTURED_SNIPPET)
            withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
            withColorTargetState(
                ColorTargetState(
                    BlendFunction(BlendFactor.SRC_ALPHA, BlendFactor.ONE, BlendFactor.ZERO, BlendFactor.ONE)
                )
            )
            withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        }
    }

    object Astronaut {
        @JvmField
        val HitCapsule = newPipeline("astronaut/hit_capsule") {
            withVertexShader(ClientShaders.Vertex.AstronautHitCapsule)
            withFragmentShader(ClientShaders.Fragment.AstronautHitCapsule)
            withBindGroupLayout {
                withUniformBuffer(ClientUniformDefine.ASTRONAUT_HIT)
            }
            withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
            withColorTargetState(
                ColorTargetState(
                    BlendFunction(BlendFactor.ONE, BlendFactor.ONE, BlendFactor.ZERO, BlendFactor.ONE)
                )
            )
            withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        }

        @JvmField
        val HitRing = newPipeline("astronaut/hit_ring") {
            withVertexShader(ClientShaders.Vertex.AstronautHitRing)
            withFragmentShader(ClientShaders.Fragment.AstronautHitRing)
            withBindGroupLayout {
                withUniformBuffer(ClientUniformDefine.ASTRONAUT_HIT)
            }
            withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
            withColorTargetState(
                ColorTargetState(
                    BlendFunction(BlendFactor.ONE, BlendFactor.ONE, BlendFactor.ZERO, BlendFactor.ONE)
                )
            )
            withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        }
    }

    object PharosLight {
        @JvmField
        val FxQuad = newPipeline("pharos_light/fx_quad") {
            withVertexShader(ClientShaders.Vertex.PharosFxQuad)
            withFragmentShader(ClientShaders.Fragment.PharosFxQuad)
            withBindGroupLayout {
                withSampler("DepthSampler")
                withUniformBuffer(ClientUniformDefine.PHAROS_FX_QUAD)
            }
            withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
            withColorTargetState(
                ColorTargetState(
                    BlendFunction(BlendFactor.ONE, BlendFactor.ONE, BlendFactor.ONE, BlendFactor.ONE)
                )
            )
            withDepthStencilState(optional())
        }

        @JvmField
        val BloomExtract = newPipeline("pharos_light/bloom_extract") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.PharosBloomExtract)
            withBindGroupLayout {
                withSampler("SceneSampler")
                withSampler("FxEmissionSampler")
                withSampler("DepthSampler")
                withUniformBuffer(ClientUniformDefine.PHAROS_LIGHT)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Composite = newPipeline("pharos_light/composite") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.PharosLightComposite)
            withBindGroupLayout {
                withSampler("SceneSampler")
                withSampler("FxEmissionSampler")
                withSampler("BloomNearSampler")
                withSampler("BloomWideSampler")
                withSampler("DepthSampler")
                withUniformBuffer(ClientUniformDefine.PHAROS_LIGHT)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }
    }

    object FlowingFog {
        @JvmField
        val March = newPipeline("flowing_fog/march") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.FlowingFogMarch)
            withBindGroupLayout {
                withSampler("DepthSampler")
                withUniformBuffer(ClientUniformDefine.FLOWING_FOG)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Blur = newPipeline("flowing_fog/blur") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.FlowingFogBlur)
            withBindGroupLayout {
                withSampler("FogSampler")
                withSampler("DepthSampler")
                withUniformBuffer(ClientUniformDefine.FLOWING_FOG)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Upsample = newPipeline("flowing_fog/upsample") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.FlowingFogUpsample)
            withBindGroupLayout {
                withSampler("FogLowSampler")
                withSampler("DepthSampler")
                withUniformBuffer(ClientUniformDefine.FLOWING_FOG)
            }
            withCull(false)
            withColorTargetState(
                ColorTargetState(
                    BlendFunction(
                        BlendFactor.ONE,
                        BlendFactor.ONE_MINUS_SRC_ALPHA,
                        BlendFactor.ONE,
                        BlendFactor.ONE_MINUS_SRC_ALPHA,
                    )
                )
            )
            withDepthStencilState(optional())
        }
    }

    object DomainExpansion {
        @JvmField
        val Dome = newPipeline("domain_expansion/dome") {
            screenQuadSnippet()
            withFragmentShader(ClientShaders.Fragment.DomainExpansionDome)
            withBindGroupLayout {
                withSampler("SceneSampler")
                withSampler("DepthSampler")
                withUniformBuffer(ClientUniformDefine.DOMAIN_EXPANSION)
            }
            withCull(false)
            withColorTargetState(ColorTargetState.DEFAULT)
            withDepthStencilState(optional())
        }

        @JvmField
        val Mote = newPipeline("domain_expansion/mote") {
            withVertexShader(ClientShaders.Vertex.DomainMote)
            withFragmentShader(ClientShaders.Fragment.DomainMote)
            withBindGroupLayout {
                withUniformBuffer(ClientUniformDefine.DOMAIN_MOTE)
            }
            withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
            withPrimitiveTopology(PrimitiveTopology.QUADS)
            withCull(false)
            withColorTargetState(
                ColorTargetState(
                    BlendFunction(BlendFactor.ONE, BlendFactor.ONE, BlendFactor.ZERO, BlendFactor.ONE)
                )
            )
            withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        }
    }

    /**
     * Precompile
     */
    fun precompile() {
        BROWSER
        GUI
        IceVaporBlade
        Skybox
        DeltaKnife
        TitleScreenBg
        NeoRaven
        KawaseBlur
        HazeFilter
        JelloRain
        GroundReflection
        HandWater
        MonochromeWorld
        Music
        WorldSprites
        Astronaut
        PharosLight
        FlowingFog
        DomainExpansion

        renderPipelines.fastIterator().forEach { (_, pipeline) ->
            gpuDevice.compilePipeline(pipeline, ClientShaders, Util.backgroundExecutor())
        }
        logger.info("Registered ${renderPipelines.size} Render Pipelines.")
    }

}
