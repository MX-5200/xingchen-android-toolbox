package app.xingchen.toolbox.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** Theme choices persisted by PreferencesStore. */
enum class XingchenThemeMode(val label: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色")
}

private val StarBlue = Color(0xFF3B82F6)
private val StarBlueDark = Color(0xFF9AC5FF)
private val Mint = Color(0xFF24B7A2)
private val Lavender = Color(0xFF8974E8)

private val LightColors = lightColorScheme(
    primary = StarBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEAFF),
    onPrimaryContainer = Color(0xFF071C35),
    secondary = Mint,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC8F3EB),
    onSecondaryContainer = Color(0xFF00201B),
    tertiary = Lavender,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE8DEFF),
    onTertiaryContainer = Color(0xFF241346),
    background = Color(0xFFF7F9FE),
    onBackground = Color(0xFF161A24),
    surface = Color(0xFFF7F9FE),
    onSurface = Color(0xFF161A24),
    surfaceVariant = Color(0xFFE9EEF7),
    onSurfaceVariant = Color(0xFF48515F),
    outline = Color(0xFF788594)
)

private val DarkColors = darkColorScheme(
    primary = StarBlueDark,
    onPrimary = Color(0xFF00315E),
    primaryContainer = Color(0xFF164A83),
    onPrimaryContainer = Color(0xFFD7E8FF),
    secondary = Color(0xFF79D6C6),
    onSecondary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF075047),
    onSecondaryContainer = Color(0xFF9FF3E2),
    tertiary = Color(0xFFC7B8FF),
    onTertiary = Color(0xFF39276D),
    tertiaryContainer = Color(0xFF514184),
    onTertiaryContainer = Color(0xFFE8DEFF),
    background = Color(0xFF0B101A),
    onBackground = Color(0xFFE4E9F3),
    surface = Color(0xFF101722),
    onSurface = Color(0xFFE4E9F3),
    surfaceVariant = Color(0xFF202A38),
    onSurfaceVariant = Color(0xFFB8C2D1),
    outline = Color(0xFF8995A6)
)

@Composable
fun XingchenTheme(
    mode: XingchenThemeMode,
    content: @Composable () -> Unit
) {
    val dark = when (mode) {
        XingchenThemeMode.SYSTEM -> isSystemInDarkTheme()
        XingchenThemeMode.LIGHT -> false
        XingchenThemeMode.DARK -> true
    }
    val view = LocalView.current
    val window = (view.context as? Activity)?.window
    DisposableEffect(window, dark) {
        window?.let {
            val controller = WindowCompat.getInsetsController(it, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
        onDispose { }
    }
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = androidx.compose.material3.Typography(),
        content = content
    )
}
