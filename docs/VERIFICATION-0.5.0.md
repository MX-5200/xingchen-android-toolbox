# 星辰 0.5.0-preview 验证记录（制作中）

本记录区分构建与设备验收。目标尚未完成，不将当前缓存 APK 作为最终交付。

## 2026-12-10 构建检查

在 ARM64 Ubuntu/proot、JDK 21 环境执行：

```sh
./scripts/build-local.sh :app:testDebugUnitTest :app:assemblePreview :app:lintPreview
python3 scripts/verify-preview.py
```

该次最终候选构建成功，耗时 9 分 22 秒，81 个任务中 11 执行、70 项无需更新。527 项 JVM 测试通过，失败/错误/跳过均为 0。Preview Lint 为 0 错误、49 警告、3 提示。APK v2 签名、预览证书、包名、版本号、两个 ABI、原生 ELF 对齐与 ZIP CRC 检查通过。

该次 APK 大小为 131,132,290 字节，SHA-256 为 `e24a1330a3777286279ec770c0a96f1ac3987badefbd863aaf7b9f3f75d24173`。静态内容包括 12 个 ELF 与 4 个运行时 ZIP 容器，包含 OCR pipeline 原生库；源码/配置/测试哈希记录 148 项。原始记录在 [verification-0.5.0](verification-0.5.0/)。R8 使用 PDFBox 可选 JPEG2000 codec 的最小 `-dontwarn` 规则，未把该可选 codec 宣称为已打包能力。

**构建和静态验收已完成，但设备验收仍未完成。** PDF 和批量图片的 JVM/编译边界已回归；视频引擎真实加载、公开站点解析/下载、FFmpeg 合并及 UI/SAF/OCR/PDF 的设备行为仍需用户恢复设备操作后复测。

## 视频引擎证据

- 0.4.1 留档证明其 APK 已含 Python/FFmpeg/QuickJS、两种 ABI、安装时解压原生库配置及优化构建，不能证明安装后的文件或进程正常。
- 先前 Debug 诊断包在手机成功启动 Python/yt-dlp `--version`；优化包身份未被确认，没有公开站点解析、下载或分轨合并成功的已验收证据。
- 0.4.1 的泛化组件加载提示不能唯一确定缺失原生库、R8、Jackson 或 Commons 的具体根因。当前按初始化、自检、解析、FFmpeg 和下载阶段保存脱敏异常类型及原因链，等待获准恢复设备操作后复测。
- 当前轮遵守用户休息期间禁止手机操控、安装、通知和交互的限制，没有通过其他通道执行设备动作。

## 待完成的验收

1. 完成 PDF/批量图片运行时边界修复，重新回归、Lint、优化构建和验签。
2. 核对 APK 与最终源码哈希，整理交付文件并推送已授权的现有 GitHub 仓库；不创建 GitHub Release。
3. 用户恢复设备操作后验证优化包身份、引擎启动、公开站点解析、真实下载、FFmpeg 合并与输出另存。
4. 三套 UI 的窄屏/大字/明暗/动画，以及 OCR、PDF、图片、SAF ZIP/改名、本地影音、计时通知的真实 Android 行为仍需设备验收。JVM 和静态 APK 检查不替代这些结果。
