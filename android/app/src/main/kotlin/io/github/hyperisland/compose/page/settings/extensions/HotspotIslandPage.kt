package io.github.hyperisland.compose.page.settings.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.ColorPaletteDialog
import io.github.hyperisland.compose.component.PreferenceDropdown
import io.github.hyperisland.compose.component.PreferenceSwitch
import io.github.hyperisland.compose.component.SectionTitle
import io.github.hyperisland.compose.component.SettingsAction
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.compose.component.parseHexColor
import io.github.hyperisland.compose.component.toArgbHex
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.data.rememberBooleanPreference
import io.github.hyperisland.compose.data.rememberStringPreference
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Next

@Composable
internal fun HotspotIslandPage(prefs: FlutterPrefsRepository, onBack: () -> Unit) {
    val actions = rememberHookScopeActions()
    val scopeFailed = stringResource(R.string.ext_scope_failed)
    val restartRequired = stringResource(R.string.restart_scope_app)

    val enabled = rememberBooleanPreference(prefs, KEY_HOTSPOT_ISLAND, false)
    val showWhenEmpty = rememberBooleanPreference(prefs, KEY_HOTSPOT_SHOW_WHEN_EMPTY, true)
    val leftMode = rememberStringPreference(prefs, KEY_HOTSPOT_LEFT_MODE, HOTSPOT_MODE_CLIENTS)
    val rightMode = rememberStringPreference(prefs, KEY_HOTSPOT_RIGHT_MODE, HOTSPOT_MODE_SPEED)
    val iconColor = rememberStringPreference(prefs, KEY_HOTSPOT_ICON_COLOR, "")
    var showColorDialog by remember { mutableStateOf(false) }

    val leftValues = listOf(HOTSPOT_MODE_CLIENTS, HOTSPOT_MODE_SPEED, HOTSPOT_MODE_TRAFFIC)
    val leftLabels = listOf(
        stringResource(R.string.ext_hotspot_mode_clients),
        stringResource(R.string.ext_hotspot_mode_speed),
        stringResource(R.string.ext_hotspot_mode_traffic),
    )
    val rightValues = listOf(HOTSPOT_MODE_SPEED, HOTSPOT_MODE_TRAFFIC, HOTSPOT_MODE_CLIENTS, HOTSPOT_MODE_NONE)
    val rightLabels = listOf(
        stringResource(R.string.ext_hotspot_mode_speed),
        stringResource(R.string.ext_hotspot_mode_traffic),
        stringResource(R.string.ext_hotspot_mode_clients),
        stringResource(R.string.disabled_option),
    )

    HookExtensionScaffold(
        title = stringResource(R.string.hotspot_island),
        onBack = onBack,
        snackbarHost = { SnackbarHost(actions.snackbar) },
        restartPackages = RESTART_SCOPE_ISLAND,
    ) {
        item {
            SectionTitle(stringResource(R.string.config))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                PreferenceSwitch(
                    title = stringResource(R.string.ext_hotspot_enable),
                    summary = stringResource(R.string.ext_hotspot_enable_summary),
                    icon = null,
                    checked = enabled.value,
                ) { value ->
                    if (actions.request(value, listOf(PKG_SYSTEM_UI), scopeFailed)) {
                        enabled.value = value
                        prefs.putBoolean(KEY_HOTSPOT_ISLAND, value)
                        actions.show(restartRequired)
                    }
                }
                AnimatedVisibility(visible = enabled.value) {
                    Column {
                        PreferenceSwitch(
                            title = stringResource(R.string.ext_hotspot_show_when_empty),
                            summary = stringResource(R.string.ext_hotspot_show_when_empty_summary),
                            icon = null,
                            checked = showWhenEmpty.value,
                        ) { value ->
                            showWhenEmpty.value = value
                            prefs.putBoolean(KEY_HOTSPOT_SHOW_WHEN_EMPTY, value)
                        }
                        PreferenceDropdown(
                            title = stringResource(R.string.ext_hotspot_left_mode),
                            summary = null,
                            icon = null,
                            items = leftLabels,
                            selectedIndex = leftValues.indexOf(leftMode.value).coerceAtLeast(0),
                        ) { index ->
                            val next = leftValues[index]
                            leftMode.value = next
                            prefs.putString(KEY_HOTSPOT_LEFT_MODE, next)
                        }
                        PreferenceDropdown(
                            title = stringResource(R.string.ext_hotspot_right_mode),
                            summary = null,
                            icon = null,
                            items = rightLabels,
                            selectedIndex = rightValues.indexOf(rightMode.value).coerceAtLeast(0),
                        ) { index ->
                            val next = rightValues[index]
                            rightMode.value = next
                            prefs.putString(KEY_HOTSPOT_RIGHT_MODE, next)
                        }
                        SettingsAction(
                            title = stringResource(R.string.ext_hotspot_icon_color),
                            summary = iconColor.value.ifBlank { stringResource(R.string.default_option) },
                            endIcon = MiuixIcons.Symbol.Next.imageVector,
                        ) { showColorDialog = true }
                    }
                }
            }
        }
    }

    ColorPaletteDialog(
        show = showColorDialog,
        title = stringResource(R.string.ext_hotspot_icon_color),
        initialColor = parseHexColor(iconColor.value, Color(0xFF34C759)),
        onDismiss = { showColorDialog = false },
        onDelete = {
            iconColor.value = ""
            prefs.remove(KEY_HOTSPOT_ICON_COLOR)
            showColorDialog = false
        },
    ) { color ->
        val value = color.toArgbHex()
        iconColor.value = value
        prefs.putString(KEY_HOTSPOT_ICON_COLOR, value)
        showColorDialog = false
    }
}
