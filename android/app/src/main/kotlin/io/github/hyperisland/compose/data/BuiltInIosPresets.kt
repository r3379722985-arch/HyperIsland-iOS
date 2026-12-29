package io.github.hyperisland.compose.data

import android.content.Context
import io.github.hyperisland.R
import io.github.hyperisland.data.ExpandedCollapsePreferences
import io.github.hyperisland.utils.KEEP_ISLAND_MASTER_KEY
import io.github.hyperisland.utils.PrivacyIslandOptions
import org.json.JSONObject

/**
 * 内置「超仿 iOS」一键预设。
 *
 * 所有键名均对应当前 3.3.9-ios 配置注册表与 Hook 实际读取的 `pref_*` 键，
 * 通过 [PresetStore.apply] 直接写入配置。
 */
internal object BuiltInIosPresets {

    const val ID_PURE_BLACK = "builtin:ios_pure_black"
    const val ID_LIQUID_GLASS = "builtin:ios_liquid_glass"

    fun isBuiltin(id: String): Boolean = id == ID_PURE_BLACK || id == ID_LIQUID_GLASS

    fun all(context: Context): List<ConfigPreset> = listOf(
        pureBlack(context),
        liquidGlass(context),
    )

    private const val PURE_BLACK_MATERIAL_JSON =
        """{"type":"default","blur":0,"softSchema":3,"softLight":-1,"saturation":0,"brightness":0,"softDarker":0,"transparency":-0.57,"burn":0,"softRefraction":0,"softEdgeThickness":0.8,"softReflection":0,"directionalLightIntensity":1,"backgroundSaturation":0,"backgroundBrightness":0.04,"refraction":16,"edgeThickness":16,"reflectionStrength":42,"darker":14,"lightDirection":243,"dispersion":18,"blendColor":"#000000","blendOpacity":100,"highlight":false}"""

    private const val PURE_BLACK_EXPAND_MATERIAL_JSON =
        """{"type":"gaussian","blur":0,"softSchema":3,"softLight":-1,"saturation":0,"brightness":0,"softDarker":0,"transparency":-0.57,"burn":0,"softRefraction":0,"softEdgeThickness":0.8,"softReflection":0,"directionalLightIntensity":1,"backgroundSaturation":0,"backgroundBrightness":0.04,"refraction":16,"edgeThickness":16,"reflectionStrength":42,"darker":14,"lightDirection":243,"dispersion":18,"blendColor":"#000000","blendOpacity":100,"highlight":false}"""

    private const val LIQUID_GLASS_MATERIAL_JSON =
        """{"type":"soft_glass","blur":24,"softSchema":3,"softLight":0,"saturation":0,"brightness":0,"softDarker":18,"transparency":-0.57,"burn":0,"softRefraction":0,"softEdgeThickness":0.8,"softShapeEdgeWidth":0,"softShapeEdgePower":0,"softReflectionLighten":0,"softReflection":0,"directionalLightIntensity":1,"backgroundSaturation":0,"backgroundBrightness":0.04,"refraction":16,"depthEffect":100,"edgeThickness":16,"reflectionStrength":42,"darker":14,"lightDirection":243,"dispersion":18,"blendColor":"#101014","blendOpacity":60,"highlight":true}"""

    fun pureBlack(context: Context): ConfigPreset = ConfigPreset(
        id = ID_PURE_BLACK,
        title = context.getString(R.string.preset_builtin_ios_pure_black_title),
        content = context.getString(R.string.preset_builtin_ios_pure_black_summary),
        author = context.getString(R.string.preset_builtin_author),
        downloads = 0L,
        local = true,
        sections = baseIosSections(dynamicHighlightColor = true) + mapOf(
            "appearance_background" to jsonOf(
                "pref_island_blur_small_enabled" to false,
                "pref_island_blur_big_enabled" to false,
                "pref_island_blur_expand_enabled" to true,
                "pref_island_blur_small_radius" to 0,
                "pref_island_blur_big_radius" to 0,
                "pref_island_blur_expand_radius" to 0,
                "pref_island_blur_small_color" to "#000000",
                "pref_island_blur_big_color" to "#000000",
                "pref_island_blur_expand_color" to "#000000",
                "pref_island_glass_small_enabled" to false,
                "pref_island_glass_big_enabled" to false,
                "pref_island_glass_expand_enabled" to false,
                "pref_island_refraction_small_enabled" to false,
                "pref_island_refraction_big_enabled" to false,
                "pref_island_refraction_expand_enabled" to false,
                "pref_island_material_small_follow_big" to false,
                "pref_island_material_expand_follow_big" to false,
                "pref_island_material_small_config" to PURE_BLACK_MATERIAL_JSON,
                "pref_island_material_big_config" to PURE_BLACK_MATERIAL_JSON,
                "pref_island_material_expand_config" to PURE_BLACK_EXPAND_MATERIAL_JSON,
            ),
            "appearance_text" to jsonOf(
                "pref_island_text_area_height" to 40,
            ),
            "appearance_outline" to jsonOf(
                "pref_island_outline_mode" to "system",
                "pref_focus_outline_mode" to "hide",
                "pref_island_outline_style" to "default",
                "pref_island_outline_width_tenths" to 8,
                "pref_island_outline_alpha" to 28,
                "pref_outer_glow_single_color" to false,
            ),
        ),
    )

