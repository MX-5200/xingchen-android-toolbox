package app.xingchen.toolbox.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/** Light/dark mode is independent from the selected visual style. */
enum class XingchenThemeMode(val label: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色")
}

/** Stable preference IDs keep appearance choices compatible with future renames. */
enum class XingchenUiStyle(val id: String, val label: String, val description: String) {
    LIQUID_GLASS("liquid_glass", "液态玻璃", "通透折射、柔和星云与跟手高光"),
    MATERIAL("material", "现代 Material", "柔和配色、层次卡片与清晰控件"),
    MINIMAL("minimal", "轻量简洁", "纯净底色、细线分区与平面卡片");

    val usesGlass: Boolean get() = this == LIQUID_GLASS

    companion object {
        fun fromPreference(value: String?): XingchenUiStyle? = entries.firstOrNull {
            it.id == value || it.name == value
        }
    }
}

val LocalXingchenUiStyle = staticCompositionLocalOf { XingchenUiStyle.LIQUID_GLASS }

private val StarBlueDark = Color(0xFFB6C8FF)
private val Mint = Color(0xFF16877D)
private val MintDark = Color(0xFF78D6C8)
private val Lavender = Color(0xFF7558C8)
private val LavenderDark = Color(0xFFC5B4FF)

private val LiquidLightColors = lightColorScheme(
    primary = Color(0xFF2768C7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEAFF),
    onPrimaryContainer = Color(0xFF102B4A),
    secondary = Mint,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCF1E9),
    onSecondaryContainer = Color(0xFF082D27),
    tertiary = Lavender,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFECE4FF),
    onTertiaryContainer = Color(0xFF302051),
    background = Color(0xFFF3F6FC),
    onBackground = Color(0xFF18212E),
    surface = Color(0xFFF8FAFE),
    onSurface = Color(0xFF18212E),
    surfaceVariant = Color(0xFFE7EDF6),
    onSurfaceVariant = Color(0xFF4B586A),
    outline = Color(0xFF7A8798),
    outlineVariant = Color(0xFFD1D9E5)
)

private val LiquidDarkColors = darkColorScheme(
    primary = StarBlueDark,
    onPrimary = Color(0xFF102E55),
    primaryContainer = Color(0xFF203F69),
    onPrimaryContainer = Color(0xFFD8E6FF),
    secondary = MintDark,
    onSecondary = Color(0xFF063B33),
    secondaryContainer = Color(0xFF12554B),
    onSecondaryContainer = Color(0xFFA5F1E3),
    tertiary = LavenderDark,
    onTertiary = Color(0xFF35225E),
    tertiaryContainer = Color(0xFF514175),
    onTertiaryContainer = Color(0xFFEAE0FF),
    background = Color(0xFF0B121D),
    onBackground = Color(0xFFE5ECF6),
    surface = Color(0xFF111B29),
    onSurface = Color(0xFFE5ECF6),
    surfaceVariant = Color(0xFF202D3D),
    onSurfaceVariant = Color(0xFFBDC9D8),
    outline = Color(0xFF8796A9),
    outlineVariant = Color(0xFF354356)
)

private val MaterialLightColors = lightColorScheme(
    primary = Color(0xFF42628B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5E3FA),
    onPrimaryContainer = Color(0xFF102F55),
    secondary = Color(0xFF56616E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDAE3EF),
    onSecondaryContainer = Color(0xFF18232F),
    tertiary = Color(0xFF715879),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF3DDF4),
    onTertiaryContainer = Color(0xFF2A1632),
    background = Color(0xFFF4F5F8),
    onBackground = Color(0xFF1B1D22),
    surface = Color(0xFFFAF9FD),
    onSurface = Color(0xFF1B1D22),
    surfaceVariant = Color(0xFFE4E5EA),
    onSurfaceVariant = Color(0xFF464950),
    outline = Color(0xFF767982),
    outlineVariant = Color(0xFFC6C8D0)
)

private val MaterialDarkColors = darkColorScheme(
    primary = Color(0xFFA9C7F5),
    onPrimary = Color(0xFF17365E),
    primaryContainer = Color(0xFF304B70),
    onPrimaryContainer = Color(0xFFD7E4FF),
    secondary = Color(0xFFBEC8D5),
    onSecondary = Color(0xFF29333F),
    secondaryContainer = Color(0xFF3B4654),
    onSecondaryContainer = Color(0xFFDCE4F0),
    tertiary = Color(0xFFD9BFE1),
    onTertiary = Color(0xFF3C2945),
    tertiaryContainer = Color(0xFF53405C),
    onTertiaryContainer = Color(0xFFF0DDF6),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE2E2E8),
    surface = Color(0xFF191B20),
    onSurface = Color(0xFFE2E2E8),
    surfaceVariant = Color(0xFF2E3037),
    onSurfaceVariant = Color(0xFFC4C6D0),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF45474E)
)

