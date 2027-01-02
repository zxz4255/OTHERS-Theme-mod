/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 */
package net.ccbluex.liquidbounce.ui.clickgui.codex

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.LiquidBounce
import net.ccbluex.liquidbounce.config.ConfigSystem
import net.ccbluex.liquidbounce.config.types.BindValue
import net.ccbluex.liquidbounce.config.types.FileValue
import net.ccbluex.liquidbounce.config.types.RangedValue
import net.ccbluex.liquidbounce.config.types.Value
import net.ccbluex.liquidbounce.config.types.ValueType
import net.ccbluex.liquidbounce.config.types.group.ModeValueGroup
import net.ccbluex.liquidbounce.config.types.group.ToggleableValueGroup
import net.ccbluex.liquidbounce.config.types.group.ValueGroup
import net.ccbluex.liquidbounce.config.types.list.ChoiceListValue
import net.ccbluex.liquidbounce.config.types.list.MultiChoiceListValue
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.command.CommandExecutor
import net.ccbluex.liquidbounce.features.command.CommandManager
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.ModuleCategory
import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleClickGui
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.ccbluex.liquidbounce.utils.client.mc
import net.ccbluex.liquidbounce.utils.input.InputBind
import net.minecraft.sounds.SoundEvents
import org.joml.Vector2f
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Strongly-typed Kotlin bridge connecting the Codex ClickGUI screen and AI tools
 * to LiquidBounce Nextgen's module, value, command, and config systems.
 */
object CodexBridge {

    const val CLIENT_NAME: String = "LiquidBounce"

    @JvmStatic
    fun clientVersion(): String = LiquidBounce.clientVersion

    @JvmStatic
    fun commandPrefix(): String = CommandManager.GlobalSettings.prefix

    @JvmStatic
    fun codexDir(): Path {
        val dir = ConfigSystem.rootFolder.toPath().resolve("codex")
        runCatching { Files.createDirectories(dir) }
        return dir
    }

    @JvmStatic
    fun workspaceDir(): Path {
        val dir = codexDir().resolve("work")
        runCatching { Files.createDirectories(dir) }
        return dir
    }

    enum class CodexCategory(
        val englishName: String,
        val zhName: String,
        val icon: Char,
        val lbCategory: ModuleCategory,
    ) {
        COMBAT("Combat", "战斗", '\uE2B3', ModuleCategories.COMBAT),
        MOVEMENT("Movement", "移动", '\uE3BC', ModuleCategories.MOVEMENT),
        PLAYER("Player", "玩家", '\uE19E', ModuleCategories.PLAYER),
        WORLD("World", "世界", '\uE0EB', ModuleCategories.WORLD),
        RENDER("Render", "渲染", '\uE0BE', ModuleCategories.RENDER),
        EXPLOIT("Exploit", "漏洞", '\uE20B', ModuleCategories.EXPLOIT),
        MISC("Misc", "杂项", '\uE0BA', ModuleCategories.MISC),
        FUN("Fun", "娱乐", '\uE1B3', ModuleCategories.FUN);

        fun getName(): String = englishName
        fun getDisplayName(): String = zhName
    }

    @JvmStatic
    fun categories(): Array<CodexCategory> = CodexCategory.entries.toTypedArray()

    @JvmStatic
    fun categoryOf(module: ClientModule): CodexCategory =
        CodexCategory.entries.firstOrNull { it.lbCategory == module.category } ?: CodexCategory.MISC

    @JvmStatic
    fun allModules(): List<ClientModule> = ModuleManager.toList()

    @JvmStatic
    fun modulesIn(category: CodexCategory): List<ClientModule> =
        ModuleManager.filter { it.category == category.lbCategory }

    @JvmStatic
    fun findModule(query: String?): ClientModule? {
        val q = query?.trim() ?: return null
        if (q.isEmpty()) return null
        return ModuleManager.firstOrNull { mod ->
            mod.name.equals(q, ignoreCase = true) ||
                mod.aliases.any { it.equals(q, ignoreCase = true) } ||
                UiLocalization.moduleName(mod.name).equals(q, ignoreCase = true)
        }
    }

    @JvmStatic
    fun moduleDisplayName(module: ClientModule): String = module.name

