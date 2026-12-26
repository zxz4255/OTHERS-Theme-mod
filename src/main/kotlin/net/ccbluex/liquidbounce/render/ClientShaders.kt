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

import com.mojang.renderpearl.api.pipeline.ShaderSource
import com.mojang.renderpearl.api.pipeline.ShaderType
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap
import net.ccbluex.liquidbounce.LiquidBounce
import net.minecraft.resources.Identifier

sealed class ClientShaders(val type: ShaderType) : ShaderSource {

    private val shaders = Object2ObjectOpenHashMap<Identifier, String>()

    protected operator fun String.invoke(path: String): Identifier = newShader("${type.getName()}/${this}", path = path)

    object Vertex : ClientShaders(ShaderType.VERTEX) {

        @JvmField
        val MusicFrost = "music_frost"("shaders/music/frost.vsh")

        @JvmField
        val PlainPosTex = "plain_pos_tex"("shaders/position_tex.vert")

        @JvmField
        val PosRelativeToCamera = "pos_relative_to_camera"("shaders/relative_to_camera/position.vsh")

        @JvmField
        val PosColorRelativeToCamera = "pos_color_relative_to_camera"("shaders/relative_to_camera/position_color.vsh")

        @JvmField
        val Sobel = "sobel"("shaders/sobel.vert")

        @JvmField
        val PlainProjection = "plane_projection"("shaders/plane_projection.vert")

        @JvmField
        val Circle = "circle"("shaders/circle/circle.vsh")

        @JvmField
        val GuiCircleLut = "gui_circle_lut"("shaders/circle/gui_circle_lut.vsh")

        @JvmField
        val GuiRoundedRect = "gui_rounded_rect"("shaders/gui/rounded_rect.vsh")

        @JvmField
        val LowHealthVignette = "low_health_vignette"("shaders/low_health/low_health_vignette.vsh")

        @JvmField
        val OnyxSoftShadow = "onyx_soft_shadow"("shaders/gui/onyx_soft_shadow.vsh")

        @JvmField
        val ArrayListGlow = "arraylist_glow"("shaders/gui/arraylist_glow.vsh")

        /**
         * Shared vertex stage of the arraylist surface shaders (row fill, sheen band, rim light).
         */
        @JvmField
        val ArrayListShape = "arraylist_shape"("shaders/gui/arraylist_shape.vsh")

        @JvmField
        val GradientCircle = "gradient_circle"("shaders/circle/gradient_circle.vsh")

        /** Music panel shadow: analytic rounded-box falloff, one quad per light source. */
        @JvmField
        val MusicPanelShadow = "music_panel_shadow"("shaders/gui/music_panel_shadow.vsh")

        @JvmField
        val GuiCssBox = "gui_css_box"("shaders/gui/css_box.vsh")

        @JvmField
        val GuiRoundedTex = "gui_rounded_tex"("shaders/gui/rounded_tex.vsh")

        @JvmField
        val GuiInkReveal = "gui_ink_reveal"("shaders/gui/ink_reveal.vsh")

        @JvmField
        val ClickGuiLiquidGlass = "clickgui_liquid_glass"("shaders/clickgui/liquid_glass.vsh")

        @JvmField
        val RainGlass = "rain_glass"("shaders/clickgui/rain_glass.vsh")

        @JvmField
        val World3dHolo = "world3d_holo"("shaders/clickgui/world3d_holo.vsh")

        @JvmField
        val PharosHud = "pharos_hud"("shaders/pharos/pharos_hud.vsh")

        @JvmField
        val SkyboxDome = "skybox_dome"("shaders/skybox/onyx_sky.vsh")

        @JvmField
        val DeltaKnife = "delta_knife"("shaders/deltaknife/delta_knife.vsh")

        @JvmField
        val AstronautHitCapsule = "astronaut_hit_capsule"("shaders/astronaut/astronaut_hit_capsule.vsh")

        @JvmField
        val AstronautHitRing = "astronaut_hit_ring"("shaders/astronaut/astronaut_hit_ring.vsh")

        @JvmField
        val GroundReflectionSurface = "ground_reflection_surface"("shaders/ground_reflection/ground_reflection.vsh")

        @JvmField
        val PharosFxQuad = "pharos_fx_quad"("shaders/pharos_light/pharos_fx_quad.vsh")

        @JvmField
        val DomainMote = "domain_mote"("shaders/domain_expansion/domain_mote.vsh")

    }

