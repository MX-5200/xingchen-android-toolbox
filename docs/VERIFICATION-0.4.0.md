# 星辰 0.4.0-preview · 验证记录

验证日期：2026-12-06（Asia/Shanghai）。本记录对应 **0.4.0-preview / versionCode 4** 的最终优化 APK；没有沿用 0.3.0 的构建或设备结果证明本版功能通过。

## 最终构建

在 Android 手机上的 ARM64 Ubuntu/proot、JDK 21 环境执行：

```sh
./scripts/build-local.sh :app:testDebugUnitTest :app:assemblePreview :app:lintPreview
```

最终结果为 **BUILD SUCCESSFUL in 5m 37s**，81 项任务中 19 项执行、62 项 up-to-date。R8 与资源裁剪已启用。完整 `lintPreview` 已执行，不是仅 vital 检查；没有新增 baseline、Lint 抑制或跳过规则。

| 检查 | 实际结果 |
| --- | --- |
| 单元测试 | **328 项；失败 0、错误 0、跳过 0** |
| Android Preview Lint | **0 errors、28 warnings、1 hint** |
| Kotlin Debug / Preview | 编译成功 |
| 优化 APK | 构建成功，1 个 DEX |
| ZIP 完整性 | 全部条目 CRC 校验通过 |
| 签名 | apksigner 验证成功，APK v2 签名有效 |
| 冻结构建输入 | **104 个源码、测试、资源和配置输入哈希一致，均不晚于最终 APK** |
| 内置运行资源 | Python、FFmpeg、ffprobe、QuickJS 和两种 ABI 均已打包 |
| 顶层 ELF 对齐 | 顶层原生 ELF 的 PT_LOAD 均至少 16 KiB 对齐；不是设备启动结果 |
| 许可 | APK 内含 Backdrop、GPL-3.0、jsoup 与综合 NOTICE，并有应用内展示入口 |

Lint 警告包括 2 项依赖更新提示、21 项 KTX 风格建议、资源目录版本限定、设备显示配置读取、播放器参数顺序、MediaSessionService 导出和 Context 单例静态引用各 1 项；另有 1 条 Long 状态装箱提示。MediaSessionService 的公开服务用于媒体会话连接；本机内容存储单例由 applicationContext 构造。没有把这些警告或静态审查写成系统媒体集成已经验收通过。

## 测试组成与修复证据

| 测试模块 | 项数 |
| --- | ---: |
| 原有工具算法 | 58 |
| 扩展工具算法 | 53 |
| 媒体布局 | 13 |
| 便签备份 | 8 |
| 抽签 | 10 |
| 打卡 | 37 |
| 课表 | 27 |
| 记账 | 23 |
| 小说/影视/音乐解析与 TXT | 46 |
| 临时邮箱 | 14 |
| 二维码/文件摘要/AAC 规则 | 25 |
| 视频解析 | 8 |
| 下载最终文件规则 | 6 |

上一轮 315 项中，TXT 夹具的“第一回正文”被再次识别为标题。修复保留了原失败用例，按章节编号/单位识别重复候选并保留其文字，再增加无空格标题、中文数字归一化、重复页眉和分卷编号重启等边界回归。

下载回归直接覆盖：只有字幕时拒绝成功、只有封面时拒绝成功、未合并的独立轨和临时片段不能当成最终结果、有主媒体时保留字幕并过滤元信息、图集必须明确按图片下载、音频提取必须有音频输出。生产服务调用同一组规则，并在合并后重新检查单个最终输出不超过 2 GiB。直链取消会断开活动连接。

纯 JVM 测试没有运行 Android UI、媒体解码器、Keystore、SQLite 实际事务、SAF、原生 Python 或 FFmpeg 进程，因此不代表设备端的完整流程已经通过。

## APK 元数据

| 项目 | 实际结果 |
| --- | --- |
| 应用名 / 包名 | 星辰 / `app.xingchen.toolbox` |
| versionName / versionCode | `0.4.0-preview` / `4` |
| 最低系统 / target SDK | Android 13 / API 33；target API 37 |
| APK 大小 | **112,661,754 字节，约 112.7 MB / 107.4 MiB** |
| ABI | **arm64-v8a、x86_64** |
| 构建 | preview，R8 与资源裁剪开启，debuggable 默认 false |
| 签名 | Android Debug 预览证书，RSA 2048 位；APK v2 有效 |
| 网络与服务权限 | INTERNET、ACCESS_NETWORK_STATE、FOREGROUND_SERVICE、MEDIA_PLAYBACK、DATA_SYNC、POST_NOTIFICATIONS、WAKE_LOCK |
| 其他权限 | AndroidX 自定义 signature 级动态接收器权限；不申请全盘存储、相机、定位或通讯录 |
| 分享与备份 | FileProvider 不导出，按用户操作临时授予 URI 读取；allowBackup=false 并排除云备份/迁移 |