    @JvmStatic
    fun moduleDescription(module: ClientModule): String {
        val zh = UiLocalization.moduleName(module.name)
        val rawDesc = runCatching { module.description.get() }.getOrNull().orEmpty().trim()
        val validDesc = rawDesc.isNotEmpty() && !rawDesc.startsWith("liquidbounce.")
        return when {
            zh != module.name && validDesc -> "$zh · $rawDesc"
            zh != module.name -> zh
            validDesc -> rawDesc
            else -> "${categoryOf(module).zhName}模块"
        }
    }

    @JvmStatic
    fun isMomentary(module: ClientModule): Boolean =
        module.disableActivation || module.notActivatable

    @JvmStatic
    fun isEnabled(module: ClientModule): Boolean = module.enabled

    @JvmStatic
    fun toggleModule(module: ClientModule) {
        if (module === ModuleClickGui) {
            return
        }
        if (isMomentary(module)) {
            module.enabled = true
            module.enabled = false
            return
        }
        val next = !module.enabled
        module.enabled = next
        runCatching {
            mc.player?.playSound(
                if (next) SoundEvents.WOODEN_BUTTON_CLICK_ON else SoundEvents.WOODEN_BUTTON_CLICK_OFF,
                1.0f,
                if (next) 1.3f else 0.8f,
            )
        }
        saveConfigs()
    }

    @JvmStatic
    fun enabledModuleCount(): Int = ModuleManager.count { it.enabled }

    @JvmStatic
    fun formatBind(bind: InputBind): String {
        if (bind.isUnbound) return "无"
        val key = bind.boundKey
        val raw = key.displayName.string
        val shortKey = raw
            .removePrefix("key.keyboard.")
            .removePrefix("key.mouse.")
            .replace("left.shift", "LShift")
            .replace("right.shift", "RShift")
            .replace("left.control", "LCtrl")
            .replace("right.control", "RCtrl")
            .replace("left.alt", "LAlt")
            .replace("right.alt", "RAlt")
            .uppercase(Locale.ROOT)
        if (bind.modifiers.isEmpty()) return shortKey
        val mods = bind.modifiers.joinToString("+") { it.platformRenderName }
        return "$mods+$shortKey"
    }

    @JvmStatic
    fun hasModuleBind(module: ClientModule): Boolean = !module.bind.isUnbound

    @JvmStatic
    fun moduleBindText(module: ClientModule): String = formatBind(module.bind)

    @JvmStatic
    fun setModuleKeyBind(module: ClientModule, keyCode: Int) {
        if (keyCode == InputConstants.KEY_ESCAPE || keyCode == InputConstants.KEY_DELETE || keyCode == InputConstants.KEY_BACKSPACE || keyCode <= 0) {
            clearModuleBind(module)
            return
        }
        val key = InputConstants.Type.KEYBOARD.getOrCreate(keyCode)
        module.bindValue.set(module.bind.copy(boundKey = key))
        saveConfigs()
    }

    @JvmStatic
    fun setModuleMouseBind(module: ClientModule, button: Int) {
        if (button < 2) return
        val key = InputConstants.Type.MOUSE.getOrCreate(button)
        module.bindValue.set(module.bind.copy(boundKey = key))
        saveConfigs()
    }

    @JvmStatic
    fun clearModuleBind(module: ClientModule) {
        module.bindValue.set(InputBind.UNBOUND)
        saveConfigs()
    }

    @JvmStatic
    fun saveConfigs() {
        runCatching { ConfigSystem.store(ModuleManager.modulesConfig) }
    }

    @JvmStatic
    fun notifyStyleOpened() {
        ModuleClickGui.syncActiveCodexVariant()
    }

    @JvmStatic
    fun executeCommand(lineWithoutPrefix: String): Boolean {
        val trimmed = lineWithoutPrefix.trim()
        if (trimmed.isEmpty()) return false
        return try {
            CommandManager.execute(trimmed)
            true
        } catch (t: Throwable) {
            runCatching { CommandExecutor.handleExceptions(t) }
            false
        }
    }

