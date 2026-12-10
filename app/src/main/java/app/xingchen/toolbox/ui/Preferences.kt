package app.xingchen.toolbox.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** Small, explicit preference boundary for the offline app. */
class XingchenPreferences(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("xingchen_preferences", Context.MODE_PRIVATE)

    init {
        // The previous switch maps to a full style once; an explicit modern choice always wins.
        if (XingchenUiStyle.fromPreference(prefs.all[KEY_STYLE] as? String) == null) {
            val migrated = if (prefs.all[KEY_GLASS] == false) XingchenUiStyle.MATERIAL else XingchenUiStyle.LIQUID_GLASS
            persistStyle(migrated)
        }
    }

    var uiStyle: XingchenUiStyle
        get() = XingchenUiStyle.fromPreference(prefs.all[KEY_STYLE] as? String) ?: XingchenUiStyle.LIQUID_GLASS
        set(value) = persistStyle(value)

    /** Compatibility facade for older controls; turning glass off retains the last solid style. */
    var glassEnabled: Boolean
        get() = uiStyle.usesGlass
        set(value) {
            uiStyle = if (value) XingchenUiStyle.LIQUID_GLASS else {
                uiStyle.takeUnless { it.usesGlass }
                    ?: XingchenUiStyle.fromPreference(prefs.all[KEY_SOLID_STYLE] as? String)?.takeUnless { it.usesGlass }
                    ?: XingchenUiStyle.MATERIAL
            }
        }

    private fun persistStyle(value: XingchenUiStyle) {
        prefs.edit().apply {
            putString(KEY_STYLE, value.id)
            putBoolean(KEY_GLASS, value.usesGlass)
            if (!value.usesGlass) putString(KEY_SOLID_STYLE, value.id)
        }.apply()
    }

    var glassTransparency: Float
        get() = prefs.getFloat(KEY_TRANSPARENCY, 0.55f).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0.55f }
        set(value) = prefs.edit().putFloat(KEY_TRANSPARENCY, if (value.isFinite()) value.coerceIn(0f, 1f) else 0.55f).apply()

    var reduceMotion: Boolean
        get() = prefs.getBoolean(KEY_REDUCE_MOTION, false)
        set(value) = prefs.edit().putBoolean(KEY_REDUCE_MOTION, value).apply()

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_HAPTICS, true)
        set(value) = prefs.edit().putBoolean(KEY_HAPTICS, value).apply()

    var themeMode: XingchenThemeMode
        get() = prefs.getString(KEY_THEME, XingchenThemeMode.SYSTEM.name)
            ?.let { runCatching { XingchenThemeMode.valueOf(it) }.getOrNull() }
            ?: XingchenThemeMode.SYSTEM
        set(value) = prefs.edit().putString(KEY_THEME, value.name).apply()

    fun isFavorite(id: String): Boolean = prefs.getStringSet(KEY_FAVORITES, emptySet()).orEmpty().contains(id)

    fun favoriteIds(): Set<String> = prefs.getStringSet(KEY_FAVORITES, emptySet()).orEmpty().toSet()

    fun setFavorite(id: String, favorite: Boolean) {
        val ids = favoriteIds().toMutableSet()
        if (favorite) ids += id else ids -= id
        prefs.edit().putStringSet(KEY_FAVORITES, ids).apply()
    }

    fun recentIds(): List<String> = prefs.getString(KEY_RECENT, "")
        .orEmpty().split('|').filter { it.isNotBlank() }

    fun markRecent(id: String) {
        val ids = (listOf(id) + recentIds().filterNot { it == id }).take(MAX_RECENT)
        prefs.edit().putString(KEY_RECENT, ids.joinToString("|")).apply()
    }

    private companion object {
        const val KEY_STYLE = "ui_style"
        const val KEY_SOLID_STYLE = "last_solid_style"
        const val KEY_GLASS = "glass_enabled"
        const val KEY_HAPTICS = "haptics_enabled"
        const val KEY_TRANSPARENCY = "glass_transparency"
        const val KEY_REDUCE_MOTION = "reduce_motion"
        const val KEY_THEME = "theme_mode"
        const val KEY_FAVORITES = "favorite_tools"
        const val KEY_RECENT = "recent_tools"
        const val MAX_RECENT = 8
    }
}

@Composable
fun rememberXingchenPreferences(): XingchenPreferences {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember(context) { XingchenPreferences(context.applicationContext) }
}
