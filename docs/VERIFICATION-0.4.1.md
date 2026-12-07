# 星辰 0.4.1-preview 验证记录

最终构建于 2026-12-07 完成（北京时间）。变更包括视频引擎错误处理、阅读/影视/音频来源管理、JPEG/PNG/WebP 图片压缩转换、逐行文本比较和本机脱敏故障报告。详见 [更新记录](CHANGELOG-0.4.1.md)。

## 构建与测试

在 Android 手机上的 ARM64 Ubuntu/proot 环境使用 JDK 21 执行：

```sh
./scripts/build-local.sh :app:testDebugUnitTest :app:assemblePreview :app:lintPreview
```

构建耗时 7 分 58 秒，81 项任务中 72 项执行、9 项命中缓存。Preview 启用 R8 和资源裁剪。

| 检查 | 实际结果 |
| --- | --- |
| Debug 单测 | 398 项通过，0 失败、0 错误、0 跳过 |
| 完整 Preview Lint | 0 错误、32 警告、1 条提示 |
| APK ZIP 完整性 | 全部条目通过 CRC 校验 |
| APK 签名 | Android Debug 预览证书，APK v2 验签通过 |
| 原生库 | APK 含两个 ABI 的 10 个 ELF 文件和 4 个运行时 ZIP 容器。顶层 ELF 的 PT_LOAD 均为 16 KiB 对齐 |
| 包名和版本 | `app.xingchen.toolbox` · `0.4.1-preview` · versionCode 5 |
| 系统和 ABI | 最低 Android 13 / API 33，target API 37 · arm64-v8a、x86_64 |
| APK 大小 | 112,789,446 字节 |

故障报告测试组共 12 项，耗时 0.174 秒。新增回归覆盖长诊断文本及 Unicode 邮箱脱敏。

APK SHA-256：

```text
044a140650475707a20af0f17526e10fe7e35734e1983f5f0636a17b25470f7c
```

签名证书 SHA-256：

```text
909322de5c1e3f85546cd1ef8db4cee4cb72fc7b19612554b7a349e481f066a9
```

证书与 0.4.0 Preview 一致。APK 采用安装时解压原生库的配置。此环境无法运行 SDK 自带的 x86_64 `zipalign`，ELF 对齐和未压缩 ZIP 条目的 4 字节对齐均已独立检查。记录了 116 个源码、资源、测试和配置文件的哈希，文件时间均早于或等于 APK 生成时间。

[完整构建日志](verification-0.4.1/build-final.txt) · [构建输入](verification-0.4.1/source-sha256.json) · [测试汇总](verification-0.4.1/test-summary.json) · [Lint XML](verification-0.4.1/lint-results-preview.xml) · [APK 元数据](verification-0.4.1/apk-badging.txt) · [签名](verification-0.4.1/apk-signature.txt) · [ELF 检查](verification-0.4.1/zipalign.txt) · [清理记录](verification-0.4.1/cleanup.txt)

## 来源联网验证

- 中文维基文库搜索返回《紅樓夢》。2026-12-07 复测页面 7683 的解析接口成功，返回 28,132 字符的 HTML。另取《紅樓夢/第001回》（页面 9911），返回 17,921 字符，包含「甄士隱」和「賈雨村」等章节正文。
- 非凡 MacCMS 中文搜索返回 19 项，样本经主、子 HLS 清单读到 HTTP 206 MPEG-TS 分片。
- SoundHelix 样本和 NASA 官方 RSS 节目的 MP3 均取得 HTTP 206 音频头。

请求细节和失败候选见 [来源联网记录](SOURCES-NETWORK-0.4.1.md)。

## 设备验证与已知限制

手机操控工具报告上一任务中断，读取屏幕未执行。DSH 本机诊断显示无障碍服务当时未连接。此版本的覆盖安装、旧数据保留、视频原生引擎启动、播放和下载、SAF 导出、故障报告弹窗及 Compose 视觉仍待真机验证。当前证据覆盖 JVM、APK 静态检查和公开网络请求。

系统退出历史导入使用最近致命报告文件修改时间加 5 秒来保留 Java 崩溃栈。相邻的系统退出可能因此漏记。
