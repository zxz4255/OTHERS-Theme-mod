/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 * Clean Kotlin-to-Java bridge for the Codex ClickGUI port.
 */
package net.ccbluex.liquidbounce.ui.clickgui.codex

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.config.ConfigSystem
import net.ccbluex.liquidbounce.config.types.BindValue
import net.ccbluex.liquidbounce.config.types.RangedValue
import net.ccbluex.liquidbounce.config.types.Value
import net.ccbluex.liquidbounce.config.types.ValueType
import net.ccbluex.liquidbounce.config.types.group.ModeValueGroup
import net.ccbluex.liquidbounce.config.types.group.ToggleableValueGroup
import net.ccbluex.liquidbounce.config.types.group.ValueGroup
import net.ccbluex.liquidbounce.config.types.list.ChoiceListValue
import net.ccbluex.liquidbounce.config.types.list.MultiChoiceListValue
import net.ccbluex.liquidbounce.features.command.CommandManager
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.features.module.ModuleCategory
import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleClickGui
import net.ccbluex.liquidbounce.render.engine.type.Color4b
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.ccbluex.liquidbounce.utils.input.InputBind
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Exposes LiquidBounce's Kotlin module/value/command APIs to [CodexClickGuiScreen] with simple JVM types.
 */
object CodexBridge {

    enum class RowKind { HEADER, BOOL, NUMBER, MODE, MULTI, BIND, TEXT, COLOR }

    class SettingRow(
        @JvmField val id: String,
        @JvmField val kind: RowKind,
        @JvmField val name: String,
        @JvmField val indent: Int,
        @JvmField val value: Any?,
        @JvmField val min: Double = 0.0,
        @JvmField val max: Double = 1.0,
        @JvmField val isInt: Boolean = false,
        @JvmField val suffix: String = "",
        @JvmField val options: Array<String> = emptyArray(),
    )

    @JvmStatic
    fun categories(): List<ModuleCategory> {
        val preferred = listOf(
            ModuleCategories.COMBAT,
            ModuleCategories.MOVEMENT,
            ModuleCategories.PLAYER,
            ModuleCategories.WORLD,
            ModuleCategories.RENDER,
            ModuleCategories.MISC,
            ModuleCategories.EXPLOIT,
            ModuleCategories.FUN,
        )
        val out = ArrayList<ModuleCategory>(preferred.size)
        for (cat in preferred) {
            if (ModuleManager.any { it.category == cat }) {
                out.add(cat)
            }
        }
        return out
    }

    @JvmStatic
    fun categoryDisplayName(category: ModuleCategory?): String {
        if (category == null) return "所有模块"
        return UiLocalization.categoryName(category.tag)
    }

    @JvmStatic
    fun modules(): List<ClientModule> = ModuleManager.toList()

    @JvmStatic
    fun modulesIn(category: ModuleCategory?): List<ClientModule> {
        if (category == null) return ModuleManager.toList()
        return ModuleManager.filter { it.category == category }
    }

    @JvmStatic
    fun findModule(name: String): ClientModule? =
        ModuleManager.firstOrNull {
            it.name.equals(name, ignoreCase = true) ||
                UiLocalization.moduleName(it.name).equals(name, ignoreCase = true)
        }

    @JvmStatic
    fun moduleName(module: ClientModule): String = module.name

    @JvmStatic
    fun moduleDisplayName(module: ClientModule): String = UiLocalization.moduleName(module.name)

    @JvmStatic
    fun moduleDescription(module: ClientModule): String =
        runCatching { module.description.get() }.getOrNull().orEmpty()

    @JvmStatic
    fun isEnabled(module: ClientModule): Boolean = module.enabled

    @JvmStatic
    fun setEnabled(module: ClientModule, enabled: Boolean) {
        module.enabled = enabled
    }

    @JvmStatic
    fun toggle(module: ClientModule): Boolean {
        val next = !module.enabled
        module.enabled = next
        return next
    }

    @JvmStatic
    fun hasBind(module: ClientModule): Boolean = module.bind.boundKey != InputConstants.UNKNOWN

