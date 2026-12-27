package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland

import io.github.hyperisland.utils.IslandBehaviorConfig
import io.github.hyperisland.xposed.ConfigManager

internal interface IslandSettings {
    val removePlaceholder: Boolean get() = false
    val threeIslands: Boolean
    val landscapeFull: Boolean get() = false
    val landscapeMore: Boolean get() = false
    val statusIconDuo: Boolean get() = false
}

internal object ThreeIslandPreferences : IslandSettings {
    override val threeIslands = true
    override val removePlaceholder: Boolean
        get() = ConfigManager.getBoolean(IslandBehaviorConfig.BALANCE_AUTO_FILL_KEY, false)
}