APK SHA-256：

```text
240b35693215d98a51f7010ce46c4bb64009637ab70ca635f6d262700cebbfa8
```

签名证书 SHA-256（公开指纹）：

```text
909322de5c1e3f85546cd1ef8db4cee4cb72fc7b19612554b7a349e481f066a9
```

证书与 0.1.0/0.2.0/0.3.0 的本机预览一致，versionCode 升到 4，具备签名和版本层面的覆盖安装条件；**尚未实际覆盖安装验证迁移**。预览证书不是正式发布密钥，源码包不包含私钥。依赖内嵌 Python/FFmpeg，安装包比 0.3.0 明显增大。

## 真实联网证据

- 小说：QQ 搜索、详情、完整目录和公开首章；Gutenberg 检索、详情与 UTF-8 TXT，均取得原站真实内容。未归档整本小说正文。
- 影视：360 与豪华来源均取得 JSON、HLS 清单和 1024 字节的实际分片 Range 206。清单含 EXT-X-KEY；仅据此不能判定 DRM，本轮没有执行解密或 Android 解码。
- 音乐：网易、酷我均取得原站音频地址及 1024 字节的实际音频 Range 206，媒体类型为 audio/mpeg，内容不是 HTML。网易另有曲目级 404/url=null 的真实失败样例。
- 临时邮箱：Temp-mail.io 的域名、随机/定制生成和空收件箱返回成功；云梦首页、两个单邮箱读取模式、动态批量 session 添加与空收件箱均成功。记录已脱敏，不保存测试邮箱、token、Cookie 或 session。
- 视频下载样例：Google 公开 MP4 返回 403，另一公开 MP4 请求失败；没有把这些失败样例记成下载通过。

详见 [内容来源](CONTENT-SOURCES.md)、[脱敏媒体传输 JSON](CONTENT-NETWORK-2026-12-06.json)、[邮箱协议与实测](MAIL-SOURCES.md)。API/分片可取得只证明对应网络层，不证明 Android 实际播放与保存。

## 尚未完成的设备验收

本轮尝试读取可启动应用时，手机工具返回：“上次手机任务中断或未能保存结束状态……本次未执行，请先在手机操控页核对中断提示”。本轮没有重放先前安装动作，也没有改用其他通道绕过该状态。**未安装/启动本版 APK，没有真机画面、解码播放、原生引擎启动或下载成功截图。**

待用户处理手机操控中断状态后，在 Android 13+ 设备检查：

1. 覆盖安装、首次启动与离线基础页；旧收藏、主题、透明度及数据库保留。
2. 窄屏、大字体、旋转、深浅色、玻璃开关、底栏按压/拖动；GPU 光学、跟手高光和手势导航避让。
3. yt-dlp/QuickJS/Python/FFmpeg 首次初始化、真实公开视频解析、画质/分轨合并、预览、前后台下载、取消、2 GiB 拒绝、另存/分享及下载结果再次打开。
4. 两家影视来源选集与全屏；两家音乐来源实际解码、后台控制、焦点切换/耳机拔出、失败重试与停止待处理请求。
5. 小说目录/正文、TXT 导入、书架和续读；缓存与进程重建。
6. 真实投递邮件后的刷新、详情、验证码候选；前后台监控、Keystore 失败处理、历史恢复。**本轮没有真实投递测试邮件。**
7. 二维码图片识别/扫码、真实 SAF 大文件摘要、AAC 多轨视频封装/试听/另存，以及无权限、损坏文件、空间不足与取消。

目前实现范围、未实现子模式及外部来源限制见 [产品范围](PRODUCT.md)、[更新记录](CHANGELOG-0.4.0.md)。

## 原始证据与重建

- [最终完整构建日志](verification-0.4.0/build-final.txt)
- [测试、Lint、APK 和 ELF 统计](verification-0.4.0/apk-and-tests.json)
- [APK 元数据](verification-0.4.0/apk-badging.txt) / [最终 Manifest](verification-0.4.0/apk-manifest.txt)
- [APK 签名](verification-0.4.0/apk-signature.txt) / [APK SHA-256](verification-0.4.0/apk-sha256.txt)
- [Lint 文本](verification-0.4.0/lint-results-preview.txt) / [Lint XML](verification-0.4.0/lint-results-preview.xml)
- [冻结构建输入](verification-0.4.0/source-sha256.json) / [最终一致性](verification-0.4.0/source-consistency.txt)

证据目录同时包含上表 13 组测试的原始 JUnit XML。源码交付包包含应用源码、资源、固定依赖、Gradle wrapper、构建脚本、来源/许可及验证证据；不包含 SDK、构建缓存、Git 元数据、签名私钥、邮箱凭据或原 APK 的私有研究材料。