    @JvmStatic
    fun bindName(module: ClientModule): String = formatBind(module.bind)

    @JvmStatic
    fun setBindKey(module: ClientModule, keyCode: Int) {
        if (keyCode <= 0) {
            module.bindValue.set(InputBind.UNBOUND)
        } else {
            val key = InputConstants.Type.KEYBOARD.getOrCreate(keyCode)
            module.bindValue.set(InputBind(key, module.bind.action, emptySet()))
        }
        saveModules()
    }

    @JvmStatic
    fun formatBind(bind: InputBind?): String {
        if (bind == null || bind.boundKey == InputConstants.UNKNOWN) return "未绑定"
        val raw = bind.boundKey.name
        return raw
            .removePrefix("key.keyboard.")
            .removePrefix("key.mouse.")
            .replace(".", " ")
            .uppercase(Locale.ROOT)
    }

    @JvmStatic
    fun saveModules() {
        runCatching { ConfigSystem.store(ModuleManager.modulesConfig) }
    }

    @JvmStatic
    fun reloadModules() {
        runCatching { ConfigSystem.load(ModuleManager.modulesConfig) }
    }

    @JvmStatic
    fun onScreenClosed() {
        ModuleClickGui.onScreenClosed()
    }

    @JvmStatic
    fun openStyleSelector() {
        ModuleClickGui.cycleStyleFromWorld3d()
    }

    // ---- Commands -----------------------------------------------------------------------------

    @JvmStatic
    fun commandPrefix(): String = CommandManager.GlobalSettings.prefix.ifEmpty { "." }