    object Fragment : ClientShaders(ShaderType.FRAGMENT) {

        @JvmField
        val MusicFrost = "music_frost"("shaders/music/frost.fsh")

        @JvmField
        val MusicBoxH = "music_box_h"("shaders/music/box_h.fsh")

        @JvmField
        val MusicBoxV = "music_box_v"("shaders/music/box_v.fsh")

        @JvmField
        val BgraPosTex = "bgra_pos_tex_color"("shaders/bgra_position_tex_color.frag")

        @JvmField
        val FontMask = "font_mask"("shaders/font_mask.frag")

        @JvmField
        val PosRelativeToCamera = "pos_relative_to_camera"("shaders/relative_to_camera/position.fsh")

        @JvmField
        val Blit = "blit"("shaders/blit.frag")

        @JvmField
        val Chams = "chams"("shaders/chams.frag")

        @JvmField
        val Blend = "blend"("shaders/blend.frag")

        @JvmField
        val GuiBlurH = "blur_h"("shaders/blur/ui_blur_h.frag")

        @JvmField
        val GuiBlurV = "blur_v"("shaders/blur/ui_blur_v.frag")

        @JvmField
        val Glow = "glow"("shaders/glow/glow.frag")

        @JvmField
        val ItemChamsEffects = "item_chams_effects"("shaders/item_chams/effects.frag")

        @JvmField
        val GlowEspExtract = "glow_esp_extract"("shaders/glow_esp/extract.frag")

        @JvmField
        val GlowEspBlur = "glow_esp_blur"("shaders/glow_esp/blur.frag")

        @JvmField
        val GlowEspComposite = "glow_esp_composite"("shaders/glow_esp/composite.frag")

        @JvmField
        val EspPharosExtract = "esp_pharos_extract"("shaders/outline/esp_pharos_extract.fsh")

        @JvmField
        val EspPharosGlow = "esp_pharos_glow"("shaders/outline/esp_pharos_glow.fsh")

        @JvmField
        val GlowEspRemoveMask = "glow_esp_remove_mask"("shaders/glow_esp/remove_mask.frag")

        @JvmField
        val EntityEmissionExtract = "entity_emission_extract"("shaders/entity_emission/extract.frag")

        @JvmField
        val EntityEmissionBlur = "entity_emission_blur"("shaders/entity_emission/blur.frag")

        @JvmField
        val EntityEmissionDownsample = "entity_emission_downsample"("shaders/entity_emission/downsample.frag")

        @JvmField
        val EntityEmissionComposite = "entity_emission_composite"("shaders/entity_emission/composite.frag")

        @JvmField
        val EntityEmissionRemoveMask = "entity_emission_remove_mask"("shaders/entity_emission/remove_mask.frag")

        @JvmField
        val ItemChamsRecolor = "item_chams_recolor"("shaders/item_chams/recolor.frag")

        @JvmField
        val ItemChamsTrail = "item_chams_trail"("shaders/item_chams/trail.frag")

        @JvmField
        val EntityOutline = "outline"("shaders/outline/entity_outline.frag")

        @JvmField
        val RoundedRect = "rounded_rect"("shaders/circle/rounded_rect.fsh")

        @JvmField
        val GuiCircleLut = "gui_circle_lut"("shaders/circle/gui_circle_lut.fsh")

        @JvmField
        val GuiRoundedRect = "gui_rounded_rect"("shaders/gui/rounded_rect.fsh")

        @JvmField
        val LowHealthVignette = "low_health_vignette"("shaders/low_health/low_health_vignette.fsh")

        @JvmField
        val OnyxSoftShadow = "onyx_soft_shadow"("shaders/gui/onyx_soft_shadow.fsh")
        val OpaiIslandShadow = "opai_island_shadow"("shaders/gui/opai_island_shadow.fsh")

        @JvmField
        val ArrayListGlow = "arraylist_glow"("shaders/gui/arraylist_glow.fsh")

        @JvmField
        val ArrayListBackdropBlurV = "arraylist_backdrop_blur_v"("shaders/arraylist/backdrop_blur_v.fsh")

        /**
         * Palette glow: chromatic dispersion plus an edge boost on top of the analytic gaussian.
         */
        @JvmField
        val ArrayListGlow2 = "arraylist_glow2"("shaders/gui/arraylist_glow2.fsh")

        @JvmField
        val ArrayListRow = "arraylist_row"("shaders/gui/arraylist_row.fsh")

