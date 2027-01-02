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
@file:Suppress("TooManyFunctions", "MagicNumber", "LongParameterList", "NestedBlockDepth", "CyclomaticComplexMethod")

package net.ccbluex.liquidbounce.ui.vangogh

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
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleManager
import net.ccbluex.liquidbounce.features.module.modules.render.ModuleClickGui
import net.ccbluex.liquidbounce.render.getBounds
import net.ccbluex.liquidbounce.render.withPush
import net.ccbluex.liquidbounce.ui.common.UiDraw
import net.ccbluex.liquidbounce.ui.common.UiLocalization
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.input.KeyEvent
import java.util.Locale
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Feathered *Starry Night* Oil-Paint Module Settings Drawer for configuring any LiquidBounce [ClientModule]
 * (`Boolean`, `Float`, `Int`, `FloatRange`, `IntRange`, `ChoiceListValue`, `MultiChoiceListValue`,
 * `ModeValueGroup`, `ToggleableValueGroup`, `ValueGroup`, and `BindValue`) right inside [VanGoghClickGuiScreen].
 */
class VanGoghSettingsDrawer {

    private data class HitBox(
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val button: Int = -1,
        val action: (Int, Float, Float) -> Unit,
    ) {
        fun contains(px: Float, py: Float): Boolean = px >= x && px <= x + w && py >= y && py <= y + h
    }

    private data class SliderDrag(
        val value: Value<*>,
        val trackX: Float,
        val trackW: Float,
        val endHandle: Boolean = false,
    )

    var targetModule: ClientModule? = null
        private set

    private var openAnim: Float = 0f
    private var scrollY: Float = 0f
    private var targetScrollY: Float = 0f
    private var contentHeight: Float = 0f
    private val hits = ArrayList<HitBox>(64)
    private val toggleAnims = HashMap<String, Float>()
    private val collapsedGroups = HashSet<String>()
    private var activeSlider: SliderDrag? = null
    var listeningModuleBind: ClientModule? = null
        private set
    var listeningValueBind: BindValue? = null
        private set

    private var lastCardX: Float = 0f
    private var lastCardY: Float = 0f
    private var lastCardW: Float = 0f
    private var lastCardH: Float = 0f

    val isOpen: Boolean get() = targetModule != null || openAnim > 0.02f
    val isListeningKey: Boolean get() = listeningModuleBind != null || listeningValueBind != null

    fun open(mod: ClientModule) {
        if (targetModule === mod) {
            close()
            return
        }
        targetModule = mod
        scrollY = 0f
        targetScrollY = 0f
        listeningModuleBind = null
        listeningValueBind = null
        VanGoghState.playChime(1.14f)
    }

    fun close() {
        targetModule = null
        activeSlider = null
        listeningModuleBind = null
        listeningValueBind = null
    }

    private fun Value<*>.isUiVisible(): Boolean = !notAnOption && visibleCondition.asBoolean

