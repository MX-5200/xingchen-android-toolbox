# 星辰 0.6.0-preview 验证记录

验证日期：2026-12-11（Asia/Shanghai）。本轮完成标准版与精简版的本机构建、全量 JVM 测试、Android Lint、APK 验签、版本/ABI/组件检查及大小对比。遵守不操控手机的要求，未安装 APK、未触发 Android 服务或进行设备 UI 操作，也未创建 GitHub Release。

## 交付包与大小

两个包最低要求 Android 13 / API 33，目标 API 37，ABI 均为 `arm64-v8a`，`versionCode=7`。当前预览证书与此前本机预览包保持一致；这是预览签名，不是正式发行密钥。

|包|版本名|实际字节|十进制 MB|比 0.5.0 双 ABI 包缩小|
|---|---|---:|---:|---:|
|标准版|`0.6.0-preview`|73,935,088|73.94|43.62%|
|精简版|`0.6.0-preview-lite`|20,119,890|20.12|84.66%|

比较基线为 [0.5.0 包记录](<verification-0.5.0/apk-and-tests.json>) 的 131,132,290 字节。精简版比本版标准包再缩小 72.79%。详细计算与 OCR 模型哈希见 [大小对比](<verification-0.6.0/size-comparison.json>)。

标准包保留 Python、QuickJS、FFmpeg/FFprobe；精简包移除相应 6 个原生文件，保留 OCR 和 Compose 路径库。两包的 30 个 OCR 模型文件逐一比对，内容完全一致。标准包顶层原生文件逻辑大小为 62,476,603 字节，精简包为 11,074,496 字节。

APK 下载大小不同于系统安装占用：后者还包含系统解压的原生文件、按需解压的 Python/FFmpeg、优化代码、缓存和个人数据。本轮没有测量设备安装占用，不能将下载包缩小比例直接当作设备储存减少比例。

## 构建、回归与 Lint

本机为 ARM64 Ubuntu/proot，使用工程外 Android SDK/Gradle、JDK 21 与独立 ARM64 aapt2。固定依赖与构建版本见 [构建配置](<../app/build.gradle.kts>)、[项目配置](<../build.gradle.kts>) 和 [构建入口](<../scripts/build-local.sh>)。

```sh
set -o pipefail
./scripts/build-local.sh :app:testDebugUnitTest :app:assemblePreview :app:lintPreview 2>&1 | tee app/build/xingchen-0.6.0-standard-final.log
python3 scripts/verify-preview.py
# 保存标准版 APK；下一次构建共用 Gradle 输出路径
./scripts/build-local.sh -Pxingchen.lite=true :app:testDebugUnitTest :app:assemblePreview :app:lintPreview 2>&1 | tee app/build/xingchen-0.6.0-lite-final.log
python3 scripts/verify-preview.py --lite
```

验收脚本应在每种构建结束、切换配置之前执行；它会分别保存 standard/lite 目录。上方命令展示两种构建和验收入口，并非建议切换后才验标准包。

|检查|标准版|精简版|
|---|---|---|
|Gradle|成功，5 分 4 秒|成功，6 分 27 秒|
|单元测试|31 个测试套件、557 项通过|31 个测试套件、557 项通过|
|失败 / 错误 / 跳过|0 / 0 / 0|0 / 0 / 0|
|Lint|0 错误、56 警告、3 提示|0 错误、56 警告、3 提示|
|APK 输入一致性|168 项源码/配置/测试哈希|与标准版完全一致|

测试覆盖新增多路回退和聚合、父取消/子超时、Kit9 合同、JSON 有界解析、下载规则、古文岛目录与正文、试听主机/收藏 ID、Markdown 输出、屏幕测量和储存清理。储存清理特意回归真实使用的 `xingchen-archives`、`xingchen-batch-image` 目录：24 小时前的遗留任务可清，近期任务保留。

Lint 警告包含既有 Compose 参数/资源读取、KTX 建议和默认仅 ARM64 导致的 ChromeOS ABI 提示。编译还提示旧 Slider/Lifecycle API、manifest 的 `extractNativeLibs` 写法、aapt2 覆盖参数，以及未安装 platform-tools；本次构建不使用 ADB，这些提示未阻断任务。未将警告记为零。