    fun liquidGlass(context: Context): ConfigPreset = ConfigPreset(
        id = ID_LIQUID_GLASS,
        title = context.getString(R.string.preset_builtin_ios_liquid_glass_title),
        content = context.getString(R.string.preset_builtin_ios_liquid_glass_summary),
        author = context.getString(R.string.preset_builtin_author),
        downloads = 0L,
        local = true,
        sections = baseIosSections(dynamicHighlightColor = false) + mapOf(
            "appearance_background" to jsonOf(
                "pref_island_blur_small_enabled" to true,
                "pref_island_blur_big_enabled" to true,
                "pref_island_blur_expand_enabled" to true,
                "pref_island_blur_small_radius" to 24,
                "pref_island_blur_big_radius" to 24,
                "pref_island_blur_expand_radius" to 24,
                "pref_island_blur_small_color" to "#101014",
                "pref_island_blur_big_color" to "#101014",
                "pref_island_blur_expand_color" to "#101014",
                "pref_island_material_small_follow_big" to false,
                "pref_island_material_expand_follow_big" to false,
                "pref_island_material_small_config" to LIQUID_GLASS_MATERIAL_JSON,
                "pref_island_material_big_config" to LIQUID_GLASS_MATERIAL_JSON,
                "pref_island_material_expand_config" to LIQUID_GLASS_MATERIAL_JSON,
            ),
            "appearance_text" to jsonOf(
                "pref_island_text_area_height" to 40,
                "pref_island_text_color_mode" to "follow_background",
                "pref_focus_notification_text_color_mode" to "follow_status_bar",
            ),
            "appearance_outline" to jsonOf(
                "pref_island_outline_mode" to "show",
                "pref_focus_outline_mode" to "hide",
                "pref_island_outline_style" to "subtle_light",
                "pref_island_outline_width_tenths" to 8,
                "pref_island_outline_alpha" to 40,
                "pref_outer_glow_single_color" to false,
            ),
        ),
    )