private val MinimalLightColors = lightColorScheme(
    primary = Color(0xFF245C91),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEAF1F8),
    onPrimaryContainer = Color(0xFF183B5D),
    secondary = Color(0xFF386D62),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDF4F1),
    onSecondaryContainer = Color(0xFF23483F),
    tertiary = Color(0xFF625B86),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF1EFF7),
    onTertiaryContainer = Color(0xFF3F395F),
    background = Color(0xFFF8F9FB),
    onBackground = Color(0xFF202329),
    surface = Color(0xFFFEFEFF),
    onSurface = Color(0xFF202329),
    surfaceVariant = Color(0xFFF1F3F6),
    onSurfaceVariant = Color(0xFF525760),
    outline = Color(0xFF777D87),
    outlineVariant = Color(0xFFDADDE3)
)

private val MinimalDarkColors = darkColorScheme(
    primary = Color(0xFFA5C9EC),
    onPrimary = Color(0xFF173550),
    primaryContainer = Color(0xFF23384C),
    onPrimaryContainer = Color(0xFFD5E8FC),
    secondary = Color(0xFF9BCDC0),
    onSecondary = Color(0xFF183B33),
    secondaryContainer = Color(0xFF233F39),
    onSecondaryContainer = Color(0xFFC1E9DF),
    tertiary = Color(0xFFC6BDE5),
    onTertiary = Color(0xFF332B52),
    tertiaryContainer = Color(0xFF3D3755),
    onTertiaryContainer = Color(0xFFE0DAF6),
    background = Color(0xFF111316),
    onBackground = Color(0xFFE5E7EB),
    surface = Color(0xFF17191D),
    onSurface = Color(0xFFE5E7EB),
    surfaceVariant = Color(0xFF22252A),
    onSurfaceVariant = Color(0xFFC0C4CB),
    outline = Color(0xFF8A9098),
    outlineVariant = Color(0xFF393D44)
)

private val BaseTypography = Typography()

private val LiquidTypography = BaseTypography.copy(
    headlineLarge = BaseTypography.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = BaseTypography.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.35).sp),
    headlineSmall = BaseTypography.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleLarge = BaseTypography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = BaseTypography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
)

private val MaterialTypography = BaseTypography.copy(
    headlineLarge = BaseTypography.headlineLarge.copy(letterSpacing = (-0.25).sp),
    headlineSmall = BaseTypography.headlineSmall.copy(fontWeight = FontWeight.Medium),
    titleLarge = BaseTypography.titleLarge.copy(fontWeight = FontWeight.Medium)
)

private val MinimalTypography = BaseTypography.copy(
    headlineSmall = BaseTypography.headlineSmall.copy(fontWeight = FontWeight.Medium),
    titleLarge = BaseTypography.titleLarge.copy(fontWeight = FontWeight.Medium),
    titleMedium = BaseTypography.titleMedium.copy(fontWeight = FontWeight.Medium)
)

private val MinimalShapes = Shapes(
    extraSmall = RoundedCornerShape(5.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

@Composable
fun XingchenTheme(
    mode: XingchenThemeMode,
    style: XingchenUiStyle = XingchenUiStyle.LIQUID_GLASS,
    content: @Composable () -> Unit
) {
    val dark = when (mode) {
        XingchenThemeMode.SYSTEM -> isSystemInDarkTheme()
        XingchenThemeMode.LIGHT -> false
        XingchenThemeMode.DARK -> true
    }
    val colors = when (style) {
        XingchenUiStyle.LIQUID_GLASS -> if (dark) LiquidDarkColors else LiquidLightColors
        XingchenUiStyle.MATERIAL -> if (dark) MaterialDarkColors else MaterialLightColors
        XingchenUiStyle.MINIMAL -> if (dark) MinimalDarkColors else MinimalLightColors
    }
    val typography = when (style) {
        XingchenUiStyle.LIQUID_GLASS -> LiquidTypography
        XingchenUiStyle.MATERIAL -> MaterialTypography
        XingchenUiStyle.MINIMAL -> MinimalTypography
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
    CompositionLocalProvider(LocalXingchenUiStyle provides style) {
        MaterialTheme(
            colorScheme = colors,
            typography = typography,
            shapes = if (style == XingchenUiStyle.MINIMAL) MinimalShapes else Shapes(),
            content = content
        )
    }
}