    @JvmStatic
    fun getCommandCompletions(typedWithPrefix: String): List<String> {
        val prefix = commandPrefix()
        if (!typedWithPrefix.startsWith(prefix)) return emptyList()
        val hasSpace = typedWithPrefix.indexOf(' ') >= 0
        val suggestions = runCatching {
            CommandManager.autoComplete(typedWithPrefix, typedWithPrefix.length).getNow(null)
        }.getOrNull() ?: return emptyList()

        val out = ArrayList<String>(suggestions.list.size)
        for (s in suggestions.list) {
            val text = s.text ?: continue
            if (!hasSpace) {
                out.add(if (text.startsWith(prefix)) text else prefix + text)
            } else {
                out.add(text)
            }
        }
        return out.distinct().take(12)
    }

    enum class SettingKind {
        SECTION,
        BOOL,
        SLIDER,
        MODE,
        MULTI_CHOICE,
        COLOR,
        FILE,
        BIND,
        VEC2,
        READONLY,
    }

    private val COLOR_PRESETS = intArrayOf(
        0xFFFFFFFF.toInt(),
        0xFF4677FF.toInt(),
        0xFF00C8FF.toInt(),
        0xFF34D399.toInt(),
        0xFFFBBF24.toInt(),
        0xFFFB7185.toInt(),
        0xFFA855F7.toInt(),
        0xFFEF4444.toInt(),
    )

    class SettingItem(
        val key: String,
        val kind: SettingKind,
        val name: String,
        val indent: Int,
        private val boolGetter: (() -> Boolean)? = null,
        private val boolToggler: (() -> Unit)? = null,
        private val fractionGetter: (() -> Float)? = null,
        private val fractionSetter: ((Float) -> Unit)? = null,
        private val displayGetter: (() -> String)? = null,
        private val modesGetter: (() -> Array<String>)? = null,
        private val activeModeGetter: (() -> String)? = null,
        private val modeSetter: ((String) -> Unit)? = null,
        private val colorGetter: (() -> Int)? = null,
        private val colorCycler: ((Int) -> Unit)? = null,
        private val fileAction: ((Boolean) -> Unit)? = null,
        private val bindKeySetter: ((Int) -> Unit)? = null,
        private val bindClearer: (() -> Unit)? = null,
        private val vec2Adjuster: ((Int, Float) -> Unit)? = null,
        private val resetter: (() -> Unit)? = null,
    ) {
        fun getBool(): Boolean = boolGetter?.invoke() ?: false

        fun toggleBool() {
            boolToggler?.invoke()
            saveConfigs()
        }

        fun getFraction(): Float = (fractionGetter?.invoke() ?: 0f).coerceIn(0f, 1f)

        fun setFraction(fraction: Float) {
            fractionSetter?.invoke(fraction.coerceIn(0f, 1f))
        }

        fun getDisplayValue(): String = displayGetter?.invoke().orEmpty()

        fun getModes(): Array<String> = modesGetter?.invoke() ?: emptyArray()

        fun getActiveMode(): String = activeModeGetter?.invoke().orEmpty()

        fun setMode(target: String) {
            modeSetter?.invoke(target)
            saveConfigs()
        }

        fun cycleMode(delta: Int) {
            val all = getModes()
            if (all.isEmpty()) return
            val cur = getActiveMode()
            val idx = all.indexOfFirst { it.equals(cur, ignoreCase = true) }.coerceAtLeast(0)
            val next = all[Math.floorMod(idx + delta, all.size)]
            setMode(next)
        }

        fun getColorArgb(): Int = colorGetter?.invoke() ?: 0xFFFFFFFF.toInt()

        fun cycleColor(delta: Int) {
            colorCycler?.invoke(delta)
            saveConfigs()
        }

        fun triggerFile(rightClick: Boolean) {
            fileAction?.invoke(rightClick)
        }

        fun applyKeyBind(keyCode: Int) {
            bindKeySetter?.invoke(keyCode)
            saveConfigs()
        }

        fun clearBind() {
            bindClearer?.invoke()
            saveConfigs()
        }

        fun adjustVec2(axis: Int, delta: Float) {
            vec2Adjuster?.invoke(axis, delta)
            saveConfigs()
        }

        fun reset() {
            resetter?.invoke()
            saveConfigs()
        }
    }