        @JvmField
        val ArrayListSheen = "arraylist_sheen"("shaders/gui/arraylist_sheen.fsh")

        @JvmField
        val ArrayListRim = "arraylist_rim"("shaders/gui/arraylist_rim.fsh")

        @JvmField
        val GradientCircle = "gradient_circle"("shaders/circle/gradient_circle.fsh")

        @JvmField
        val HeartSDF = "heart_sdf"("shaders/heart/heart.fsh")

        @JvmField
        val MusicPanelShadow = "music_panel_shadow"("shaders/gui/music_panel_shadow.fsh")

        @JvmField
        val GuiCssBox = "gui_css_box"("shaders/gui/css_box.fsh")

        @JvmField
        val GuiRoundedTex = "gui_rounded_tex"("shaders/gui/rounded_tex.fsh")

        @JvmField
        val GuiInkReveal = "gui_ink_reveal"("shaders/gui/ink_reveal.fsh")

        @JvmField
        val IceVaporBladeBlur = "ice_vapor_blade_blur"("shaders/ice_vapor_blade/ice_vapor_blur.fsh")

        @JvmField
        val IceVaporBladeSim = "ice_vapor_blade_sim"("shaders/ice_vapor_blade/ice_vapor_sim.fsh")

        @JvmField
        val IceVaporBladeComposite = "ice_vapor_blade_composite"("shaders/ice_vapor_blade/ice_vapor_composite.fsh")

        @JvmField
        val TitleBgAurora = "title_bg_aurora"("shaders/titlescreen/lb_aurora.fsh")

        @JvmField
        val TitleBgFluxBlob = "title_bg_flux_blob"("shaders/titlescreen/flux_blob.fsh")

        @JvmField
        val TitleBgFluxBubble = "title_bg_flux_bubble"("shaders/titlescreen/flux_bubble.fsh")

        @JvmField
        val HitAfterimageComposite = "hit_afterimage_composite"("shaders/afterimage/hit_afterimage_composite.fsh")

        @JvmField
        val ClickGuiGlassBlurH = "clickgui_glass_blur_h"("shaders/clickgui/glass_blur_h.fsh")

        @JvmField
        val ClickGuiGlassBlurV = "clickgui_glass_blur_v"("shaders/clickgui/glass_blur_v.fsh")

        @JvmField
        val ClickGuiLiquidGlass = "clickgui_liquid_glass"("shaders/clickgui/liquid_glass.fsh")

        @JvmField
        val LightPollutionGlass = "light_pollution_glass"("shaders/clickgui/light_pollution_glass.fsh")

        @JvmField
        val CentricPanel = "centric_panel"("shaders/clickgui/centric_panel.fsh")

        @JvmField
        val RainGlass = "rain_glass"("shaders/clickgui/rain_glass.fsh")

        @JvmField
        val PharosHud = "pharos_hud"("shaders/pharos/pharos_hud.fsh")

        @JvmField
        val World3dHolo = "world3d_holo"("shaders/clickgui/world3d_holo.fsh")

        @JvmField
        val World3dHoloSolid = "world3d_holo_solid"("shaders/clickgui/world3d_holo_solid.fsh")

        @JvmField
        val MotionBlur = "motion_blur"("shaders/motionblur/accumulate.fsh")

        @JvmField
        val AtmosphereBlit = "atmosphere_blit"("shaders/atmosphere/atmosphere_blit.fsh")

        @JvmField
        val SkyboxDome = "skybox_dome"("shaders/skybox/onyx_sky.fsh")

        @JvmField
        val TokyoSkyboxDome = "tokyo_skybox_dome"("shaders/skybox/tokyo_sky.fsh")

        @JvmField
        val MonochromeWorld = "monochrome_world"("shaders/monochrome_world/monochrome_world.fsh")

        @JvmField
        val GroundReflection = "ground_reflection"("shaders/ground_reflection/ground_reflection.fsh")

        @JvmField
        val DeltaKnife = "delta_knife"("shaders/deltaknife/delta_knife.fsh")

        @JvmField
        val KawaseDown = "kawase_down"("shaders/kawase_blur/kawase_down.fsh")

        @JvmField
        val KawaseUp = "kawase_up"("shaders/kawase_blur/kawase_up.fsh")

        @JvmField
        val HazeFilterComposite = "haze_filter_composite"("shaders/haze_filter/haze_composite.fsh")

