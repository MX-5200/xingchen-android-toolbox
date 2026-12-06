# 星辰 0.3.0-preview · 验证记录

验证日期：2026-12-06（Asia/Shanghai）。此记录只对应本轮重新构建并验签的 **0.3.0-preview / versionCode 3**。前版构建结果不能用于证明本轮新增原生流程或恢复的完整玻璃效果。

## 实际构建与测试

在手机 ARM64 Ubuntu/proot、JDK 21 环境，冻结源码后执行：

```sh
./scripts/build-local.sh -Pandroid.builder.sdkDownload=false \
  :app:testDebugUnitTest :app:assemblePreview :app:lintPreview
```

结果：**BUILD SUCCESSFUL in 3m 14s**。81 项任务，35 项执行、5 项来自缓存、41 项 up-to-date。完整 preview Lint 已执行，不是只运行 fatal/vital 子集。没有新增 Lint 抑制、baseline 或跳过规则。

| 检查 | 本次实际结果 |
| --- | --- |
| 原有工具算法 | 58 项通过 |
| 扩展工具算法 | 53 项通过 |
| 新增媒体布局 | 13 项通过 |
| 新增便签备份 | 8 项通过 |
| 单元测试合计 | **132 项；失败 0、错误 0、跳过 0** |
| Android preview Lint | **0 errors、14 warnings** |
| debug 与 preview Kotlin | 编译成功 |
| 优化 APK | R8 与资源裁剪开启，构建成功 |
| APK ZIP 完整性 | CRC 校验通过，1 个 DEX |
| APK 签名 | 官方 apksigner 验证成功，v2 = true |
| 源码一致性 | 64 个源码/测试/资源/构建输入的冻结哈希全部一致，修改时间均不晚于最终 APK |

媒体布局测试覆盖：不放大小图、边长与 1200 万像素预算、极端长宽比/整数尺寸、拼图横截面统一与最终间距、超限拒绝，以及 3×3 分区无重叠、无遗漏边缘像素。

便签测试覆盖：Unicode/状态往返、重新分配 ID、整份备份先校验、版本/类型/布尔值/日期拒绝、单条与总 UTF-8 容量、空备份，以及接近存储上限的控制字符转义备份仍能重新导入。数据库事务、系统文件提供器和 Compose 页面没有由这些 JVM 测试实际运行。

14 项 Lint 警告是：2 项依赖更新提示、1 项多余资源目录版本限定、10 项 KTX 风格建议、1 项设备信息页的 `LocalContextResourcesRead` 提示。最后一项表示系统显示配置变化后设备信息快照可能不自动更新；页面提供“刷新读数”，本轮未将它描述为零警告或配置变化全自动验证。编译另有 LocalLifecycleOwner/Slider/自动镜像图标弃用及多余非空断言提示。没有为这些提示扩大此次依赖升级范围。

之前一轮检查在 `BidirectionalTextDetector` 的 Kotlin PSI 源码遍历中长时间占用 CPU，期间源码又有后续修复；已停止旧任务。冻结后的上述完整命令成功结束，未据旧任务的中间报告宣称通过。

## APK 元数据和签名

| 项目 | 实际结果 |
| --- | --- |
| 应用名 / 包名 | 星辰 / `app.xingchen.toolbox` |
| versionName / versionCode | `0.3.0-preview` / `3` |
| 最低系统 / target SDK | Android 13 / API 33；target API 37 |
| APK 大小 | **2,687,278 字节，约 2.69 MB / 2.56 MiB** |
| ABI | arm64-v8a、armeabi-v7a、x86、x86_64 |
| 构建 | preview，R8/资源裁剪开启 |
| debuggable | 最终 Manifest 未启用，采用默认 false |
| 签名 | Android Debug 预览证书，RSA 2048 位；v2 验签通过 |
| 权限 | 只有 AndroidX 的应用自定义 signature 级动态接收器权限；无互联网、存储、相机、定位、通讯录等申请 |
| 文件分享 | FileProvider 不导出；只允许用户触发的临时 URI 读取授权 |
| 自动备份 | allowBackup=false，并配置云备份/设备迁移排除规则 |

APK SHA-256：

```text
da54cac0d43329cf028ed418bfbd495ab82d814b264b403b62b1a0f2d8b2205a
```

签名证书 SHA-256（公开指纹，不是私钥）：

```text
909322de5c1e3f85546cd1ef8db4cee4cb72fc7b19612554b7a349e481f066a9
```

证书与已有 0.1.0/0.2.0 本机预览记录一致，versionCode 升到 3，具备覆盖升级条件；本轮没有实际执行覆盖安装，不能由此声称迁移通过。预览证书不是正式发布密钥。源码包不含私钥；别的环境重新生成的 debug/preview 证书不保证可覆盖安装。

## 实现审查结论与边界

