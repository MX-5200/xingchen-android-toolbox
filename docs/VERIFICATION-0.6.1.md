# 0.6.1-preview 构建与验证记录

验证日期：2026-12-12（Asia/Shanghai）。此记录对应本地 arm64-v8a 预览构建；签名为本机 Android Debug 预览证书，不是面向正式商店发布的签名。构建没有安装或操控手机。

## 构建结果

| 项目 | 标准版 | 精简版 |
|---|---:|---:|
| 变体 / ABI | `0.6.1-preview` / arm64-v8a | `0.6.1-preview-lite` / arm64-v8a |
| versionCode | 8 | 8 |
| 最低 Android | 13 / API 33 | 13 / API 33 |
| 结果 | BUILD SUCCESSFUL | BUILD SUCCESSFUL |
| 单元测试 | 585 通过；0 失败、0 错误、0 跳过 | 585 通过；0 失败、0 错误、0 跳过 |
| Lint | 0 错误、56 警告、3 提示 | 0 错误、56 警告、3 提示 |
| APK 字节数 | 73,980,420 | 20,165,234 |
| SHA-256 | `6125dc8f56ec7c68b8fe2307de57af6ab660fe6eb0b866d0c9487313940316c6` | `f4b92aa85bd3d92b4b7077b348c572a21890bb01282f40c372ded16d9392ebd4` |
| v2 签名 | 通过 | 通过 |

相对 0.5.0 双 ABI APK（131,132,290 字节），标准版减少 43.58%，精简版减少 84.62%；精简版比标准版小 72.74%。数值是十进制字节计量，不等同于系统安装后占用。精简版保留 OCR native 文件、移除 Python / FFmpeg 相关运行时。两个变体记录各有 172 项源码、配置和测试输入哈希，构建后均未见输入更新。

## 本地交付

- 标准版：[下载 APK](</sdcard/Download/DSH-Go/xingchen-0.6.1-preview-arm64.apk>)
- 精简版：[下载 APK](</sdcard/Download/DSH-Go/xingchen-0.6.1-preview-lite-arm64.apk>)
- 完整机器可读及逐项证据位于 [`verification-0.6.1/standard/`](verification-0.6.1/standard/) 与 [`verification-0.6.1/lite/`](verification-0.6.1/lite/)；其中包括 Gradle 最终日志、测试 suite XML、Lint 报告、签名、manifest、包内容、ABI 与哈希清单。

两份 APK 已重新计算 SHA-256 并核对字节数，与本报告中的值一致。APK v2 签名验证通过；未用 Android 设备尝试安装或覆盖安装。

## 仍待设备验收

未做手机界面、触控、传感器、玻璃渲染、实际来源搜索、正文加载、音乐/影视播放、后台任务或安装升级验证。JVM 单测、Lint、静态包检查和一次公开网络响应均不能替代设备端到端验收。书源审计及声明式导入限制见[Voyage 审计](VOYAGE-BOOK-SOURCES-0.6.1.md)、[书源兼容范围](BOOK-SOURCES-0.6.1.md)。

Voyage 的 780 项原资产是静态数据审计；263 项只是初筛候选。有限导入器逐项直接解析原始 780 项的结果是 0 项接受（520 私有配置、44 登录、115 脚本、85 未支持规则、16 不完整），这只描述本版导入器直接兼容边界，不证明来源网站不可用。没有导入原始规则/凭据或执行原始脚本，也没有将候选数表述为接入数。当前内容源接入与公开验证范围见[来源记录](SOURCES-0.6.0.md)。

## 发布状态

本记录用于本地构建交付。源码提交、推送及 GitHub Release 的完成情况应以仓库回读和 Release 附件 API 验证为准；在完成这些核验之前，不将本版本标记为 GitHub 已发布。