        @JvmField
        val JelloRainTrace = "jello_rain_trace"("shaders/jello_rain/jello_rain_reflection.fsh")

        @JvmField
        val JelloRainComposite = "jello_rain_composite"("shaders/jello_rain/jello_rain_composite.fsh")

        @JvmField
        val HandWaterMask = "hand_water_mask"("shaders/hand_water/hand_mask.fsh")

        @JvmField
        val HandWaterExpand = "hand_water_expand"("shaders/hand_water/hand_expand.fsh")

        @JvmField
        val HandWaterSmooth = "hand_water_smooth"("shaders/hand_water/hand_smooth.fsh")

        @JvmField
        val HandWaterAurora = "hand_water_aurora"("shaders/hand_water/hand_aurora.fsh")

        @JvmField
        val HandWaterTrail = "hand_water_trail"("shaders/hand_water/hand_trail.fsh")

        @JvmField
        val HandWaterBlit = "hand_water_blit"("shaders/hand_water/hand_blit.fsh")

        @JvmField
        val AstronautHitCapsule = "astronaut_hit_capsule"("shaders/astronaut/astronaut_hit_capsule.fsh")

        @JvmField
        val AstronautHitRing = "astronaut_hit_ring"("shaders/astronaut/astronaut_hit_ring.fsh")

        @JvmField
        val PharosFxQuad = "pharos_fx_quad"("shaders/pharos_light/pharos_fx_quad.fsh")

        @JvmField
        val PharosBloomExtract = "pharos_bloom_extract"("shaders/pharos_light/pharos_bloom_extract.fsh")

        @JvmField
        val PharosLightComposite = "pharos_light_composite"("shaders/pharos_light/pharos_light_composite.fsh")

        @JvmField
        val FlowingFogMarch = "flowing_fog_march"("shaders/flowing_fog/flowing_fog_march.fsh")

        @JvmField
        val FlowingFogBlur = "flowing_fog_blur"("shaders/flowing_fog/flowing_fog_blur.fsh")

        @JvmField
        val FlowingFogUpsample = "flowing_fog_upsample"("shaders/flowing_fog/flowing_fog_upsample.fsh")

        @JvmField
        val DomainExpansionDome = "domain_expansion_dome"("shaders/domain_expansion/domain_expansion_dome.fsh")

        @JvmField
        val DomainMote = "domain_mote"("shaders/domain_expansion/domain_mote.fsh")

    }

    private fun newShader(id: String, path: String): Identifier {
        val k = LiquidBounce.identifier("shader/$id")
        shaders.put(
            k,
            loadShaderSource(path),
        )?.let { error("Duplicated shader: $k") }
        return k
    }

    override fun getShader(identifier: Identifier, type: ShaderType): String? {
        if (type != this.type) return null
        return shaders[identifier]
    }

    override fun getInclude(id: Identifier): ShaderSource.CachedIncludeSource? = null

    override fun close() = Unit

    companion object Source : ShaderSource {
        override fun getShader(identifier: Identifier, shaderType: ShaderType): String? = when (shaderType) {
            ShaderType.VERTEX -> Vertex.getShader(identifier, shaderType)
            ShaderType.FRAGMENT -> Fragment.getShader(identifier, shaderType)
        }

        override fun getInclude(id: Identifier): ShaderSource.CachedIncludeSource? = null

        override fun close() = Unit
    }

}

private val LIQUIDBOUNCE_INCLUDE_REGEX = Regex("""^\s*#include\s+[<"]liquidbounce:([^>"]+)[>"]\s*$""")

private fun loadShaderSource(path: String, visited: Set<String> = emptySet()): String {
    check(path !in visited) { "Circular shader #include detected: $path" }
    val raw = LiquidBounce.resourceToString(path)
    if (!raw.contains("liquidbounce:")) {
        return raw
    }
    val nextVisited = visited + path
    return buildString(raw.length + 512) {
        val lines = raw.lines()
        lines.forEachIndexed { index, line ->
            val match = LIQUIDBOUNCE_INCLUDE_REGEX.matchEntire(line)
            if (match != null) {
                val subPath = match.groupValues[1].trimStart('/')
                val resolvedPath = if (subPath.startsWith("shaders/")) subPath else "shaders/$subPath"
                append(loadShaderSource(resolvedPath, nextVisited))
            } else {
                append(line)
            }
            if (index < lines.lastIndex) {
                append('\n')
            }
        }
    }
}
