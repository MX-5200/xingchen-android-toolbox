# 打卡、课表、记账与首页导航 · 验证记录

验证日期：2026-12-06（Asia/Shanghai）。对应 v0.3.0-preview 之后的工作区改动，独立于[发布验证](VERIFICATION.md)与[抽签验证](VERIFICATION-DRAW-LOTS.md)。没有更新既有 tag 或 GitHub Release 附件。

## 实际执行结果

```sh
./scripts/build-local.sh -Pandroid.builder.sdkDownload=false \
  :app:testDebugUnitTest :app:assemblePreview :app:lintPreview
```

**BUILD SUCCESSFUL in 3m 26s**，退出码 0；81 项任务中 19 项执行、62 项 up-to-date，包含 debug/preview Kotlin 编译、单元测试、R8 优化与完整 preview Lint。

| 检查 | 实际结果 |
| --- | --- |
| 算法工具 | 58 项通过 |
| 扩展工具 | 53 项通过 |
| 媒体布局 | 13 项通过 |
| 便签备份 | 8 项通过 |
| 抽签 | 10 项通过 |
| 打卡 | 37 项通过 |
| 课表 | 27 项通过 |
| 记账 | 23 项通过 |
| 合计 | **229 项；失败 0、错误 0、跳过 0** |
| 完整 preview Lint | **0 errors、16 warnings、0 hints** |
| 优化 APK | 2,834,734 字节；R8/资源裁剪成功 |
| APK 签名 | apksigner 验证成功，v2=true，证书与既有预览证书一致 |

16 项警告仍是既有的 KTX 建议、依赖新版本提示、弃用图标/Slider 与 `mipmap-anydpi-v26` 目录提示；本轮修正了窗口宽度读取和两个自动装箱提示，未添加抑制或 baseline。

本轮 APK SHA-256：

```text
640ee82f0a13858ec9488534271542fdcecfec2a8e6c4851c234b8372e80e106
```

## 新增内容

- 打卡：项目创建、改名、删除；按日期打卡与补签、撤销；历史选择、连续/最长连续/累计天数；SQLite 事务保存，恢复状态保留草稿，读取失败可重试或确认重置。
- 课表：学期首周（周一）校验；按周次与星期查看；单双周、起止周次；`24:00` 结束时间；时间重叠提示但允许保存；150 条上限与 128 KiB 编码上限。
- 记账：金额以分为单位的精确整数运算，拒绝符号、指数、三位以上小数与溢出；按月查看收入/支出/结余与分类汇总；编辑、删除、搜索与类型筛选。
- 首页：最近使用前置；“日常记录”和“图片与文档”分组；全部/图片/办公/本机分类直达；窗口窄于 380dp 或字体缩放超过 1.3 倍时切换单列，说明文字允许换行。
- 通用存储：`TransactionalStateStore` 在 SQLite 事务提交后才发版本事件，旋转或页面取消后的重新读取仍能拿到新数据。

## 尚未实际执行

未安装或启动本轮 APK。没有 SQLite 写入、磁盘写失败注入、Compose 交互、旋转/进程重建、大字体或 GPU 的设备证据；JVM 测试使用 org.json，与 Android 内置实现存在差异。

设备验收仍需覆盖：打卡补签与撤销、课表单双周与跨年周次、记账金额边界与月份切换、首页窄屏/大字体单列布局、三个工具在进程重建后的草稿保留。

## 独立证据

- [结果统计](verification-daily-tools/summary.json)
- [验证时源码哈希](verification-daily-tools/source-sha256-at-verification.txt)（构建后记录；75 个源码/测试/构建脚本文件的修改时间均不晚于 APK）
- [打卡 37 项](verification-daily-tools/TEST-app.xingchen.toolbox.features.HabitCodecTest.xml)
- [课表 27 项](verification-daily-tools/TEST-app.xingchen.toolbox.features.TimetableCodecTest.xml)
- [记账 23 项](verification-daily-tools/TEST-app.xingchen.toolbox.features.LedgerCodecTest.xml)
- [抽签 10 项](verification-daily-tools/TEST-app.xingchen.toolbox.features.DrawLotsCodecTest.xml)
- [便签 8 项](verification-daily-tools/TEST-app.xingchen.toolbox.features.NotebookCodecTest.xml)
- [算法 58 项](verification-daily-tools/TEST-app.xingchen.toolbox.tools.ToolEngineTest.xml)
- [扩展 53 项](verification-daily-tools/TEST-app.xingchen.toolbox.tools.ExtendedToolEngineTest.xml)
- [媒体 13 项](verification-daily-tools/TEST-app.xingchen.toolbox.tools.MediaLayoutTest.xml)
- [完整 Lint 文本](verification-daily-tools/lint-results-preview.txt)
- [APK 签名](verification-daily-tools/apk-signature.txt)