- 底栏恢复官方隐藏内容捕获行、CombinedBackdrop、主透镜、按压内容放大、78/56 镜片缩放、速度形变、弹性拖动、动态色散、高光和阴影。按钮、开关、滑杆保留官方跟手和变形光学。宿主留出膨胀空间，默认使用完整动态。
- 修正取消手势、最新回调/宽度/RTL、同步拖动目标和释放任务；底栏高光通过最新的偏移状态对象读取布局变化。透明度实时改变表面着色，结束后持久保存；减少动态效果由用户主动开启。
- 十二个新增原生工具具有专用页面、实际数据和平台实现。媒体使用系统文件选择、后台处理、生成结果、系统保存及分享；PDF 是逐页栅格化阅读/PNG 导出，不是完整编辑器或 OCR。
- 便签/待办使用 SQLite；写入失败保留编辑草稿。初次读库失败可重试，未读全前禁止生成空备份。导出使用独立快照与单任务门控，待保存描述可由 Android 恢复状态保留。导入先全量校验、事务提交并保留旧记录。
- 文件名称查询移到 IO dispatcher；媒体保存使用当前 Job，取消按钮能取消实际保存协程；秒表只在 STARTED 生命周期刷新界面，后台按单调时钟差继续计时；传感器离开可见页面时解除注册。
- 换边时同时转换双方和全部比分历史的方向，随后撤销仍对应同一队名。

这些是源码路径与构建检查结论。源码审查不能替代用户操作或 GPU 实测。工具的确切能力与容量边界见 [README](../README.md) 和 [当前产品范围](PRODUCT.md)。

## 尚未完成的真机验收

**本轮没有安装/启动新 APK，没有真机截图、GPU、帧率、功耗或完整界面回归结果。** 之前 Android shell 安装通道处于 disabled，未把旧版页面当作新版证据，也未换通道重放安装。

仍需在实际 Android 13+ 设备检查：

1. 从现有预览覆盖安装、启动，收藏/主题/透明度是否保留；四个入口、搜索、返回与收藏行为。
2. 浅/深色、玻璃开关、完整动态/减少动态、大字体、旋转、分屏、RTL 下的真实折射、色散、镜片边缘与手势导航避让。
3. 快速点击、按压、连续拖动、中途取消和尺寸变化时，底栏/滑杆跟手高光及最终状态是否正确，是否越界或残留。
4. EXIF 旋转、透明 PNG、损坏/超大/极端比例图片、拼图顺序、9PNG ZIP 和输出 PDF 在外部应用可打开。
5. 损坏/加密/长页数 PDF、逐页预览和页码，图片转 PDF 总内存、长任务取消及缓存清理。
6. 系统选文件/另存/分享的接收应用，选择器前后旋转/进程重建，写入失败、授权过期和取消提示。取消或写入失败可能在用户目标位置留下不完整文件；本版不自动删除用户选定的目标文件。
7. SQLite 首次读库、保存失败时草稿保留、导入整批失败、备份恢复、进程重建；秒表前后台补时、计分换边/撤销、水平仪方向/校零/无硬件。

## 原始证据

- [完整最终构建日志](verification-0.3.0/build-final.txt)
- [原有 58 项测试](verification-0.3.0/TEST-app.xingchen.toolbox.tools.ToolEngineTest.xml)
- [扩展 53 项测试](verification-0.3.0/TEST-app.xingchen.toolbox.tools.ExtendedToolEngineTest.xml)
- [媒体布局 13 项测试](verification-0.3.0/TEST-app.xingchen.toolbox.tools.MediaLayoutTest.xml)
- [便签备份 8 项测试](verification-0.3.0/TEST-app.xingchen.toolbox.features.NotebookCodecTest.xml)
- [Lint preview 文本报告](verification-0.3.0/lint-results-preview.txt)
- [Lint preview XML](verification-0.3.0/lint-results-preview.xml)
- [APK 元数据](verification-0.3.0/apk-badging.txt)
- [APK 最终 Manifest](verification-0.3.0/apk-manifest.txt)
- [APK 签名](verification-0.3.0/apk-signature.txt)
- [APK SHA-256](verification-0.3.0/apk-sha256.txt)
- [APK 与测试统计](verification-0.3.0/apk-and-tests.json)
- [冻结构建输入哈希](verification-0.3.0/source-sha256.txt)
- [最终源码一致性检查](verification-0.3.0/source-consistency.txt)

源码包包含以上证据、工程、构建说明和第三方许可，不包含 SDK、构建缓存、Git 元数据、签名私钥或原 APK 的私有研究材料。

## GitHub 发布核验

2026-12-06 通过无需登录的 GitHub API 核验：[公开源码仓库](https://github.com/MX-5200/xingchen-android-toolbox)已发布 [v0.3.0-preview](https://github.com/MX-5200/xingchen-android-toolbox/releases/tag/v0.3.0-preview)，状态 `draft=false`、`prerelease=true`。附件均为 `uploaded`：

- `xingchen-0.3.0-preview.apk`：2,687,278 字节；API 返回的 SHA-256 与本记录上方 APK SHA-256 一致。
- `xingchen-0.3.0-source.zip`：231,926 字节，包含本版验证证据。
- `SHA256SUMS`：185 字节，记录 APK 与源码 ZIP 校验和。

此处核验依据为 [Release API](https://api.github.com/repos/MX-5200/xingchen-android-toolbox/releases/tags/v0.3.0-preview)。当前工作区新增抽签等后续改动尚未进入该 tag 或 Release，不沿用旧版构建结果证明新增功能通过。发布后的实际构建与 142 项测试结果见[抽签开发验证](VERIFICATION-DRAW-LOTS.md)。
