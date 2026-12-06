# 抽签开发快照 · 验证记录

验证日期：2026-12-06（Asia/Shanghai）。此记录只对应 v0.3.0-preview 发布后的抽签开发改动，独立于 [0.3.0-preview 发布验证](VERIFICATION.md)。没有更新既有 tag 或 GitHub Release 附件。

## 实际执行结果

在手机 ARM64 Ubuntu/proot、JDK 21 环境执行：

```sh
./scripts/build-local.sh -Pandroid.builder.sdkDownload=false \
  :app:testDebugUnitTest :app:assemblePreview :app:lintPreview
```

结果为 **BUILD SUCCESSFUL in 3m 33s**，退出码 0。81 项任务：21 项执行、1 项来自缓存、59 项 up-to-date；实际执行 debug/preview Kotlin 编译、单元测试、R8 优化及完整 preview Lint。

| 检查 | 实际结果 |
| --- | --- |
| 原有工具算法 | 58 项通过 |
| 扩展工具算法 | 53 项通过 |
| 媒体布局 | 13 项通过 |
| 便签备份 | 8 项通过 |
| 新增抽签逻辑与格式 | 10 项通过 |
| 单元测试合计 | **142 项；失败 0、错误 0、跳过 0** |
| 完整 preview Lint | **0 errors、16 warnings** |
| 优化 APK | R8/资源裁剪构建成功；2,720,046 字节、1 个 DEX |
| APK ZIP | CRC 完整性校验通过 |
| APK 签名 | 官方 apksigner 验证成功；v2=true |
| 改动源码 | 8 个直接相关源码/测试文件已记录 SHA-256，修改时间均不晚于 APK |

抽签 10 项测试覆盖：逐行去空白、忽略空行、重复名称和数量/长度/控制字符限制、Unicode 和历史往返、格式/版本/字段类型拒绝、重复记录编号和无效时间拒绝、随机索引的边界、Long 最大值/溢出/小数/非数字类型，以及新增历史保留最近 100 条。

新增 2 项 `UseKtx` 警告来自抽签存储的显式 SQLite 事务；其余 14 项与发布版报告同类。没有添加 Lint 抑制、baseline 或跳过检查。编译仍提示原有自动镜像图标和 Slider API 弃用。

## 代码审查修正

- 本机加载仅初始化尚未创建的草稿；Android 恢复状态中的未保存候选名单不再被重新读取覆盖。
- 清空历史保留保存的候选名单和当前编辑草稿；仅保存名单/抽签成功后规范化编辑内容。
- 名单和新结果在 SQLite 单个事务中提交，事务结束后才返回成功并发布变更事件。页面持续观察提交事件，旧页面取消后仍完成的事务会触发新页面重新读取。
- 初始读取失败保留现有数据并提供重试；用户可以在二次确认后仅重置抽签记录，重置不先解码损坏数据。
- 恢复的清空确认框受读取完成和忙碌状态门控；候选名称和时间改为上下排列，操作按钮使用完整宽度。抽签成功收起键盘并滚动到结果卡。
- 时间字段只接受非负 Int/Long JSON 整数，避免 Android JSON 浮点转换在 Long 边界饱和。候选项校验拒绝 Unicode 段落换行；超长粘贴明确提示拒绝本次输入，不静默截断。

这些为源码审查和构建结果，不能替代 Android 运行时验证。

## APK 与发布边界

本轮 APK 是内部开发构建，工程版本设置仍为 `0.3.0-preview / versionCode 3`；它与已经发布的同版本附件内容不同，未替换发布附件，也未作为新版发布。

本轮 APK SHA-256：

```text
b954de90ee53f24dd650e002e15aaf5eee135211c1e0c78ef864e3bac1bb18f2
```

签名证书 SHA-256 与既有预览证书相同：

```text
909322de5c1e3f85546cd1ef8db4cee4cb72fc7b19612554b7a349e481f066a9
```

## 尚未实际执行

未安装/启动本轮 APK。没有 SQLite 磁盘写入、空间耗尽故障注入、Compose 界面、旋转/进程重建、大字体或 GPU 的运行证据；JVM 测试使用的 org.json 与 Android 自带实现不同。

设备验收仍需覆盖：

1. 保存名单并退出/重启，抽签后立刻旋转或返回重进，确认名单和历史刷新。
2. 编辑未保存名单后旋转/重进，以及清空历史，确认草稿仍保留。
3. 模拟存储写入失败，确认不显示新结果或成功提示、草稿可继续编辑。
4. 损坏或不支持版本数据的重试、取消重置、确认重置与重新保存。
5. 320dp 窄屏、200% 字体、长候选名称/本地化日期及屏幕阅读器。

## 独立证据

- [结果统计和构建摘要](verification-draw-lots/summary.json)
- [抽签 10 项 JUnit 报告](verification-draw-lots/TEST-app.xingchen.toolbox.features.DrawLotsCodecTest.xml)
- [原有 58 项 JUnit 报告](verification-draw-lots/TEST-app.xingchen.toolbox.tools.ToolEngineTest.xml)
- [扩展 53 项 JUnit 报告](verification-draw-lots/TEST-app.xingchen.toolbox.tools.ExtendedToolEngineTest.xml)
- [媒体 13 项 JUnit 报告](verification-draw-lots/TEST-app.xingchen.toolbox.tools.MediaLayoutTest.xml)
- [便签 8 项 JUnit 报告](verification-draw-lots/TEST-app.xingchen.toolbox.features.NotebookCodecTest.xml)
- [完整 Lint 文本](verification-draw-lots/lint-results-preview.txt)
- [完整 Lint XML](verification-draw-lots/lint-results-preview.xml)
- [APK 元数据](verification-draw-lots/apk-badging.txt)
- [APK 签名](verification-draw-lots/apk-signature.txt)
- [相关改动源码 SHA-256](verification-draw-lots/changed-source-sha256.txt)

构建摘要来自实际后台任务结束结果；未将摘要伪称为完整 Gradle 日志。源码哈希为构建后记录，未声称进行过全工程预先冻结。
