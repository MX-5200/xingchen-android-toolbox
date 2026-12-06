/* Xingchen adaptation: let the host app's explicit theme override system mode. */
package com.kyant.backdrop.catalog.components

import androidx.compose.runtime.staticCompositionLocalOf

val LocalLiquidIsLightTheme = staticCompositionLocalOf { true }
