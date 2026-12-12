# Third-party notices

## AndroidLiquidGlass / Backdrop

- Project: [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)
- Author: Kyant
- License: Apache License, Version 2.0
- Version: `2.0.2`
- Exact source commit: `e09a0cb02de6d566c9de0070fcd3329d759ea005`
- Maven dependency: `io.github.kyant0:backdrop:2.0.2`
- Complete license: [licenses/Backdrop-LICENSE.txt](licenses/Backdrop-LICENSE.txt)
- An identical license is bundled in `app/src/main/assets/licenses/Backdrop-LICENSE.txt`.

The following official demonstration sources are included under `app/src/main/java/com/kyant/backdrop/catalog/`, as the basis for the application adapters, with modifications described below:

```text
components/LiquidBottomTabs.kt
components/LiquidBottomTab.kt
components/LiquidButton.kt
components/LiquidToggle.kt
components/LiquidSlider.kt
utils/DampedDragAnimation.kt
utils/InteractiveHighlight.kt
utils/DragGestureInspector.kt
```

Modifications made by Xingchen:

1. Added source, version, commit, license and modification headers.
2. In `LiquidBottomTabs.kt` and `LiquidToggle.kt`, replaced the system-only light/dark lookup with the host app's `LocalLiquidIsLightTheme` composition local. This allows the user's explicit app theme to control the glass rendering.
3. Adapted the upstream common/Android `awaitFrame` expect/actual pair into the Android-only `utils/Coroutines.kt`, delegating to `kotlinx.coroutines.android.awaitFrame`.
4. Added the host theme composition local in `components/LiquidTheme.kt` and app integration in `app.xingchen.toolbox.ui.GlassChrome`. These are Xingchen integration code.

5. Preview 0.3.0 restores the complete official bottom-tab optical chain: the alpha-zero content capture row, its press-driven 1.2x content scale, CombinedBackdrop, main lens, 78/56 lens expansion, velocity deformation, dynamic dispersion, shadows and interaction light. Preview 0.2.0's background-only fixed-lens rewrite is superseded; its claim that the intentional capture row was inherently a rendering bug is withdrawn.
6. The button retains upstream touch translation, directional stretching, Hue tint and InteractiveHighlight shader. The toggle and newly included slider retain upstream 1.5x press scaling, track composition, dynamic blur/lens/chromatic aberration, velocity deformation, shadow and surface fade. Target-position translation is expressed as a layout offset where appropriate. Opt-in reduced motion and surface-only transparency are host settings, with reduced motion disabled by default.
7. Adaptations include latest callbacks/dimensions/RTL state, synchronous drag targets, a separate cancellation path, release-job cancellation, and single switch semantics. These changes do not remove the original optical or spring/velocity formulas. The upstream drag and highlight utilities are actively invoked.
8. App-side GlassSurface cards use an independent opaque scene with a 20/24dp dispersed lens, 2dp blur, inner/outer shadows, touch-following highlight and press deformation. Floating controls sample page content; global glass-off branches stop recording glass scenes and invoking optical components. The host reserves space for full tab deformation without adding an outer clip.

The fixed Backdrop dependency still supplies the actual blur, shape-aware RuntimeShader lens refraction, chromatic aberration and highlights. The control composition and gesture/animation implementation have been adapted and should not be represented as unmodified upstream samples. The glass switch selects real Backdrop optics or native solid surfaces. No pure translucent approximation is labelled as a glass effect.

## Other dependencies

This project uses these libraries through Gradle; they are not copied application source:

| Dependency | Project / publisher | License |
| --- | --- | --- |
| AndroidX Core, Activity and Material3 | Android Open Source Project / Google | Apache-2.0 |
| Jetpack / Compose Multiplatform UI and Foundation | AOSP and JetBrains | Apache-2.0 |
| Compose Material Icons | Android Open Source Project | Apache-2.0 |
| Kotlin standard library and Compose compiler plugin | JetBrains | Apache-2.0 |
| kotlinx.coroutines | JetBrains | Apache-2.0 |
| shapes `1.2.1` | Kyant0 | Apache-2.0 |
| JUnit `4.13.2` (tests only) | JUnit team | EPL-1.0 |
| JSON-java `20250517` (tests only) | JSON-java contributors | Public domain |

Android platform APIs are supplied by the operating system and are not an embedded Android framework distribution. Build tools and SDKs remain local build dependencies and are not included in the repository or app source archive.

