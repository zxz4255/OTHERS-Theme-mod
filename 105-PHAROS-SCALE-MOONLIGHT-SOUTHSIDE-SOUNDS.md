# 105 — Pharos Scale, Moonlight ArrayList, SouthsideNextGen HUD & ClickGUI, HeldItemSpin Block Suppression, and Toggle/ClickGUI Sounds

## Summary of Changes

1. **PharosHUD Per-Card Scaling** (`features/module/modules/render/pharos/ModulePharosHud.kt`)
   - Added `scale` slider (`0.5f..2.5f`, default `1.0f`, suffix `"x"`) to all 10 card groups: Watermark, ArrayList, TargetHUD, Potions, Hotbar, ArmorDock, Blocks, MusicCard, Scoreboard, and Notifications.
   - Widened `NametagsGroup.scale` from its previous range to `0.50f..2.50f`.
   - Added `withCardScale(...)` canvas scaling helper; updated TargetHUD (`UiDraw.currentCanvasScale` save/restore), MusicCard (scaled `lastMusicCardX/Y/W/H` and drag bounds), Scoreboard, and `lastArrayListBottomY`.

2. **Moonlight ArrayList (`ModuleMoonlightArrayList`)** — 11 styles, 100% native
   - New files:
     - `features/module/modules/render/moonlightarraylist/MoonlightArrayListColors.kt`
     - `features/module/modules/render/moonlightarraylist/ModuleMoonlightArrayList.kt`
   - Copied 8 EdMoonlight TTFs to `src/main/resources/assets/liquidbounce/fonts/moonlight/` and registered 7 faces in `render/FontManager.kt`: `Jello Light`, `Lumen Regular`, `WQY`, `Surge Arial`, `Exhibition`, `Product Sans` (regular + bold), `SFUI`.
   - Registered `ModuleMoonlightArrayList` in `features/module/ModuleManager.kt`.

3. **SouthsideNextGen HUD & ClickGUI (`ModuleSouthsideHud`, `SouthsideClickGuiScreen`, `SouthsideHudEditorScreen`)** — 100% native
   - New files:
     - `features/module/modules/render/southside/ModuleSouthsideHud.kt`
     - `ui/clickgui/southside/SouthsideTheme.kt`
     - `ui/clickgui/southside/SouthsideHudEditorScreen.kt`
     - `ui/clickgui/southside/SouthsideClickGuiScreen.kt`
   - Added assets under `src/main/resources/assets/liquidbounce/textures/southside/`: `watermark.png`, `logo.png` (128×128).
   - Registered `ModuleSouthsideHud` in `features/module/ModuleManager.kt`.
   - Added `ClickGuiStyle.SOUTHSIDE` and dispatch logic to `ModuleClickGui.kt`.
   - Updated `NativeScreens.isClientScreen` and `NativeScreens.isTyping` in `ui/clickgui/TabbedClickGuiScreen.kt`.
   - Supports interactive HUD editor with drag, edge/center snapping lines, bottom-right scale handle (`0.4f..3.0f`), right-click lock toggle, `R` reset, and persistent favorites (`southside_favorites.txt`).

4. **HeldItemSpin Blocking Suppression**
   - Updated `ModuleHeldItemSpin.kt` with `shouldSuppressForBlock(entity, hand, item)`.
   - Wired `MixinHeldSpinFirstPerson.java` and `MixinHeldSpinThirdPerson.java` to pass hand/state/item context into `withFirstPerson(...)` / `withThirdPerson(...)`.

5. **Notification Toggle Sounds**
   - Added `features/module/modules/render/notifications/NotificationToggleSound.kt`.
   - Wired into `ModuleNotifications.kt`, `CombatAndNotificationHudComponents.kt`, `ModulePharosHud.kt`, and `ModuleSouthsideHud.kt`.

6. **ClickGUI Open/Close Sounds**
   - Converted MP3s from `clickgui-sounds.zip` to `src/main/resources/assets/liquidbounce/sounds/clickgui_open.ogg` and `clickgui_close.ogg` (OGG Vorbis, 48 kHz stereo, 3.012 s, 24,562 bytes each).
   - Note: Both source MP3s in `clickgui-sounds.zip` were byte-identical (SHA-256 `b7e8b55ede2dbd7be12fff5dd44b273b6213dd01c19a2cb559196378ed8f75bb`), so the open and close sounds currently share the same audio content. Replace `clickgui_close.ogg` (or `clickgui_open.ogg`) if distinct sounds are desired.
   - Registered both events in `src/main/resources/assets/liquidbounce/sounds.json`.
   - Added `toggleSound`, `toggleSoundVolume`, `OPEN_SOUND`, `CLOSE_SOUND`, `suppressSoundOnce`, and `playGuiSound(open)` to `ModuleClickGui.kt`.

7. **Localization**
   - Updated `src/main/resources/resources/liquidbounce/lang/zh_cn_ui.json` (valid JSON, `modules` count = 286).

## Verification Notes
- Full Gradle compilation was **not** run in this sandbox because JDK 25 is not installed (only JDK 21 and JDK 11 are available).
- Performed static verification across all 17 created/modified source files: balanced braces/parentheses, zero NULL/TODO/FIXME markers, `sounds.json` & `zh_cn_ui.json` validation, `FontManager.kt` family registrations, `ModuleManager.kt` registrations, `NativeScreens` wiring, `NotificationToggleSound` references, `ModuleHeldItemSpin` suppression wiring, and MC 26.3 API signature cross-checks against the extracted Fabric 26.3 sources.
- Fixed one subtle Kotlin smart-cast issue in `SouthsideClickGuiScreen.kt` (replaced local `isToggle`/`isMode` boolean checks with direct `is ToggleableValueGroup` / `is ModeValueGroup<*>` checks).
