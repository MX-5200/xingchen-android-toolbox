/*
 * Adapted from Kyant0/AndroidLiquidGlass 2.0.2 (Apache-2.0).
 * Android-only adaptation: merge the common expect declaration and Android
 * actual implementation into a regular suspend function. Rendering unchanged.
 */
package com.kyant.backdrop.catalog.utils

import kotlinx.coroutines.android.awaitFrame as awaitAndroidFrame

suspend fun awaitFrame() {
    awaitAndroidFrame()
}