证据：

- 标准版：[测试与 Lint 汇总](<verification-0.6.0/standard/test-summary.json>)、[构建日志](<verification-0.6.0/standard/build-final.txt>)、[包与测试摘要](<verification-0.6.0/standard/apk-and-tests.json>)。
- 精简版：[测试与 Lint 汇总](<verification-0.6.0/lite/test-summary.json>)、[构建日志](<verification-0.6.0/lite/build-final.txt>)、[包与测试摘要](<verification-0.6.0/lite/apk-and-tests.json>)。
- GitHub Actions 已增加精简版测试、构建与独立附件；本轮只验证本机结果，未触发远程 CI。

## APK 检查

- `apksigner verify --verbose --print-certs`：两个 APK 均通过 v2 签名校验，证书 SHA-256 为 `909322de5c1e3f85546cd1ef8db4cee4cb72fc7b19612554b7a349e481f066a9`。
- `aapt dump badging`：应用 ID 均为 `app.xingchen.toolbox`；版本、API 33 最低要求及单一 ARM64 ABI 正确。
- ZIP CRC 全部通过，R8 输出均为单个 `classes.dex`；CommonMark、GPL、jsoup、Backdrop 与 NOTICE 许可资产存在。
- 标准包检查 8 个原生条目，其中 6 个 ELF、2 个 ZIP 运行组件容器；精简包为 2 个 ELF。各顶层 ELF `PT_LOAD` 均满足 16 KiB 对齐。
- 本机 SDK 的 zipalign 为 x86_64，未运行该二进制；脚本独立检查所有未压缩 ZIP 条目的偏移对齐。原生文件使用 ZIP 压缩并设置 `extractNativeLibs=true`。该检查不代替设备加载验证。

证据：[标准版签名](<verification-0.6.0/standard/apk-signature.txt>)、[精简版签名](<verification-0.6.0/lite/apk-signature.txt>)、[标准版组件/对齐](<verification-0.6.0/standard/zipalign.txt>)、[精简版组件/对齐](<verification-0.6.0/lite/zipalign.txt>)。

SHA-256：

```text
8e5f6647ed8d96e752cac1864463cd0525a7a43d5c307e17790c4cd369d0d419  xingchen-0.6.0-preview-arm64.apk
4d80a7eee51cee375a3b8791489af56c4943d541c79c110a76016e2084495cc9  xingchen-0.6.0-preview-lite-arm64.apk
```

## 在线探测与设备验证边界

- Kit9 官方抖音样本实际返回 HTTP 200 / code=200 / `data.video_link`；快手、微博及 B 站样本的失败结果按实记录，未下载示例作品。快手/小红书/微博的本地嵌入 JSON 适配只有合成 fixture 覆盖，未宣称全站可用。见 [解析证据](<VIDEO-PARSERS-0.6.0.md>)。
- 新内容源的搜索/详情协议通过只读 HTTP 探测。古文岛额外用编译后的 JVM 适配器读取保存的真实 HTML，核对《老子》索引、81 章目录和首章 73 字原文；工具目录实际为 87 项，其中 39 个原生流程。见 [样本核验](<verification-0.6.0/public-html-samples.json>) 和 [来源证据](<SOURCES-0.6.0.md>)。
- 古文岛仅筛选公开索引，不是全站搜索；iTunes 仅短试听。番茄、七猫和 QQ 音乐未获得完整可核实的公开协议，未作为已接入来源交付。
- 本轮未验证 Android 安装/覆盖切换、GPU 玻璃效果、传感器、内容播放、前台下载、文件提供器、OCR 实际识别、Python/FFmpeg 启动与转码。这些仍需设备验收；历史视频引擎启动故障根因未被本轮测试证明已消除。

精简版可用本机公开页、Kit9/自配 API、普通 HTTP 单文件下载和系统/Media3 内容播放；需要 Python/FFmpeg 的解析、HLS/DASH 下载、分轨合并和本地影音转码使用标准版。两个包共用应用 ID、版本号和预览证书，可进行覆盖切换；切换行为尚未在设备实测。由旧标准版换到精简版后，可到「我的 → 储存空间」确认移除遗留运行组件，个人书架、导入和下载不属于该清理目录。