    private fun baseIosSections(dynamicHighlightColor: Boolean): Map<String, JSONObject> = linkedMapOf(
        "appearance_size" to jsonOf(
            "pref_island_height" to 37,
            "pref_island_corner_radius" to 50,
            "pref_expand_corner_radius" to 34,
            "pref_big_island_min_width" to 135,
            "pref_big_island_max_width" to 185,
            "pref_small_island_width" to 45,
            "pref_small_island_horizontal_offset" to 3,
            "pref_expand_top_gap" to 0,
            "pref_expand_content_top_gap" to 4,
        ),
        "appearance_icon" to jsonOf(
            "pref_island_icon_padding" to 10,
            "pref_round_icon_radius" to 41,
        ),
        "appearance_animation" to jsonOf(
            ExpandedCollapsePreferences.TYPE to ExpandedCollapsePreferences.TYPE_IOS,
            ExpandedCollapsePreferences.CURVE to "gentle",
            ExpandedCollapsePreferences.REBOUND to true,
            ExpandedCollapsePreferences.PRESS_TILT to true,
            ExpandedCollapsePreferences.RETURN_OVERSHOOT to true,
            ExpandedCollapsePreferences.GESTURE_FOLLOW to true,
            ExpandedCollapsePreferences.PARABOLIC to true,
            ExpandedCollapsePreferences.THROW_STRENGTH to "balanced",
            ExpandedCollapsePreferences.OVERSHOOT_DURATION to 320,
            ExpandedCollapsePreferences.OVERSHOOT_DAMPING to 90,
            ExpandedCollapsePreferences.KEEP_CONTENT_SIZE to false,
            ExpandedCollapsePreferences.ENABLED to true,
        ),
        "default_config" to jsonOf(
            "pref_default_timeout" to 5,
            "pref_default_island_outer_glow" to "off",
            "pref_default_outer_glow" to "off",
            "pref_default_force_outer_glow" to false,
            "pref_default_force_island_outer_glow" to false,
            "pref_default_dynamic_highlight_color" to dynamicHighlightColor,
            "pref_default_marquee" to true,
            "pref_default_marquee_auto_hide" to "2",
            "pref_default_focus_notif" to true,
            "pref_default_first_float" to false,
            "pref_default_enable_float" to false,
            "pref_default_suppress_heads_up" to true,
            "pref_default_restore_lockscreen" to true,
            "pref_default_show_island_icon" to true,
            "pref_default_aod_text" to true,
        ),
        "hide_behavior" to jsonOf(
            "pref_temp_hide_behavior_enabled" to true,
            "pref_temp_hide_fullscreen_landscape_disable" to true,
            "pref_temp_hide_fullscreen" to false,
            "pref_temp_hide_screen_locked" to false,
            "pref_temp_hide_notification_center" to false,
            "pref_temp_hide_foreground_app" to false,
            "pref_temp_hide_bouncer_showing" to false,
            "pref_temp_hide_screen_pinning" to false,
        ),
        "keep_island" to jsonOf(
            KEEP_ISLAND_MASTER_KEY to true,
            "pref_keep_island_duo_mode" to false,
            "pref_keep_island_auto_hide" to true,
            "pref_keep_island_hide_landscape" to true,
            "pref_keep_island_charging_follow_default" to true,
            "pref_keep_island_locked_follow_default" to true,
            "pref_keep_island_left_content" to """[""]""",
            "pref_keep_island_right_content" to """[""]""",
            "pref_keep_island_show_island_icon" to false,
            "pref_keep_island_show_notification" to false,
            "pref_keep_island_focus_notification" to false,
            "pref_keep_island_focus_content_type" to "charging",
            "pref_keep_island_expand_text_color_mode" to "white",
        ),
        "other" to jsonOf(
            "pref_marquee_feature" to true,
            "pref_big_island_collapse_action" to "none",
            "pref_expanded_collapse_action" to "none",
            "pref_island_swipe_ignore_ongoing" to true,
        ),
        "ext_smooth_island" to jsonOf(
            "pref_smooth_island" to true,
            "pref_smooth_island_smoothing" to 1,
        ),
        "ext_focus_unlock" to jsonOf(
            "pref_unlock_all_focus" to true,
        ),
        "ext_xmsf" to jsonOf(
            "pref_unlock_focus_auth" to true,
        ),
        "ext_face_unlock_icon" to jsonOf(
            "pref_hide_lockscreen_face_unlock_icon" to true,
        ),
        "ext_face_unlock_island" to jsonOf(
            "pref_face_unlock_island" to true,
            "pref_face_unlock_island_animation_style" to "lock",
            "pref_face_unlock_island_keep_until_keyguard_hidden" to true,
            "pref_face_unlock_island_first_float" to true,
        ),
        "ext_privacy_island" to jsonOf(
            PrivacyIslandOptions.ENABLED_KEY to true,
            PrivacyIslandOptions.KEY to PrivacyIslandOptions().encode(),
        ),
        "ext_disable_status_bar_privacy_dot" to jsonOf(
            "pref_disable_status_bar_privacy_dot" to true,
        ),
        "ext_screen_recorder" to jsonOf(
            "pref_screen_recorder_island" to true,
            "pref_screen_recorder_icon_style" to "ios",
            "pref_screen_recorder_immediate_start" to true,
        ),
        "ext_hotspot_island" to jsonOf(
            "pref_hotspot_island" to true,
            "pref_hotspot_show_when_empty" to true,
            "pref_hotspot_left_mode" to "clients",
            "pref_hotspot_right_mode" to "speed",
            "pref_hotspot_icon_color" to "#34C759",
        ),
    )

    private fun jsonOf(vararg pairs: Pair<String, Any>): JSONObject =
        JSONObject().apply {
            pairs.forEach { (key, value) -> put(key, value) }
        }
}