    @JvmStatic
    fun executeCommand(rawWithoutPrefix: String): Boolean {
        val trimmed = rawWithoutPrefix.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            CommandManager.execute(trimmed)
            true
        }.getOrDefault(false)
    }

    @JvmStatic
    fun commandNames(): List<String> = runCatching {
        CommandManager.mainCommandNodes.map { it.name }.distinct().sorted()
    }.getOrDefault(emptyList())

    @JvmStatic
    fun suggestCommands(inputWithPrefix: String): List<String> {
        val prefix = commandPrefix()
        if (!inputWithPrefix.startsWith(prefix)) return emptyList()
        val body = inputWithPrefix.substring(prefix.length)
        val trimmed = body.lowercase(Locale.ROOT)
        if (!body.contains(' ')) {
            val matches = ArrayList<String>()
            for (name in commandNames()) {
                if (trimmed.isEmpty() || name.lowercase(Locale.ROOT).startsWith(trimmed)) {
                    matches.add(prefix + name)
                }
            }
            return matches.take(8)
        }
        return runCatching {
            val fut = CommandManager.autoComplete(inputWithPrefix, inputWithPrefix.length)
            if (fut.isDone) {
                val sugs = fut.get().list.map { it.text }.take(8)
                val lastSpace = inputWithPrefix.lastIndexOf(' ')
                val head = inputWithPrefix.substring(0, lastSpace + 1)
                sugs.map { head + it }
            } else emptyList()
        }.getOrDefault(emptyList())
    }

    // ---- Settings flattening ------------------------------------------------------------------

    @JvmStatic
    fun collectSettings(module: ClientModule): List<SettingRow> {
        val rows = ArrayList<SettingRow>()
        val visible = module.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
        for (v in visible) {
            appendValue(rows, v, indent = 0, keyPrefix = module.name + ".")
        }
        return rows
    }

    private fun appendValue(out: MutableList<SettingRow>, v: Value<*>, indent: Int, keyPrefix: String) {
        val id = keyPrefix + v.name
        val label = UiLocalization.displayName(v.name)

        if (v is ModeValueGroup<*>) {
            val opts = v.modes.map { it.name }.toTypedArray()
            out.add(SettingRow(id, RowKind.MODE, label, indent, v, options = opts))
            val active = v.activeMode
            val nested = active.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
            for (sub in nested) {
                appendValue(out, sub, indent + 1, "$id.${active.name}.")
            }
            return
        }

        if (v is ToggleableValueGroup) {
            out.add(SettingRow(id, RowKind.BOOL, label, indent, v))
            if (v.enabled) {
                val nested = v.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
                for (sub in nested) {
                    appendValue(out, sub, indent + 1, "$id.")
                }
            }
            return
        }

        if (v is ValueGroup) {
            val nested = v.inner.filter { !it.notAnOption && it.visibleCondition.asBoolean }
            if (nested.isEmpty()) return
            out.add(SettingRow(id, RowKind.HEADER, label, indent, v))
            for (sub in nested) {
                appendValue(out, sub, indent + 1, "$id.")
            }
            return
        }

        when (v.valueType) {
            ValueType.BOOLEAN -> out.add(SettingRow(id, RowKind.BOOL, label, indent, v))
            ValueType.INT, ValueType.FLOAT -> {
                val (minV, maxV, isInt, suffix) = rangeMeta(v)
                out.add(SettingRow(id, RowKind.NUMBER, label, indent, v, minV, maxV, isInt, suffix))
            }
            ValueType.CHOOSE -> {
                val cv = v as? ChoiceListValue<*> ?: return
                out.add(SettingRow(id, RowKind.MODE, label, indent, cv, options = cv.getChoicesStrings()))
            }
            ValueType.MULTI_CHOOSE -> {
                val mv = v as? MultiChoiceListValue<*> ?: return
                val opts = mv.choices.map { it.tag }.toTypedArray()
                out.add(SettingRow(id, RowKind.MULTI, label, indent, mv, options = opts))
            }
            ValueType.BIND -> out.add(SettingRow(id, RowKind.BIND, label, indent, v))
            ValueType.TEXT -> out.add(SettingRow(id, RowKind.TEXT, label, indent, v))
            ValueType.COLOR -> out.add(SettingRow(id, RowKind.COLOR, label, indent, v))
            else -> {
                // Skip non-scalar registry/curve/file editors to preserve clean Codex layout
            }
        }
    }

    private data class RangeMeta(val min: Double, val max: Double, val isInt: Boolean, val suffix: String)

    private fun rangeMeta(v: Value<*>): RangeMeta {
        val rv = v as? RangedValue<*> ?: return RangeMeta(0.0, 1.0, v.valueType == ValueType.INT, "")
        val isInt = v.valueType == ValueType.INT
        val range = rv.range
        val minV = when (val s = range.start) {
            is Number -> s.toDouble()
            else -> 0.0
        }
        val maxV = when (val e = range.endInclusive) {
            is Number -> e.toDouble()
            else -> 1.0
        }
        return RangeMeta(minV, maxV, isInt, rv.suffix)
    }

    @Suppress("UNCHECKED_CAST")
    @JvmStatic
    fun getBool(row: SettingRow): Boolean = when (val target = row.value) {
        is ToggleableValueGroup -> target.enabled
        is Value<*> -> (target.get() as? Boolean) ?: false
        else -> false
    }

    @Suppress("UNCHECKED_CAST")
    @JvmStatic
    fun setBool(row: SettingRow, on: Boolean) {
        when (val target = row.value) {
            is ToggleableValueGroup -> target.enabled = on
            is Value<*> -> (target as Value<Boolean>).set(on)
        }
        saveModules()
    }

    @JvmStatic
    fun getNumber(row: SettingRow): Double {
        val v = row.value as? Value<*> ?: return row.min
        return when (val cur = v.get()) {
            is Number -> cur.toDouble()
            else -> row.min
        }
    }

    @JvmStatic
    fun setNumber(row: SettingRow, raw: Double) {
        val clamped = raw.coerceIn(row.min, row.max)
        val v = row.value as? Value<*> ?: return
        val str = if (row.isInt) clamped.roundToInt().toString() else String.format(Locale.ROOT, "%.2f", clamped)
        runCatching { v.setByString(str) }
        saveModules()
    }

    @JvmStatic
    fun formatNumber(row: SettingRow, raw: Double): String {
        val body = if (row.isInt) raw.roundToInt().toString() else String.format(Locale.ROOT, "%.2f", raw)
        return if (row.suffix.isEmpty()) body else "$body ${row.suffix}"
    }

    @JvmStatic
    fun getModeIndex(row: SettingRow): Int = when (val target = row.value) {
        is ModeValueGroup<*> -> {
            val active = target.activeMode.name
            row.options.indexOfFirst { it.equals(active, ignoreCase = true) }.coerceAtLeast(0)
        }
        is ChoiceListValue<*> -> {
            val active = target.get().tag
            row.options.indexOfFirst { it.equals(active, ignoreCase = true) }.coerceAtLeast(0)
        }
        else -> 0
    }

    @JvmStatic
    fun setMode(row: SettingRow, option: String) {
        when (val target = row.value) {
            is ModeValueGroup<*> -> runCatching { target.setByString(option) }
            is ChoiceListValue<*> -> runCatching { target.setByString(option) }
        }
        saveModules()
    }

    @JvmStatic
    fun isMultiSelected(row: SettingRow, option: String): Boolean {
        val mv = row.value as? MultiChoiceListValue<*> ?: return false
        return mv.get().any { it.tag.equals(option, ignoreCase = true) }
    }

    @Suppress("UNCHECKED_CAST")
    @JvmStatic
    fun toggleMulti(row: SettingRow, option: String) {
        val mv = row.value as? MultiChoiceListValue<*> ?: return
        val choice = mv.choices.firstOrNull { it.tag.equals(option, ignoreCase = true) } ?: return
        val next = LinkedHashSet<Any>(mv.get())
        if (!next.remove(choice)) {
            next.add(choice)
        }
        runCatching { (mv as Value<MutableSet<Any>>).set(next) }
        saveModules()
    }

    @JvmStatic
    fun getBindText(row: SettingRow): String {
        val bv = row.value as? BindValue ?: return "未绑定"
        return formatBind(bv.get())
    }

    @JvmStatic
    fun setBindRowKey(row: SettingRow, keyCode: Int) {
        val bv = row.value as? BindValue ?: return
        if (keyCode <= 0) {
            bv.set(InputBind.UNBOUND)
        } else {
            val key = InputConstants.Type.KEYBOARD.getOrCreate(keyCode)
            bv.set(InputBind(key, bv.get().action, emptySet()))
        }
        saveModules()
    }

    @JvmStatic
    fun getText(row: SettingRow): String {
        val tv = row.value as? Value<*> ?: return ""
        return (tv.get() as? String).orEmpty()
    }

    @Suppress("UNCHECKED_CAST")
    @JvmStatic
    fun setText(row: SettingRow, text: String) {
        val tv = row.value as? Value<*> ?: return
        runCatching { (tv as Value<String>).set(text) }
        saveModules()
    }

    @JvmStatic
    fun getColorArgb(row: SettingRow): Int {
        val cv = row.value as? Value<*> ?: return 0xFFFFFFFF.toInt()
        return (cv.get() as? Color4b)?.argb ?: 0xFFFFFFFF.toInt()
    }

    @JvmStatic
    fun getColorHex(row: SettingRow): String {
        val argb = getColorArgb(row)
        return String.format(Locale.ROOT, "#%06X", argb and 0xFFFFFF)
    }

    @Suppress("UNCHECKED_CAST")
    @JvmStatic
    fun cycleColorPreset(row: SettingRow) {
        val presets = intArrayOf(
            0xFFF28149.toInt(),
            0xFF5B9CF6.toInt(),
            0xFF7BE8B4.toInt(),
            0xFFA77BFF.toInt(),
            0xFFF46C6C.toInt(),
            0xFFF6C453.toInt(),
            0xFFFFFFFF.toInt(),
        )
        val cur = getColorArgb(row) and 0xFFFFFF
        val idx = presets.indexOfFirst { (it and 0xFFFFFF) == cur }
        val next = presets[(idx + 1) % presets.size]
        val cv = row.value as? Value<*> ?: return
        val a = (getColorArgb(row) ushr 24) and 0xFF
        val c4 = Color4b((next ushr 16) and 0xFF, (next ushr 8) and 0xFF, next and 0xFF, if (a == 0) 255 else a)
        runCatching { (cv as Value<Color4b>).set(c4) }
        saveModules()
    }
}
