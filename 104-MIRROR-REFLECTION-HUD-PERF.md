# 104 — Mirror reflection module, NeoInvManager / FpsKnife removed, HUD performance

## A. New module `MirrorReflection` (Render, 镜面反射)
Reproduces the polished-floor planar mirror from the reference screenshots: every flat floor shows a
clean upside-down image of players, NPCs, buildings and the sky. The image is slightly darkened,
softly blurred and fades with distance.

* `features/module/modules/render/mirror/ModuleMirrorReflection.kt`: settings: Strength, Fresnel,
  Darken, Blur, Tint, FadeDistance, MaxRayDistance, Steps, Resolution, SkyFallback, Flatness,
  RejectSmallSurfaces, Thickness, EdgeFade, ContactSharpness.
* `.../mirror/MirrorReflectionRenderer.kt`: two full-screen passes in `WorldRenderEvent`.
  1. `reflection/mirror_reflect_trace.fsh` (reduced resolution, half by default): a depth-derived
     normal check plus a large-plane check pick the floor pixels. The view ray is reflected about
     the exact world-up axis and ray-marched (quadratic steps, 6-step binary refine, thickness
     test, IGN jitter). Rays that miss fall back to the real sky pixels or the sky colour. Output is
     premultiplied.
  2. `reflection/mirror_reflect_composite.fsh`: a 13-tap depth-aware blur + upsample, blended
     `ONE, ONE_MINUS_SRC_ALPHA`.
* No CPU block scanning and no chunk meshes, so the cost does not depend on the world. Skipped
  when an Iris shader pack is active, and when the camera is under water or lava.
* Registry: `ClientRenderPipelines.Reflection.MirrorReflect{Trace,Composite}`, `ClientShaders`,
  `ClientUniformDefine.MIRROR_REFLECTION` (16 vec4). Lang entries added to en_us, zh_cn and
  zh_cn_ui.
* `MirrorGround` and `WaterReflections` are untouched.
* Verified in an offscreen GL harness: both shaders compile, and a synthetic scene gives correct
  inverted reflections.

## B. NeoInvManager deleted
`modules/player/neoraven/` (ModuleNeoInvManager plus its 7 helpers) was removed. No other code
used these files. The module was unregistered and its lang keys removed.

## C. FpsKnife removed
The `modules/render/fpsknife/` package was deleted and the module unregistered. Mixin hooks were
reverted:
* `MixinFirstPersonHandsAndItems.submitHandsWithItems` HEAD hook removed.
* `MixinFirstPersonHandsAndItemsRenderer.shouldInstantlyReplaceVisibleItem` knife branch removed.

Lang keys removed, plus the zh_cn_ui `FpsKnife`, `Knife` and `KnifeScale` terms.

## D. HUD performance (no visual changes)
* `UiDraw.measureText`: width cache per renderer and style. It is flushed every second (so glyphs
  still loading are re-measured), capped at 4096 entries, and used on the render thread only.
* `HudComponentManager`:
  * `components` / `themeComponents` are cached snapshots, rebuilt only when the Components group
    changes. They used to allocate two lists on every access.
  * `isTweakEnabled`, called about 12 times per frame from the vanilla HUD mixins, now allocates
    nothing.
  * The render order uses a reused list with an in-place stable sort.
  * Positions are computed without `Pair` boxing (`HudComponent.updateHudPosition`).
* ArrayList: per-module cached label, tag and widths, a reused row list and comparators, and
  frame-stamp animation cleanup. No string formatting or concatenation in steady state.
* Scoreboard: entries, regex replacements and component widths are rebuilt at most every 50 ms
  (one tick). Drawing still runs every frame.
* Text: placeholder regex and `String.format` run at most every 50 ms; text without placeholders
  is passed straight through.
* KeyBinds: bound-module rows are cached for 250 ms, with `enabled` read live.
* TabGui: the sorted per-category module list is cached.
* Effects: `String.format` was replaced with manual formatting.

## Carried over from 103
Light-pollution ClickGUI glass stays flat like 098, with no specular rim or highlight sweeps; the white bloom is kept. 103 FpsKnife notes are obsolete now that the module is removed.
