package io.github.hyperisland.compose.page.settings.appearance

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.ColorPaletteDialog
import io.github.hyperisland.compose.component.PreferenceSlider
import io.github.hyperisland.compose.component.PreferenceSwitch
import io.github.hyperisland.compose.component.PreferenceDropdown
import io.github.hyperisland.compose.component.SectionTitle
import io.github.hyperisland.compose.component.SettingsAction
import io.github.hyperisland.compose.component.parseHexColor
import io.github.hyperisland.compose.component.toArgbHex
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.data.rememberBooleanPreference
import io.github.hyperisland.compose.data.rememberLongPreference
import io.github.hyperisland.compose.data.rememberStringPreference
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Next

@Composable
internal fun AppearanceOutlinePage(prefs: FlutterPrefsRepository, onBack: () -> Unit) {
    val outlineValues = listOf("system", "show", "hide")
    val outlineLabels = listOf(stringResource(R.string.follow_system),
        stringResource(R.string.outline_force_show), stringResource(R.string.outline_force_hide))
    val islandOutline = rememberStringPreference(prefs, KEY_ISLAND_OUTLINE_MODE, "system")
    val focusOutline = rememberStringPreference(prefs, KEY_FOCUS_OUTLINE_MODE, "system")
    val outlineStyleValues = listOf("default", "subtle_light", "crisp_white", "tinted_dark")
    val outlineStyleLabels = listOf(
        stringResource(R.string.default_option),
        stringResource(R.string.outline_style_subtle_light),
        stringResource(R.string.outline_style_crisp_white),
        stringResource(R.string.outline_style_tinted_dark),
    )
    val outlineStyle = rememberStringPreference(prefs, KEY_ISLAND_OUTLINE_STYLE, "default")
    val outlineWidthTenths = rememberLongPreference(prefs, KEY_ISLAND_OUTLINE_WIDTH_TENTHS, 10L)
    var outlineWidthDraft by remember(outlineWidthTenths.value) {
        mutableFloatStateOf(outlineWidthTenths.value.coerceIn(5L, 20L).toFloat())
    }
    val bigMaterial = rememberStringPreference(prefs, KEY_MATERIAL_BIG, "")
    val expandMaterial = rememberStringPreference(prefs, KEY_MATERIAL_EXPAND, "")
    val expandFollowBig = rememberBooleanPreference(prefs, KEY_MATERIAL_EXPAND_FOLLOW, true)
    val islandOutlineEnabled = !usesSoftGlass(bigMaterial.value)
    val focusOutlineEnabled = !usesSoftGlass(
        if (expandFollowBig.value) bigMaterial.value else expandMaterial.value,
    )
    val smallIslandGlow = rememberBooleanPreference(prefs, KEY_SMALL_ISLAND_GLOW, false)
    val glowSingleColor = rememberBooleanPreference(prefs, KEY_GLOW_SINGLE_COLOR, false)
    val glowBaseColor = rememberStringPreference(prefs, KEY_GLOW_BASE_COLOR, "")
    var colorDialog by remember { mutableStateOf(false) }

    AppearanceDetailPage(title = stringResource(R.string.appearance_outline), onBack = onBack) {
        item {
            SectionTitle(stringResource(R.string.outline_control))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                PreferenceDropdown(stringResource(R.string.island_outline), null, null,
                    outlineLabels, outlineValues.indexOf(islandOutline.value).coerceAtLeast(0),
                    enabled = islandOutlineEnabled) {
                    islandOutline.value = outlineValues[it]
                    prefs.putString(KEY_ISLAND_OUTLINE_MODE, outlineValues[it])
                }
                PreferenceDropdown(stringResource(R.string.focus_outline), null, null,
                    outlineLabels, outlineValues.indexOf(focusOutline.value).coerceAtLeast(0),
                    enabled = focusOutlineEnabled) {
                    focusOutline.value = outlineValues[it]
                    prefs.putString(KEY_FOCUS_OUTLINE_MODE, outlineValues[it])
                }
                PreferenceDropdown(
                    title = stringResource(R.string.outline_style),
                    summary = stringResource(R.string.outline_style_summary),
                    icon = null,
                    items = outlineStyleLabels,
                    selectedIndex = outlineStyleValues.indexOf(outlineStyle.value).coerceAtLeast(0),
                    enabled = islandOutlineEnabled || focusOutlineEnabled,
                ) {
                    val next = outlineStyleValues[it]
                    outlineStyle.value = next
                    if (next == "default") prefs.remove(KEY_ISLAND_OUTLINE_STYLE)
                    else prefs.putString(KEY_ISLAND_OUTLINE_STYLE, next)
                }
                AnimatedVisibility(visible = outlineStyle.value != "default" && (islandOutlineEnabled || focusOutlineEnabled)) {
                    Column {
                        PreferenceSlider(
                            title = stringResource(R.string.outline_width),
                            icon = null,
                            value = outlineWidthDraft,
                            valueText = stringResource(R.string.dp_decimal_value, outlineWidthDraft / 10f),
                            valueRange = 5f..20f,
                            steps = 14,
                            resetVisible = outlineWidthDraft.roundToInt() != 10,
                            onReset = {
                                outlineWidthDraft = 10f
                                outlineWidthTenths.value = 10L
                                prefs.remove(KEY_ISLAND_OUTLINE_WIDTH_TENTHS)
                            },
                            onValueChange = { outlineWidthDraft = it.roundToInt().coerceIn(5, 20).toFloat() },
                            onValueChangeFinished = {
                                val v = outlineWidthDraft.roundToInt().coerceIn(5, 20).toLong()
                                outlineWidthTenths.value = v
                                if (v == 10L) prefs.remove(KEY_ISLAND_OUTLINE_WIDTH_TENTHS)
                                else prefs.putLong(KEY_ISLAND_OUTLINE_WIDTH_TENTHS, v)
                            },
                        )
                        LongPreferenceSlider(
                            prefs = prefs,
                            key = KEY_ISLAND_OUTLINE_ALPHA,
                            titleRes = R.string.outline_opacity,
                            minimum = 10,
                            maximum = 100,
                            default = 35,
                            increment = 5,
                            unit = SliderUnit.Percent,
                            showDefaultAsSystem = false,
                        )
                    }
                }
            }
        }
        item {
            SectionTitle(stringResource(R.string.outer_glow))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                PreferenceSwitch(
                    title = stringResource(R.string.small_island_glow),
                    summary = null,
                    icon = null,
                    checked = smallIslandGlow.value,
                ) {
                    smallIslandGlow.value = it
                    prefs.putBoolean(KEY_SMALL_ISLAND_GLOW, it)
                }
                LongPreferenceSlider(prefs, KEY_GLOW_RANGE, R.string.glow_range, 0, 100, 0, unit = SliderUnit.Percent)
                PreferenceSwitch(stringResource(R.string.single_color_glow), null, null, glowSingleColor.value) {
                    glowSingleColor.value = it; prefs.putBoolean(KEY_GLOW_SINGLE_COLOR, it)
                }
                AnimatedVisibility(visible = !glowSingleColor.value) {
                    SettingsAction(
                        title = stringResource(R.string.glow_base_color),
                        summary = glowBaseColor.value.ifBlank { stringResource(R.string.default_option) },
                        endIcon = MiuixIcons.Symbol.Next.imageVector,
                    ) { colorDialog = true }
                }
            }
        }
    }

    ColorPaletteDialog(
        show = colorDialog,
        title = stringResource(R.string.glow_base_color),
        initialColor = parseHexColor(glowBaseColor.value, Color(0xFF0096FF)),
        onDismiss = { colorDialog = false },
        onDelete = { glowBaseColor.value = ""; prefs.remove(KEY_GLOW_BASE_COLOR); colorDialog = false },
    ) { color ->
        val value = color.toArgbHex()
        glowBaseColor.value = value
        prefs.putString(KEY_GLOW_BASE_COLOR, value)
        colorDialog = false
    }
}