    @JvmStatic
    fun flattenSettings(module: ClientModule): List<SettingItem> {
        val out = ArrayList<SettingItem>(32)
        val topValues = module.inner.filter { v ->
            !v.notAnOption && v.visibleCondition.asBoolean && v !== module.bindValue
        }
        for (v in topValues) {
            collectSettingItems(out, v, "${module.name}.", 0)
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun collectSettingItems(
        out: MutableList<SettingItem>,
        v: Value<*>,
        prefix: String,
        indent: Int,
    ) {
        val fullKey = "$prefix${v.name}"
        val label = UiLocalization.displayName(v.name)

        if (v is ModeValueGroup<*>) {
            val modeNames = v.modes.map { it.tag }.toTypedArray()
            out.add(
                SettingItem(
                    key = fullKey,
                    kind = SettingKind.MODE,
                    name = label,
                    indent = indent,
                    modesGetter = { modeNames },
                    activeModeGetter = { v.activeMode.tag },
                    modeSetter = { target -> runCatching { v.setByString(target) } },
                    displayGetter = { v.activeMode.tag },
                )
            )
            val children = v.activeMode.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
            for (child in children) {
                collectSettingItems(out, child, "$fullKey.${v.activeMode.tag}.", (indent + 1).coerceAtMost(3))
            }
            return
        }

        if (v is ToggleableValueGroup) {
            out.add(
                SettingItem(
                    key = fullKey,
                    kind = SettingKind.BOOL,
                    name = label,
                    indent = indent,
                    boolGetter = { v.enabled },
                    boolToggler = { v.enabled = !v.enabled },
                    displayGetter = { if (v.enabled) "On" else "Off" },
                )
            )
            if (v.enabled) {
                val children = v.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                for (child in children) {
                    collectSettingItems(out, child, "$fullKey.", (indent + 1).coerceAtMost(3))
                }
            }
            return
        }

        if (v is ValueGroup) {
            val children = v.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
            if (children.isEmpty()) return
            out.add(
                SettingItem(
                    key = "$fullKey#section",
                    kind = SettingKind.SECTION,
                    name = label,
                    indent = indent,
                )
            )
            for (child in children) {
                collectSettingItems(out, child, "$fullKey.", (indent + 1).coerceAtMost(3))
            }
            return
        }

        when (v.valueType) {
            ValueType.BOOLEAN -> {
                val bv = v as Value<Boolean>
                out.add(
                    SettingItem(
                        key = fullKey,
                        kind = SettingKind.BOOL,
                        name = label,
                        indent = indent,
                        boolGetter = { bv.get() },
                        boolToggler = { bv.set(!bv.get()) },
                        displayGetter = { if (bv.get()) "On" else "Off" },
                        resetter = { bv.restore() },
                    )
                )
            }

            ValueType.FLOAT -> {
                val rv = v as? RangedValue<Float>
                if (rv != null) {
                    val minV = (rv.range.start as Number).toFloat()
                    val maxV = (rv.range.endInclusive as Number).toFloat()
                    val span = (maxV - minV).coerceAtLeast(1e-5f)
                    val suffix = if (rv.suffix.isBlank()) "" else " ${rv.suffix}"
                    out.add(
                        SettingItem(
                            key = fullKey,
                            kind = SettingKind.SLIDER,
                            name = label,
                            indent = indent,
                            fractionGetter = { ((rv.get() - minV) / span).coerceIn(0f, 1f) },
                            fractionSetter = { frac ->
                                val raw = minV + span * frac
                                val rounded = (raw * 100f).roundToInt() / 100f
                                rv.set(rounded.coerceIn(minV, maxV))
                            },
                            displayGetter = { String.format(Locale.ROOT, "%.2f%s", rv.get(), suffix) },
                            resetter = { rv.restore() },
                        )
                    )
                }
            }

            ValueType.INT -> {
                val rv = v as? RangedValue<Int>
                if (rv != null) {
                    val minV = (rv.range.start as Number).toInt()
                    val maxV = (rv.range.endInclusive as Number).toInt()
                    val span = (maxV - minV).coerceAtLeast(1)
                    val suffix = if (rv.suffix.isBlank()) "" else " ${rv.suffix}"
                    out.add(
                        SettingItem(
                            key = fullKey,
                            kind = SettingKind.SLIDER,
                            name = label,
                            indent = indent,
                            fractionGetter = { ((rv.get() - minV).toFloat() / span.toFloat()).coerceIn(0f, 1f) },
                            fractionSetter = { frac ->
                                val next = (minV + span * frac).roundToInt().coerceIn(minV, maxV)
                                rv.set(next)
                            },
                            displayGetter = { "${rv.get()}$suffix" },
                            resetter = { rv.restore() },
                        )
                    )
                }
            }

            ValueType.FLOAT_RANGE -> {
                val rv = v as? RangedValue<ClosedFloatingPointRange<Float>>
                if (rv != null) {
                    val minV = (rv.range.start as Number).toFloat()
                    val maxV = (rv.range.endInclusive as Number).toFloat()
                    val span = (maxV - minV).coerceAtLeast(1e-5f)
                    val suffix = if (rv.suffix.isBlank()) "" else " ${rv.suffix}"
                    out.add(
                        SettingItem(
                            key = "$fullKey.min",
                            kind = SettingKind.SLIDER,
                            name = "$label (Min)",
                            indent = indent,
                            fractionGetter = { ((rv.get().start - minV) / span).coerceIn(0f, 1f) },
                            fractionSetter = { frac ->
                                val cur = rv.get()
                                val lo = (((minV + span * frac) * 100f).roundToInt() / 100f).coerceIn(minV, maxV)
                                val hi = cur.endInclusive.coerceAtLeast(lo)
                                rv.set(lo..hi)
                            },
                            displayGetter = { String.format(Locale.ROOT, "%.2f%s", rv.get().start, suffix) },
                        )
                    )
                    out.add(
                        SettingItem(
                            key = "$fullKey.max",
                            kind = SettingKind.SLIDER,
                            name = "$label (Max)",
                            indent = indent,
                            fractionGetter = { ((rv.get().endInclusive - minV) / span).coerceIn(0f, 1f) },
                            fractionSetter = { frac ->
                                val cur = rv.get()
                                val hi = (((minV + span * frac) * 100f).roundToInt() / 100f).coerceIn(minV, maxV)
                                val lo = cur.start.coerceAtMost(hi)
                                rv.set(lo..hi)
                            },
                            displayGetter = { String.format(Locale.ROOT, "%.2f%s", rv.get().endInclusive, suffix) },
                        )
                    )
                }
            }

            ValueType.INT_RANGE -> {
                val rv = v as? RangedValue<IntRange>
                if (rv != null) {
                    val minV = (rv.range.start as Number).toInt()
                    val maxV = (rv.range.endInclusive as Number).toInt()
                    val span = (maxV - minV).coerceAtLeast(1)
                    val suffix = if (rv.suffix.isBlank()) "" else " ${rv.suffix}"
                    out.add(
                        SettingItem(
                            key = "$fullKey.min",
                            kind = SettingKind.SLIDER,
                            name = "$label (Min)",
                            indent = indent,
                            fractionGetter = { ((rv.get().first - minV).toFloat() / span.toFloat()).coerceIn(0f, 1f) },
                            fractionSetter = { frac ->
                                val cur = rv.get()
                                val lo = (minV + span * frac).roundToInt().coerceIn(minV, maxV)
                                val hi = cur.last.coerceAtLeast(lo)
                                rv.set(lo..hi)
                            },
                            displayGetter = { "${rv.get().first}$suffix" },
                        )
                    )
                    out.add(
                        SettingItem(
                            key = "$fullKey.max",
                            kind = SettingKind.SLIDER,
                            name = "$label (Max)",
                            indent = indent,
                            fractionGetter = { ((rv.get().last - minV).toFloat() / span.toFloat()).coerceIn(0f, 1f) },
                            fractionSetter = { frac ->
                                val cur = rv.get()
                                val hi = (minV + span * frac).roundToInt().coerceIn(minV, maxV)
                                val lo = cur.first.coerceAtMost(hi)
                                rv.set(lo..hi)
                            },
                            displayGetter = { "${rv.get().last}$suffix" },
                        )
                    )
                }
            }

            ValueType.CHOOSE -> {
                val cv = v as? ChoiceListValue<*>
                if (cv != null) {
                    val choices = cv.choices.map { (it as Tagged).tag }.toTypedArray()
                    out.add(
                        SettingItem(
                            key = fullKey,
                            kind = SettingKind.MODE,
                            name = label,
                            indent = indent,
                            modesGetter = { choices },
                            activeModeGetter = { (cv.get() as Tagged).tag },
                            modeSetter = { target -> runCatching { cv.setByString(target) } },
                            displayGetter = { (cv.get() as Tagged).tag },
                            resetter = { cv.restore() },
                        )
                    )
                }
            }

            ValueType.MULTI_CHOOSE -> {
                val mv = v as? MultiChoiceListValue<*>
                if (mv != null) {
                    out.add(
                        SettingItem(
                            key = fullKey,
                            kind = SettingKind.MULTI_CHOICE,
                            name = label,
                            indent = indent,
                            displayGetter = {
                                val selected = mv.get()
                                "${selected.size} / ${mv.choices.size}"
                            },
                            resetter = { mv.restore() },
                        )
                    )
                }
            }

            ValueType.COLOR -> {
                val cv = v as Value<Color4b>
                out.add(
                    SettingItem(
                        key = fullKey,
                        kind = SettingKind.COLOR,
                        name = label,
                        indent = indent,
                        colorGetter = { cv.get().argb },
                        displayGetter = {
                            val c = cv.get()
                            String.format(Locale.ROOT, "#%02X%02X%02X", c.r, c.g, c.b)
                        },
                        colorCycler = { delta ->
                            val cur = cv.get()
                            val curRgb = cur.argb or 0xFF000000.toInt()
                            val idx = COLOR_PRESETS.indexOfFirst { it == curRgb }
                            val nextIdx = if (idx < 0) 0 else Math.floorMod(idx + delta, COLOR_PRESETS.size)
                            val preset = COLOR_PRESETS[nextIdx]
                            cv.set(
                                Color4b(
                                    (preset ushr 16) and 0xFF,
                                    (preset ushr 8) and 0xFF,
                                    preset and 0xFF,
                                    cur.a,
                                )
                            )
                        },
                        resetter = { cv.restore() },
                    )
                )
            }

            ValueType.FILE -> {
                val fv = v as FileValue
                out.add(
                    SettingItem(
                        key = fullKey,
                        kind = SettingKind.FILE,
                        name = label,
                        indent = indent,
                        displayGetter = {
                            val raw = fv.get().path
                            if (raw.isBlank() || fv.absoluteFile == ConfigSystem.rootFolder) {
                                "选择文件..."
                            } else {
                                fv.absoluteFile.name
                            }
                        },
                        fileAction = { rightClick ->
                            if (rightClick) {
                                if (!fv.tryApplyClipboardPath()) {
                                    fv.cycleLocalCandidateFile()
                                }
                            } else {
                                fv.selectWithFallback()
                            }
                        },
                        resetter = { fv.restore() },
                    )
                )
            }

            ValueType.BIND -> {
                val bv = v as BindValue
                out.add(
                    SettingItem(
                        key = fullKey,
                        kind = SettingKind.BIND,
                        name = label,
                        indent = indent,
                        displayGetter = { formatBind(bv.get()) },
                        bindKeySetter = { keyCode ->
                            if (keyCode == InputConstants.KEY_ESCAPE || keyCode <= 0) {
                                bv.set(InputBind.UNBOUND)
                            } else {
                                bv.set(bv.get().copy(boundKey = InputConstants.Type.KEYBOARD.getOrCreate(keyCode)))
                            }
                        },
                        bindClearer = { bv.set(InputBind.UNBOUND) },
                        resetter = { bv.restore() },
                    )
                )
            }

            ValueType.VECTOR2_F -> {
                val vv = v as Value<Vector2f>
                out.add(
                    SettingItem(
                        key = fullKey,
                        kind = SettingKind.VEC2,
                        name = label,
                        indent = indent,
                        displayGetter = {
                            val cur = vv.get()
                            String.format(Locale.ROOT, "%.2f × %.2f", cur.x, cur.y)
                        },
                        vec2Adjuster = { _, delta ->
                            val cur = vv.get()
                            val nx = (((cur.x + delta) * 100f).roundToInt() / 100f).coerceIn(0.05f, 10f)
                            val ny = (((cur.y + delta) * 100f).roundToInt() / 100f).coerceIn(0.05f, 10f)
                            vv.set(Vector2f(nx, ny))
                        },
                        resetter = { vv.restore() },
                    )
                )
            }

            else -> {
                out.add(
                    SettingItem(
                        key = fullKey,
                        kind = SettingKind.READONLY,
                        name = label,
                        indent = indent,
                        displayGetter = { v.get().toString() },
                        resetter = { v.restore() },
                    )
                )
            }
        }
    }
}