    fun render(
        ctx: GuiGraphicsExtractor,
        setup: TextureSetup,
        cardX: Float,
        cardY: Float,
        cardW: Float,
        cardH: Float,
        mouseX: Float,
        mouseY: Float,
        dt: Float,
        masterAlpha: Float,
    ) {
        val want = if (targetModule != null) 1f else 0f
        openAnim += (want - openAnim) * (1f - exp(-dt * 14f))
        if (openAnim < 0.01f && targetModule == null) {
            openAnim = 0f
            hits.clear()
            return
        }
        val mod = targetModule ?: return
        val alpha = (openAnim * masterAlpha).coerceIn(0f, 1f)
        if (alpha <= 0.01f) return

        lastCardX = cardX
        lastCardY = cardY
        lastCardW = cardW
        lastCardH = cardH
        hits.clear()

        // Smooth scroll damping
        val maxScroll = max(0f, contentHeight - (cardH - 54f))
        targetScrollY = targetScrollY.coerceIn(0f, maxScroll)
        scrollY += (targetScrollY - scrollY) * (1f - exp(-dt * 16f))

        // Feathered oil-paint card background
        UiDraw.fillBox(
            ctx,
            cardX + 4f, cardY + 4f, cardW - 8f, cardH - 8f,
            VanGoghShaderDraw.withAlpha(0x07122D, 0.90f * alpha),
            radius = 16f,
            borderColor = VanGoghShaderDraw.withAlpha(0xE8C464, 0.52f * alpha),
            borderWidth = 1.2f,
            shadowColor = VanGoghShaderDraw.withAlpha(0x020612, 0.68f * alpha),
            shadowBlur = 14f,
        )

        // Header: Module title + keybind pill + impasto ON/OFF switch + `×` close
        val closeCx = cardX + cardW - 22f
        val closeCy = cardY + 23f
        val closeHov = mouseX in (closeCx - 12f)..(closeCx + 12f) && mouseY in (closeCy - 12f)..(closeCy + 12f)
        VanGoghShaderDraw.drawSmallChromeGlyph(
            ctx, 'X', closeCx, closeCy, 6.5f,
            VanGoghShaderDraw.withAlpha(if (closeHov) 0xFFE68A else 0xD8E2F8, 0.92f * alpha),
        )
        hits.add(HitBox(closeCx - 13f, closeCy - 13f, 26f, 26f, 0) { _, _, _ ->
            VanGoghState.playChime(0.88f)
            close()
        })

        // Module master impasto switch in header (omitted for ClickGUI / non-activatable modules)
        val hasMasterToggle = mod !== ModuleClickGui && !mod.disableActivation && !mod.notActivatable
        val swLeftAnchor = if (hasMasterToggle) {
            val modKey = "drawer:${mod.name}"
            val modAnim = approach(toggleAnims[modKey] ?: if (mod.running) 1f else 0f, if (mod.running) 1f else 0f, 14f, dt)
            toggleAnims[modKey] = modAnim
            val swX = closeCx - 54f
            val swY = cardY + 14f
            VanGoghShaderDraw.drawShaderRect2D(ctx, setup, swX, swY, 34f, 17f, VanGoghShaderDraw.MODE_TOGGLE, modAnim, alpha)
            hits.add(HitBox(swX - 2f, swY - 2f, 38f, 21f, 0) { _, _, _ ->
                mod.enabled = !mod.running
                ConfigSystem.store(ModuleManager.modulesConfig)
                VanGoghState.playChime(if (mod.running) 1.16f else 0.92f)
            })
            swX
        } else {
            closeCx - 14f
        }

        // Module Keybind pill
        val zh = UiLocalization.isChinese
        val bindPrefix = if (zh) "按键: " else "Bind: "
        val noneWord = if (zh) "无" else "None"
        val bindLabel = if (listeningModuleBind === mod) {
            "${bindPrefix}..."
        } else {
            val bk = mod.bind.boundKey
            if (bk == InputConstants.UNKNOWN) "$bindPrefix$noneWord" else "$bindPrefix${bk.displayName.string}"
        }
        val bindW = VanGoghState.measureText(bindLabel, 12.5f) + 16f
        val bindX = swLeftAnchor - bindW - 10f
        val bindY = cardY + 13.5f
        UiDraw.fillBox(
            ctx, bindX, bindY, bindW, 18f,
            VanGoghShaderDraw.withAlpha(if (listeningModuleBind === mod) 0x5E4514 else 0x162C5E, 0.72f * alpha),
            radius = 9f,
            borderColor = VanGoghShaderDraw.withAlpha(0xE8C464, 0.45f * alpha),
            borderWidth = 0.8f,
        )
        VanGoghState.drawText(
            ctx, bindLabel, bindX + 8f, bindY + 2.5f, 12.5f,
            VanGoghShaderDraw.withAlpha(0xF5EBCB, 0.92f * alpha),
        )
        hits.add(HitBox(bindX, bindY, bindW, 18f, -1) { btn, _, _ ->
            if (btn == 1) {
                mod.bindValue.set(mod.bindValue.get().copy(boundKey = InputConstants.UNKNOWN))
                ConfigSystem.store(ModuleManager.modulesConfig)
            } else {
                listeningModuleBind = if (listeningModuleBind === mod) null else mod
                listeningValueBind = null
            }
            VanGoghState.playChime(1.05f)
        })

        val rawTitle = if (zh) UiLocalization.moduleName(mod.name) else mod.name
        val maxTitleW = (bindX - (cardX + 26f)).coerceAtLeast(48f)
        val title = VanGoghState.fitText(rawTitle, maxTitleW, 17f)
        VanGoghState.drawText(
            ctx,
            title,
            cardX + 18f,
            cardY + 14f,
            17f,
            VanGoghShaderDraw.withAlpha(0xFFF3C4, 0.96f * alpha),
        )

        // Subtle golden brushstroke divider
        UiDraw.fillBox(
            ctx, cardX + 16f, cardY + 41f, cardW - 32f, 1f,
            VanGoghShaderDraw.withAlpha(0xE8C464, 0.28f * alpha),
        )

        // Scrollable settings body
        val bodyX = cardX + 16f
        val bodyY = cardY + 47f
        val bodyW = cardW - 34f
        val bodyH = cardH - 56f
        val clip = ctx.getBounds(cardX + 8f, bodyY, cardX + cardW - 8f, bodyY + bodyH)
        if (clip.width <= 0 || clip.height <= 0) return

        val topValues = mod.inner.filter {
            it.name != "Bind" && it.name != "Hidden" && it.name != "Enabled" && it.isUiVisible()
        }

        ctx.scissorStack.withPush(clip) {
            if (topValues.isEmpty()) {
                val emptyText = if (zh) "暂无可调节参数" else "No additional parameters"
                VanGoghState.drawText(
                    ctx,
                    emptyText,
                    bodyX + 6f,
                    bodyY + 14f,
                    14f,
                    VanGoghShaderDraw.withAlpha(0xB8C7E8, 0.78f * alpha),
                )
                contentHeight = 36f
            } else {
                contentHeight = renderValueGroup(
                    ctx, setup, mod.name, topValues,
                    bodyX, bodyY - scrollY, bodyW,
                    bodyY, bodyY + bodyH,
                    mouseX, mouseY, dt, alpha,
                )
            }
        }

        if (contentHeight > bodyH + 2f) {
            VanGoghShaderDraw.drawTaperedGoldenScrollbar(
                ctx,
                cx = cardX + cardW - 11f,
                yTop = bodyY + 2f,
                trackH = bodyH - 4f,
                thumbRatio = bodyH / contentHeight,
                scrollProgress = if (maxScroll > 0f) scrollY / maxScroll else 0f,
                alpha = alpha,
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderValueGroup(
        ctx: GuiGraphicsExtractor,
        setup: TextureSetup,
        prefix: String,
        values: List<Value<*>>,
        x: Float,
        startY: Float,
        w: Float,
        clipTop: Float,
        clipBot: Float,
        mouseX: Float,
        mouseY: Float,
        dt: Float,
        alpha: Float,
    ): Float {
        var curY = startY
        val zh = UiLocalization.isChinese
        for (v in values) {
            if (!v.isUiVisible()) continue
            val key = "$prefix/${v.name}"
            val label = UiLocalization.displayName(v.name)

            when (v) {
                is ToggleableValueGroup -> {
                    val collapsed = key in collapsedGroups
                    val anim = approach(toggleAnims[key] ?: if (v.enabled) 1f else 0f, if (v.enabled) 1f else 0f, 14f, dt)
                    toggleAnims[key] = anim
                    if (curY + 26f >= clipTop && curY <= clipBot) {
                        UiDraw.fillBox(ctx, x, curY, w, 24f, VanGoghShaderDraw.withAlpha(0x11244F, 0.50f * alpha), radius = 7f)
                        VanGoghShaderDraw.drawSmallChromeGlyph(
                            ctx, if (collapsed) '^' else 'v', x + 10f, curY + 12f, 4.2f,
                            VanGoghShaderDraw.withAlpha(0xEAD084, 0.85f * alpha),
                        )
                        val fitted = VanGoghState.fitText(label, w - 66f, 14f)
                        VanGoghState.drawText(
                            ctx, fitted, x + 20f, curY + 4.5f, 14f,
                            VanGoghShaderDraw.withAlpha(0xF4F5FA, 0.94f * alpha),
                        )
                        VanGoghShaderDraw.drawShaderRect2D(
                            ctx, setup, x + w - 38f, curY + 4f, 32f, 16f,
                            VanGoghShaderDraw.MODE_TOGGLE, anim, alpha,
                        )
                        addClippedHit(x + w - 40f, curY, 40f, 24f, clipTop, clipBot, 0) { _, _, _ ->
                            v.enabled = !v.enabled
                            ConfigSystem.store(ModuleManager.modulesConfig)
                            VanGoghState.playChime(if (v.enabled) 1.15f else 0.92f)
                        }
                        addClippedHit(x, curY, w - 42f, 24f, clipTop, clipBot, 0) { _, _, _ ->
                            if (!collapsedGroups.add(key)) collapsedGroups.remove(key)
                            VanGoghState.playChime(1.02f)
                        }
                    }
                    curY += 28f
                    val children = v.inner.filter { it.name != "Enabled" && it.isUiVisible() }
                    if (v.enabled && !collapsed && children.isNotEmpty()) {
                        curY += renderValueGroup(ctx, setup, key, children, x + 10f, curY, w - 10f, clipTop, clipBot, mouseX, mouseY, dt, alpha)
                    }
                }

                is ModeValueGroup<*> -> {
                    val modes = v.modes
                    val activeIdx = modes.indexOf(v.activeMode).coerceAtLeast(0)
                    if (curY + 26f >= clipTop && curY <= clipBot) {
                        val rawTag = v.activeMode.tag
                        val modeDisp = if (zh) UiLocalization.displayName(rawTag) else rawTag
                        val pillW = (VanGoghState.measureText(modeDisp, 13.5f) + 20f).coerceAtMost(w * 0.56f)
                        val pillText = VanGoghState.fitText(modeDisp, pillW - 18f, 13.5f)
                        val fitted = VanGoghState.fitText(label, w - pillW - 10f, 14f)
                        VanGoghState.drawText(
                            ctx, fitted, x + 2f, curY + 4f, 14f,
                            VanGoghShaderDraw.withAlpha(0xEEF2FC, 0.92f * alpha),
                        )
                        UiDraw.fillBox(
                            ctx, x + w - pillW, curY + 2f, pillW, 20f,
                            VanGoghShaderDraw.withAlpha(0x1C3875, 0.78f * alpha),
                            radius = 10f,
                            borderColor = VanGoghShaderDraw.withAlpha(0xF0CA64, 0.55f * alpha),
                            borderWidth = 0.9f,
                        )
                        VanGoghState.drawText(
                            ctx, pillText, x + w - pillW + 10f, curY + 4.5f, 13.5f,
                            VanGoghShaderDraw.withAlpha(0xFFE99E, 0.96f * alpha),
                        )
                        addClippedHit(x, curY, w, 24f, clipTop, clipBot, -1) { btn, _, _ ->
                            if (modes.isNotEmpty()) {
                                val next = if (btn == 1) (activeIdx - 1 + modes.size) % modes.size else (activeIdx + 1) % modes.size
                                runCatching { v.setByString(modes[next].tag) }
                                ConfigSystem.store(ModuleManager.modulesConfig)
                                VanGoghState.playChime(1.08f)
                            }
                        }
                    }
                    curY += 27f
                    val activeChildren = v.activeMode.inner.filter { it.isUiVisible() }
                    if (activeChildren.isNotEmpty()) {
                        curY += renderValueGroup(
                            ctx, setup, "$key/${v.activeMode.tag}", activeChildren,
                            x + 10f, curY, w - 10f, clipTop, clipBot, mouseX, mouseY, dt, alpha,
                        )
                    }
                }

                is ValueGroup -> {
                    val collapsed = key in collapsedGroups
                    if (curY + 24f >= clipTop && curY <= clipBot) {
                        UiDraw.fillBox(ctx, x, curY, w, 22f, VanGoghShaderDraw.withAlpha(0x0E1F46, 0.45f * alpha), radius = 6f)
                        VanGoghShaderDraw.drawSmallChromeGlyph(
                            ctx, if (collapsed) '^' else 'v', x + 10f, curY + 11f, 4.2f,
                            VanGoghShaderDraw.withAlpha(0xD8E2FA, 0.82f * alpha),
                        )
                        val fitted = VanGoghState.fitText(label, w - 26f, 13.5f)
                        VanGoghState.drawText(
                            ctx, fitted, x + 20f, curY + 3.5f, 13.5f,
                            VanGoghShaderDraw.withAlpha(0xDCE5FA, 0.90f * alpha),
                        )
                        addClippedHit(x, curY, w, 22f, clipTop, clipBot, 0) { _, _, _ ->
                            if (!collapsedGroups.add(key)) collapsedGroups.remove(key)
                            VanGoghState.playChime(1.0f)
                        }
                    }
                    curY += 26f
                    val children = v.inner.filter { it.isUiVisible() }
                    if (!collapsed && children.isNotEmpty()) {
                        curY += renderValueGroup(ctx, setup, key, children, x + 10f, curY, w - 10f, clipTop, clipBot, mouseX, mouseY, dt, alpha)
                    }
                }

                else -> {
                    when (v.valueType) {
                        ValueType.BOOLEAN -> {
                            val bv = v as? Value<Boolean>
                            val cur = (bv?.get() as? Boolean) ?: false
                            val anim = approach(toggleAnims[key] ?: if (cur) 1f else 0f, if (cur) 1f else 0f, 14f, dt)
                            toggleAnims[key] = anim
                            if (curY + 24f >= clipTop && curY <= clipBot) {
                                val fitted = VanGoghState.fitText(label, w - 42f, 14.5f)
                                VanGoghState.drawText(
                                    ctx, fitted, x + 2f, curY + 4f, 14.5f,
                                    VanGoghShaderDraw.withAlpha(0xEEF2FC, 0.93f * alpha),
                                )
                                VanGoghShaderDraw.drawShaderRect2D(
                                    ctx, setup, x + w - 34f, curY + 3.5f, 32f, 16f,
                                    VanGoghShaderDraw.MODE_TOGGLE, anim, alpha,
                                )
                                if (bv != null) {
                                    addClippedHit(x, curY, w, 23f, clipTop, clipBot, 0) { _, _, _ ->
                                        val nowVal = (bv.get() as? Boolean) ?: false
                                        bv.set(!nowVal)
                                        ConfigSystem.store(ModuleManager.modulesConfig)
                                        VanGoghState.playChime(if (!nowVal) 1.14f else 0.92f)
                                    }
                                }
                            }
                            curY += 25f
                        }

                        ValueType.FLOAT, ValueType.INT -> {
                            val (cur, minV, maxV) = sliderTriple(v)
                            val ratio = ((cur - minV) / max(1e-5f, maxV - minV)).coerceIn(0f, 1f)
                            val valText = if (v.valueType == ValueType.INT) {
                                cur.roundToInt().toString()
                            } else {
                                String.format(Locale.ROOT, "%.2f", cur)
                            }
                            if (curY + 34f >= clipTop && curY <= clipBot) {
                                val vw = VanGoghState.measureText(valText, 13.5f)
                                val fitted = VanGoghState.fitText(label, w - vw - 12f, 14f)
                                VanGoghState.drawText(
                                    ctx, fitted, x + 2f, curY + 2f, 14f,
                                    VanGoghShaderDraw.withAlpha(0xEEF2FC, 0.92f * alpha),
                                )
                                VanGoghState.drawText(
                                    ctx, valText, x + w - vw - 2f, curY + 2f, 13.5f,
                                    VanGoghShaderDraw.withAlpha(0xFFE799, 0.95f * alpha),
                                )
                                val tx = x + 4f
                                val tw = w - 8f
                                val ty = curY + 23f
                                val hov = if (mouseX in (tx - 6f)..(tx + tw + 6f) && mouseY in (ty - 8f)..(ty + 8f)) 1f else 0f
                                VanGoghShaderDraw.drawGoldenStarlightSlider(ctx, tx, ty, tw, ratio, hov, alpha)
                                addClippedHit(tx - 6f, ty - 9f, tw + 12f, 18f, clipTop, clipBot, 0) { _, cx, _ ->
                                    activeSlider = SliderDrag(v, tx, tw, endHandle = false)
                                    applySlider(v, tx, tw, cx, endHandle = false)
                                }
                            }
                            curY += 34f
                        }

                        ValueType.FLOAT_RANGE, ValueType.INT_RANGE -> {
                            val q = rangeQuad(v)
                            val r0 = ((q[0] - q[2]) / max(1e-5f, q[3] - q[2])).coerceIn(0f, 1f)
                            val r1 = ((q[1] - q[2]) / max(1e-5f, q[3] - q[2])).coerceIn(0f, 1f)
                            val valText = if (v.valueType == ValueType.INT_RANGE) {
                                "${q[0].roundToInt()}..${q[1].roundToInt()}"
                            } else {
                                String.format(Locale.ROOT, "%.2f..%.2f", q[0], q[1])
                            }
                            if (curY + 46f >= clipTop && curY <= clipBot) {
                                val vw = VanGoghState.measureText(valText, 13.5f)
                                val fitted = VanGoghState.fitText(label, w - vw - 12f, 14f)
                                VanGoghState.drawText(
                                    ctx, fitted, x + 2f, curY + 2f, 14f,
                                    VanGoghShaderDraw.withAlpha(0xEEF2FC, 0.92f * alpha),
                                )
                                VanGoghState.drawText(
                                    ctx, valText, x + w - vw - 2f, curY + 2f, 13.5f,
                                    VanGoghShaderDraw.withAlpha(0xFFE799, 0.95f * alpha),
                                )
                                val tx = x + 4f
                                val tw = w - 8f
                                VanGoghShaderDraw.drawGoldenStarlightSlider(ctx, tx, curY + 22f, tw, r0, 0f, alpha)
                                VanGoghShaderDraw.drawGoldenStarlightSlider(ctx, tx, curY + 36f, tw, r1, 0f, alpha)
                                addClippedHit(tx - 6f, curY + 15f, tw + 12f, 14f, clipTop, clipBot, 0) { _, cx, _ ->
                                    activeSlider = SliderDrag(v, tx, tw, endHandle = false)
                                    applySlider(v, tx, tw, cx, endHandle = false)
                                }
                                addClippedHit(tx - 6f, curY + 29f, tw + 12f, 14f, clipTop, clipBot, 0) { _, cx, _ ->
                                    activeSlider = SliderDrag(v, tx, tw, endHandle = true)
                                    applySlider(v, tx, tw, cx, endHandle = true)
                                }
                            }
                            curY += 47f
                        }

                        ValueType.CHOOSE -> {
                            val cv = v as? ChoiceListValue<*>
                            if (cv != null) {
                                val list = cv.choices.toList()
                                val idx = list.indexOfFirst { it == cv.get() }.coerceAtLeast(0)
                                val rawTag = cv.get().tag
                                val dispTag = if (zh) UiLocalization.displayName(rawTag) else rawTag
                                if (curY + 25f >= clipTop && curY <= clipBot) {
                                    val pw = (VanGoghState.measureText(dispTag, 13.5f) + 18f).coerceAtMost(w * 0.56f)
                                    val pillTag = VanGoghState.fitText(dispTag, pw - 16f, 13.5f)
                                    val fitted = VanGoghState.fitText(label, w - pw - 10f, 14f)
                                    VanGoghState.drawText(
                                        ctx, fitted, x + 2f, curY + 4f, 14f,
                                        VanGoghShaderDraw.withAlpha(0xEEF2FC, 0.92f * alpha),
                                    )
                                    UiDraw.fillBox(
                                        ctx, x + w - pw, curY + 2f, pw, 19f,
                                        VanGoghShaderDraw.withAlpha(0x18326B, 0.75f * alpha),
                                        radius = 9.5f,
                                        borderColor = VanGoghShaderDraw.withAlpha(0xEAD084, 0.45f * alpha),
                                        borderWidth = 0.8f,
                                    )
                                    VanGoghState.drawText(
                                        ctx, pillTag, x + w - pw + 9f, curY + 4f, 13.5f,
                                        VanGoghShaderDraw.withAlpha(0xFFE799, 0.95f * alpha),
                                    )
                                    addClippedHit(x, curY, w, 24f, clipTop, clipBot, -1) { btn, _, _ ->
                                        if (list.isNotEmpty()) {
                                            val next = if (btn == 1) (idx - 1 + list.size) % list.size else (idx + 1) % list.size
                                            runCatching { cv.setByString(list[next].tag) }
                                            ConfigSystem.store(ModuleManager.modulesConfig)
                                            VanGoghState.playChime(1.08f)
                                        }
                                    }
                                }
                            }
                            curY += 26f
                        }

                        ValueType.MULTI_CHOOSE -> {
                            val mv = v as? MultiChoiceListValue<Tagged>
                            if (mv != null) {
                                val fitted = VanGoghState.fitText(label, w - 6f, 13.5f)
                                VanGoghState.drawText(
                                    ctx, fitted, x + 2f, curY + 2f, 13.5f,
                                    VanGoghShaderDraw.withAlpha(0xDCE6FC, 0.90f * alpha),
                                )
                                curY += 19f
                                var px = x + 2f
                                val activeSet = mv.get()
                                for (c in mv.choices) {
                                    val cDisp = if (zh) UiLocalization.displayName(c.tag) else c.tag
                                    val cw = (VanGoghState.measureText(cDisp, 12.5f) + 14f).coerceAtMost(w - 4f)
                                    val cText = VanGoghState.fitText(cDisp, cw - 12f, 12.5f)
                                    if (px + cw > x + w && px > x + 4f) {
                                        px = x + 2f
                                        curY += 21f
                                    }
                                    val sel = c in activeSet
                                    if (curY + 20f >= clipTop && curY <= clipBot) {
                                        UiDraw.fillBox(
                                            ctx, px, curY, cw, 18f,
                                            VanGoghShaderDraw.withAlpha(if (sel) 0x6A4E16 else 0x132756, 0.72f * alpha),
                                            radius = 9f,
                                            borderColor = VanGoghShaderDraw.withAlpha(if (sel) 0xFFE382 else 0x5B78B4, 0.55f * alpha),
                                            borderWidth = 0.8f,
                                        )
                                        VanGoghState.drawText(
                                            ctx, cText, px + 7f, curY + 2.5f, 12.5f,
                                            VanGoghShaderDraw.withAlpha(if (sel) 0xFFF3BF else 0xC8D6F5, 0.94f * alpha),
                                        )
                                        addClippedHit(px, curY, cw, 18f, clipTop, clipBot, 0) { _, _, _ ->
                                            mv.toggle(c)
                                            ConfigSystem.store(ModuleManager.modulesConfig)
                                            VanGoghState.playChime(if (c in mv.get()) 1.14f else 0.94f)
                                        }
                                    }
                                    px += cw + 5f
                                }
                                curY += 23f
                            }
                        }

                        ValueType.BIND -> {
                            val bv = v as? BindValue
                            if (bv != null) {
                                val listening = listeningValueBind === bv
                                val bk = bv.get().boundKey
                                val noneWord = if (zh) "无" else "None"
                                val bText = if (listening) "..." else if (bk == InputConstants.UNKNOWN) noneWord else bk.displayName.string
                                if (curY + 24f >= clipTop && curY <= clipBot) {
                                    val pw = VanGoghState.measureText(bText, 13f) + 16f
                                    val fitted = VanGoghState.fitText(label, w - pw - 10f, 14f)
                                    VanGoghState.drawText(
                                        ctx, fitted, x + 2f, curY + 4f, 14f,
                                        VanGoghShaderDraw.withAlpha(0xEEF2FC, 0.92f * alpha),
                                    )
                                    UiDraw.fillBox(
                                        ctx, x + w - pw, curY + 2f, pw, 18f,
                                        VanGoghShaderDraw.withAlpha(if (listening) 0x604714 else 0x162E63, 0.75f * alpha),
                                        radius = 9f,
                                    )
                                    VanGoghState.drawText(
                                        ctx, bText, x + w - pw + 8f, curY + 3.5f, 13f,
                                        VanGoghShaderDraw.withAlpha(0xFFE799, 0.95f * alpha),
                                    )
                                    addClippedHit(x, curY, w, 22f, clipTop, clipBot, -1) { btn, _, _ ->
                                        if (btn == 1) {
                                            bv.set(bv.get().copy(boundKey = InputConstants.UNKNOWN))
                                            ConfigSystem.store(ModuleManager.modulesConfig)
                                        } else {
                                            listeningValueBind = if (listening) null else bv
                                            listeningModuleBind = null
                                        }
                                        VanGoghState.playChime(1.04f)
                                    }
                                }
                            }
                            curY += 24f
                        }

                        else -> {
                            val rawVal = when (val curObj = v.get()) {
                                is Regex -> curObj.pattern
                                null -> ""
                                else -> curObj.toString()
                            }
                            val valStr = VanGoghState.fitText(rawVal, w * 0.48f, 13f)
                            if (curY + 22f >= clipTop && curY <= clipBot) {
                                val vw = VanGoghState.measureText(valStr, 13f)
                                val fitted = VanGoghState.fitText(label, w - vw - 10f, 13.5f)
                                VanGoghState.drawText(
                                    ctx, fitted, x + 2f, curY + 3f, 13.5f,
                                    VanGoghShaderDraw.withAlpha(0xDCE5FA, 0.88f * alpha),
                                )
                                VanGoghState.drawText(
                                    ctx, valStr, x + w - vw - 2f, curY + 3f, 13f,
                                    VanGoghShaderDraw.withAlpha(0xC8D8FA, 0.85f * alpha),
                                )
                            }
                            curY += 22f
                        }
                    }
                }
            }
        }
        return curY - startY
    }

    private fun addClippedHit(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        clipTop: Float,
        clipBot: Float,
        button: Int,
        action: (Int, Float, Float) -> Unit,
    ) {
        val y0 = max(y, clipTop)
        val y1 = min(y + h, clipBot)
        if (y1 > y0) {
            hits.add(HitBox(x, y0, w, y1 - y0, button, action))
        }
    }

    fun mouseClicked(mx: Float, my: Float, button: Int): Boolean {
        if (!isOpen || targetModule == null) return false
        if (mx < lastCardX || mx > lastCardX + lastCardW || my < lastCardY || my > lastCardY + lastCardH) {
            close()
            return true
        }
        for (i in hits.indices.reversed()) {
            val h = hits[i]
            if ((h.button == -1 || h.button == button) && h.contains(mx, my)) {
                h.action(button, mx, my)
                return true
            }
        }
        return true
    }

    fun mouseDragged(mx: Float): Boolean {
        val drag = activeSlider ?: return false
        applySlider(drag.value, drag.trackX, drag.trackW, mx, drag.endHandle)
        return true
    }

    fun mouseReleased(): Boolean {
        val had = activeSlider != null
        activeSlider = null
        return had
    }

    fun mouseScrolled(mx: Float, my: Float, verticalAmount: Double): Boolean {
        if (!isOpen || targetModule == null) return false
        if (mx in lastCardX..(lastCardX + lastCardW) && my in lastCardY..(lastCardY + lastCardH)) {
            targetScrollY -= (verticalAmount * 28.0).toFloat()
            return true
        }
        return false
    }

    fun keyPressed(event: KeyEvent): Boolean {
        if (!isListeningKey) return false
        val keyCode = event.key()
        val bound = if (keyCode == InputConstants.KEY_ESCAPE || keyCode == InputConstants.KEY_DELETE || keyCode == InputConstants.KEY_BACKSPACE) {
            InputConstants.UNKNOWN
        } else {
            InputConstants.getKey(event)
        }
        listeningModuleBind?.let { mod ->
            mod.bindValue.set(mod.bindValue.get().copy(boundKey = bound))
        }
        listeningValueBind?.let { bv ->
            bv.set(bv.get().copy(boundKey = bound))
        }
        ConfigSystem.store(ModuleManager.modulesConfig)
        listeningModuleBind = null
        listeningValueBind = null
        VanGoghState.playChime(1.1f)
        return true
    }

    private fun sliderTriple(v: Value<*>): Triple<Float, Float, Float> {
        val rv = v as? RangedValue<*> ?: return Triple(0f, 0f, 1f)
        val s = (rv.range.start as? Number)?.toFloat() ?: 0f
        val e = (rv.range.endInclusive as? Number)?.toFloat() ?: 1f
        val c = (v.get() as? Number)?.toFloat() ?: s
        return Triple(c, s, e)
    }

    private fun rangeQuad(v: Value<*>): FloatArray {
        val rv = v as? RangedValue<*> ?: return floatArrayOf(0f, 1f, 0f, 1f)
        val minV = (rv.range.start as? Number)?.toFloat() ?: 0f
        val maxV = (rv.range.endInclusive as? Number)?.toFloat() ?: 1f
        return when (val cur = v.get()) {
            is ClosedFloatingPointRange<*> -> floatArrayOf(
                (cur.start as? Number)?.toFloat() ?: minV,
                (cur.endInclusive as? Number)?.toFloat() ?: maxV,
                minV,
                maxV,
            )
            is IntRange -> floatArrayOf(cur.first.toFloat(), cur.last.toFloat(), minV, maxV)
            else -> floatArrayOf(minV, maxV, minV, maxV)
        }
    }

    private fun applySlider(v: Value<*>, trackX: Float, trackW: Float, mx: Float, endHandle: Boolean) {
        val t = ((mx - trackX) / max(1f, trackW)).coerceIn(0f, 1f)
        if (v.valueType == ValueType.FLOAT_RANGE || v.valueType == ValueType.INT_RANGE) {
            val q = rangeQuad(v)
            val raw = q[2] + t * (q[3] - q[2])
            val ns = if (!endHandle) min(raw, q[1]) else q[0]
            val ne = if (endHandle) max(raw, q[0]) else q[1]
            val str = if (v.valueType == ValueType.INT_RANGE) {
                "${ns.roundToInt()}..${ne.roundToInt()}"
            } else {
                String.format(Locale.ROOT, "%.2f..%.2f", ns, ne)
            }
            runCatching { v.setByString(str) }
        } else {
            val (_, minV, maxV) = sliderTriple(v)
            val raw = minV + t * (maxV - minV)
            val str = if (v.valueType == ValueType.INT) raw.roundToInt().toString() else String.format(Locale.ROOT, "%.2f", raw)
            runCatching { v.setByString(str) }
        }
        ConfigSystem.store(ModuleManager.modulesConfig)
    }

    private fun approach(cur: Float, target: Float, speed: Float, dt: Float): Float =
        cur + (target - cur) * (1f - exp(-speed * dt))
}
