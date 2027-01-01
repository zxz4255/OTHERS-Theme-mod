# 107 — Southside ClickGUI & HUD 1:1 Rebuild + RainReflections Artifact Fixes

## 1. Real SouthsideNextGen / OneConfig Assets Bundled
- Rasterized all **21 real SVG icons** from `refs/SouthsideNextGen/src/main/resources/assets/` via headless Chromium to crisp `128×128` anti-aliased white-alpha PNGs under `src/main/resources/assets/liquidbounce/textures/southside/`:
  - `logo.png` (real `assets/southside/oc/icon_white.svg`, replacing the old squished logo)
  - `icons/{credits,client,combat,misc,movement,player,render,world,preferences,edit_hud,close,search,arrow_left,arrow_right,caret_right,heart_fill,heart_outline,dropdown_list,picker,southside_logo}.png`
- Bundled valid TrueType `minecraft_regular.ttf` (15.7 KB, verified `0x00010000` magic) and registered `"Minecraft Regular"` in `FontManager.kt` (no `.otf` files that fail Java `Font.TRUETYPE_FONT`).

## 2. Southside ClickGUI 1:1 Rebuild (`SouthsideTheme.kt`, `SouthsideClickGuiScreen.kt`)
- Exact `OneConfigGui.java` logical `1280×800` layout, `224px` sidebar (`GRAY_800_95`), `1056px` content (`GRAY_800`), `72px` header, `1px` `GRAY_700` dividers, `r=20` window with soft drop shadow.
- Exact `Colors.java` tokens, `ColorPalette` presets, `EaseOutExpo`, `EaseInBack`, `EaseOutBump`, `EaseInOutQuad`, `EaseInOutCubic`, `EaseInOutQuart`, `EaseOutQuad`, `BezierAnim`, and `ColorAnim(100ms)`.
- Sliding `PRIMARY_600` sidebar pill (`EaseOutExpo 300ms`), `MOD CONFIG` / `PERSONALIZATION` headers, real rasterized icons, bottom `Edit HUD` & destructive-hover `Close`.
- Exact `ModsPage` / `ModCard` (`244×119`, `r=12`, `4` cols, `260×135` step, `87px` top banner with centered `Minecraft Regular` title, `2px` divider, `32px` bottom toggle bar, `heart_fill`/`heart_outline` favorite pin button).
- Exact `ModConfigPage` / `OptionSubcategory` (`GRAY_900`, `r=20` cards, category filter pills, `42×24` `EaseOutBump` `ConfigSwitch`, `512px`-proportion `ConfigSlider` with `24×24` white thumb / inner dot + editable `84×32` `NumberInputField`, `ConfigDropdown` with `24×24` `PRIMARY_600` icon box + scrollable popup, color picker, keybind, text input).
- Exact `CreditsPage` port + `Preferences` page (animation toggle, GUI scale override, quick switch back to Default ClickGUI via `ModuleClickGui.cycleStyleFromWorld3d()`).
- Fixed Kotlin API checks: `ModuleManager.filter` (not private `.modules`), `ModeValueGroup.activeMode.tag` / `setByString`, `ModuleCategory.tag`, `UiDraw.ellipsize` (no `customFamily` arg), slider hit-rect `- scrollY`.

## 3. Southside HUD 1:1 Polish (`ModuleSouthsideHud.kt`)
- `WatermarkHud` (`SOUTHSIDE` mode): real `icon_white.svg` `15×15`, `rgba(129,129,129,180)`, `r=5`, `h=18.5`, `9.8px` `SEMIBOLD` white text, default `glow = true` (`rgba(167,166,166,180)`, blur `10`).
- `ArrayListHud` (`SOUTHSIDE` mode): sleek `6.5px` font, `rgba(32,32,32,100)` adaptive `3px` rounded corners, faster snap-out slide (`16f`), default `x=600f` auto-anchors flush right (`sw - 4f`) across all resolutions.
- `TargetHud`: default switched to authentic `VANILLA` card (`rgba(34,35,38,191)`, `r=7.5`, left glowing white bar, full-card `rgba(255,255,255,30)` HP fill, rounded player head).
- `PotionHud`: `138×33.5` proportions, `rgba(0,0,0,77)` background + `rgba(255,255,255,135)` progress bar with clipped inverted black text.

## 4. RainReflections Artifact Fixes (`ModuleRainReflections.kt`, `rain_reflection_surface.fsh`)
- **First-person white dome & concentric white ripple rings fixed**:
  - Disabled bright white ring glints (`rippleHighlight = vec3(0.0)`) and pale contour rings (`meniscusAdd = 0.0`).
  - Reduced puddle raindrop normal distortion (`1.10 -> 0.28`).
  - Lowered `nearReflection` default (`0.62 -> 0.12`) and `nearSceneFill` default (`0.85 -> 0.0`), replaced harsh `cOver` top-strip arc cutout with gentle atmospheric blend, and capped `effectiveMinFresnel = min(minFresnel, 0.18)` so even legacy saved configs cannot wash out the bottom half of the screen.
- **Top-down vertical blocky `1×1` grid squares fixed**:
  - Added `topDownFade = 1.0 - smoothstep(0.32, 0.72, facing)` to suppress off-screen voxel albedo projection when looking steeply down.
  - Added 3×3 weighted neighbor smoothing inside `traceVoxelColumns` + `tEnter > 0.25` guard against adjacent self-edge seams.
  - Added smooth `steepSkyAtten` and `reflViewAtten` falloff at steep top-down angles.

## Verification
- Static checks: balanced braces/parens/brackets on all 6 modified files; all 22 `SouthsideTheme` icon PNGs verified on disk; `minecraft_regular.ttf` verified present; zero stray `.otf` files; `RainReflectionData` UBO exact match (`15 × vec4`); zero `.toARGB()`, `.choiceName`, `.setMode(`, `.modeName`; all `UiDraw.*` call sites verified against `UiDraw.kt`.
- Note: JDK 25 / `glslangValidator` are not installed in this sandbox, so full Gradle/GLSL compilation runs on CI/local build.