The independent Xingchen application does not incorporate another application's decompiled implementation, private assets, embedded credentials or user data. Public service host names and request/response contracts were researched from public pages and the saved reference documentation, then independently implemented.

## Online and media components added in 0.4.0

| Component | Version | License / source |
| --- | --- | --- |
| youtubedl-android library + common + ffmpeg | 0.18.1, commit `d725d5c9a18c3a99a13ee0308bf78275dc310760` | GPL-3.0; [fixed source](https://github.com/yausername/youtubedl-android/tree/d725d5c9a18c3a99a13ee0308bf78275dc310760), [complete GPL text](licenses/GPL-3.0.txt) |
| yt-dlp bundled by that wrapper | bundled upstream build; runtime updates are optional | Unlicense for its own Python source; bundled dependencies retain their own licenses; [source](https://github.com/yt-dlp/yt-dlp) |
| CPython + native runtime libraries bundled by the wrapper | selected by upstream 0.18.1 artifacts | PSF and individual native-library licenses; [upstream native build instructions](https://github.com/yausername/youtubedl-android/blob/0.18.1/BUILD_PYTHON.md) |
| FFmpeg/native dependencies bundled by the wrapper | selected by upstream 0.18.1 artifacts | GPL/LGPL and dependency notices apply to the actual build; [upstream build instructions](https://github.com/yausername/youtubedl-android/blob/0.18.1/BUILD_FFMPEG.md), [FFmpeg source](https://ffmpeg.org/download.html) |
| AndroidX Media3 (ExoPlayer, HLS, DASH, session, UI) | 1.11.1 | Apache-2.0; [source](https://github.com/androidx/media) |
| jsoup | 1.24.1 | MIT; [complete embedded license](licenses/jsoup-LICENSE), [source](https://github.com/jhy/jsoup/tree/jsoup-1.24.1) |
| ZXing core | 3.5.4 | Apache-2.0; [source](https://github.com/zxing/zxing) |

The independently authored Xingchen source retains its Apache-2.0 grant. The distributed APK incorporates GPL-3.0 components, so the combined binary is distributed under GPL-3.0 terms; do not describe the combined APK as Apache-only. This is a source-available build with no technical restriction on replacing or rebuilding its dependencies. The Gradle coordinates are pinned and the project build scripts are supplied with the source archive. Unmodified dependency sources and native rebuilding instructions are available at the upstream references above. The GPL and jsoup license texts are also bundled in the APK and exposed by the in-app license screen.

## Document and OCR components added in 0.5.0

- PdfBox-Android `2.0.27.0`, Apache-2.0: https://github.com/TomRoush/PdfBox-Android. Bundles PDFBox/FontBox and CMap/font resources; upstream notices and individual resource licenses remain applicable. Its Bouncy Castle `1.72` dependencies retain their upstream licenses: https://www.bouncycastle.org/licence.html.
- Google ML Kit bundled text recognition `16.0.1` and Chinese text recognition `16.0.1`: https://developers.google.com/ml-kit/terms. These proprietary SDK/model components are governed by Google's terms and are not represented as Apache-2.0 source. OCR image processing uses the bundled on-device models; app source remains rebuildable with replaceable dependencies.

## Document helpers added in 0.6.0

- CommonMark Java `0.24.0`, BSD-2-Clause, copyright Robin Stocker: [fixed source and license](https://github.com/commonmark/commonmark-java/tree/commonmark-parent-0.24.0). The complete license is bundled as `assets/licenses/commonmark-LICENSE.txt`. Markdown is parsed independently; raw HTML is escaped and previews omit network images.
- AndroidX ExifInterface `1.4.1`, Apache-2.0: [AndroidX source](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/exifinterface/). Reads metadata from user-selected images; image reencoding remains platform-owned code.
- Standard builds target one ABI by default. Optional lite builds exclude the wrapper's Python, QuickJS and FFmpeg native files; the wrapper's Java/Kotlin dependency remains GPL-3.0, and the combined APK license statement still applies. No dynamic native downloader has been added.

No public content service is affiliated with or operated by Xingchen. A service returning an item does not grant a separate content license. The application does not embed login cookies, paid access keys, the reference APK's private cryptographic material, or a proxy for bypassing source authentication. The original reference application's name and assets are not redistributed.
