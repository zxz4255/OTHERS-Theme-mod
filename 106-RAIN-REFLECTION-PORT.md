# 106 — Port `RainReflections` (from `27ec64fe`) + Full First-Person Coverage + Black Patch Fix + Dry `GroundReflect` Mode

## Source Ported
- Commit: `27ec64fe5b720ec364135d8db69ccfc733a64250` (`https://github.com/zxz4255/Pojavbouncenew-Nextgen`)
- Files added:
  - `src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/render/rainreflection/ModuleRainReflections.kt`
  - `src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/render/rainreflection/RainReflectionRenderer.kt`
  - `src/main/resources/resources/liquidbounce/shaders/rain_reflection/rain_reflection_surface.vsh`
  - `src/main/resources/resources/liquidbounce/shaders/rain_reflection/rain_reflection_surface.fsh`
- Files wired:
  - `render/ClientUniformDefine.kt` (`RAIN_REFLECTION`, 15 × `vec4`)
  - `render/ClientShaders.kt` (`Vertex.RainReflectionSurface`, `Fragment.RainReflectionSurface`)
  - `render/ClientRenderPipelines.kt` (`RainReflection.Surface`, added to `precompile()`)
  - `injection/mixins/minecraft/render/MixinGameRenderer.java` (`@Shadow gameRenderState`, `closeResources`, `render`)
  - `features/module/ModuleManager.kt` (`ModuleRainReflections`)
  - `resources/resources/liquidbounce/lang/{en_us,zh_cn,zh_cn_ui}.json`

Existing `ModuleReflection` / `WorldReflectionRenderer` was kept untouched alongside it.

## Minimal Targeted Fixes Applied

1. **Fixed dark/black patches around the player**
   - `RainReflectionRenderer.kt` (`sampleColumnPacked`): lifted `MapColor.NONE` (`0x000000`) / near-black blocks to a neutral slate fallback (`0x6E, 0x76, 0x82`) and enforced alpha byte `>= 1` so GL4ES/Vulkan/OpenGL never zero-out RGB when sampling RGBA8.
   - `rain_reflection_surface.fsh`:
     - Raised self-hit voxel guard (`surfWorldY + 0.35` → `0.52`) to prevent tiny slabs/steps/carpets near the player's feet from triggering immediate dark hits.
     - Added `safeAlbedo` floor, raised `skyAmb` floor (`0.12` → `0.48`), raised `lightMod` floor (`0.16` → `0.46`, `0.55` in `pureReflect`), increased `offScreenFallback` sky mix (`0.26` → `0.58`), lifted `tintedRefl` (`0.68` → `0.82`).
     - Drastically reduced wet-ground darkening (`dampMask * 0.06 + puddleMask * 0.10`, max `0.22` instead of `0.56`; `0.0` in `pureReflect`).

2. **Fixed forward-only reflection so all sides / near-foot first-person views reflect continuously**
   - `rain_reflection_surface.fsh`:
     - Moved the `nearSceneFill` upper-screen / peripheral fallback outside the `else if` branch so it runs for **both** `hitVoxel == true` (whenever `screenCoverage < 0.98`) and `hitVoxel == false`.
     - Replaced the sharp `step(surfUv.y - 0.01, hitUv.y)` cliff with `smoothstep(surfUv.y - 0.04, surfUv.y + 0.02, hitUv.y)` and softened horizontal edge falloff (`0.085` → `0.045`).
     - Side / behind-camera voxel hits blend smoothly into bright procedural sky + relaxed upper `SceneSampler` instead of dropping to dark wall albedo.
   - `ModuleRainReflections.kt`: adjusted defaults slightly (`nearReflection = 0.62f`, `nearSceneFill = 0.85f`).

3. **Ground-Only Reflection Mode Without Rain (`SurfaceMode.GROUND_REFLECT` / `仅地面反射(无雨)`)**
   - Always active regardless of `OnlyWhileRaining` (`effectiveRain = 1.0f`, `worldRain = 0.0f`).
   - Bypasses `SkyExposedOnly` and `CheckBiome` so indoor, shaded, and under-tree ground blocks all reflect continuously.
   - Forces `allowWater = false`, `overcast = 0.0`, `rippleFlag = 0.0`, `waveAmt = 0.0`, `puddleMask = 1.0`, `dampMask = 0.0`, `darken = 0.0`.
   - Localized `GroundReflect` as `仅地面反射(无雨)` in `zh_cn_ui.json`.

## Verification Notes
- Full Gradle build was not executed (JDK 25 unavailable in this sandbox; only JDK 21/11 installed) and `glslangValidator` is not installed.
- Verified statically:
  - UBO layout matches exactly: 15 `putVec4` calls == 15 `vec4` in `.vsh` == 15 `vec4` in `.fsh` == `repeat(15) { vec4 }` in `ClientUniformDefine.kt`.
  - Balanced braces/parentheses across all 9 created/modified source files.
  - `GameRenderState.levelRenderState` & `LevelRenderState.skyRenderState` verified in MC 26.3 sources.
  - All 3 lang JSON files validated (`zh_cn_ui.json` `modules` count = 287).
  - Shader variable references verified with zero leftover renamed identifiers.
