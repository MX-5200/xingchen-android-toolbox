# 0.6.0 视频多后端与下载联动

独立实现参考 Voyage 研究包中 video_parse/short_video_parse/video_analyze/ytdlp_parse 的模式拆分；仅使用目录和公开协议作为范围参考，未复制 APK 私有实现、密钥、Cookie、签名算法或运行提取脚本。研究包明确其字符串/端点目录不能证明接口可用，本实现也不宣称二十余平台全站可用。

## 方式

- 本机公开页：媒体直链、HTML video/audio/og:video/JSON-LD、抖音分享页、B站公开接口；新增快手、小红书、微博的嵌入公开 JSON 字段适配，不执行 JS。
- Kit9：GET `https://apis.kit9.cn/api/aggregate_videos/api.php?link={编码后的分享链接}`。
- 自配 JSON API：工具内单独保存 HTTPS 模板（一次 `{link}` 占位），视频、图集和标题 JSON 点路径可编辑，支持数字数组下标。不支持远程脚本、任意请求头、Cookie 或账号配置。默认字段 data.url/data.images/data.title，服务格式不符时用户可改。
- yt-dlp：仅显式选择或标准版回退到此路才初始化 Python。精简版明确禁用检查/更新，AUTO 不安排 yt-dlp。
- AUTO：本机公开页 → Kit9 → 已配置 API → 标准版 yt-dlp，首个有真实媒体结果便返回。AGGREGATE 逐路保留成功/失败详情，合并去重；每个格式携带明确 engineRequired 标记，不能通过 provider 名称猜测下载方式。

智能/聚合和显式 API 会把用户分享链接发送给第三方服务。UI 在方式选择和 API 设置处说明传输对象；本机模式只请求原始来源。不自动上传应用 Cookie、账号或本机文件。

## 实际 HTTP 探测（2026-12-11）

通过只读 web_fetch 真实请求服务；以下不是 Android 真机结果。

- [Kit9 官方文档](https://apis.kit9.cn/api/aggregate_videos/)：规定 code=200 为成功，data.video_link 为视频直链、video_title 为标题、author.name 为作者。
- 无 link：HTTP 200，`{"code":201,"msg":"failure","data":"link参数不能为空"}`。
- example.com：HTTP 200，code=203，分享地址未被支持。
- 合成不存在抖音 ID：HTTP 200，code=209，无法获取视频核心数据。
- 官方文档公开抖音例子 `http://v.douyin.com/JYthvL6/`：HTTP 200，code=200，parsing_type=抖音、content_type=video，取得 data.video_link（抖音 CDN URL）、video_title 和 author.name。未归档带签名的完整 CDN URL，未下载该作品。
- 官方文档快手例子：HTTP 200，code=208，无法解析视频数据结构。
- 官方文档微博例子：HTTP 200，code=208，未找到有效的视频数据。
- B站公开样本 BV1xx411c7mD：HTTP 200，code=208，解析视频信息失败。

成功证明当次 Kit9 抖音 API 可返回结构，不证明所有作品/平台、长期可用、授权下载或 Android 实际播放。快手/小红书/微博本地适配用合成公开结构 fixture 回归，不声称真实站点端到端通过。

## 网络、取消与下载

- 输入 URL 8–8192 字符，拒绝凭据、控制字符、本地字面量/localhost；连接前拒绝 DNS 返回私网/环回/link-local/multicast 目标（不宣称能完全消除 DNS 重绑定）。
- 手动重定向最多 6 次，逐跳重验，拒绝 HTTPS 降级；页面最多 4 MB，API 最多 2 MB，JSON URL 提取限制递归深度与节点数。
- HTTP 有连接/读取及单路 45 秒超时；取消主动断开活动连接。父协程取消/超时继续传播；子后端超时仅记该路失败，继续回退或保留聚合成功。
- 普通 HTTP 单文件视频/图片走前台服务直下，不调用 Python/FFmpeg，清理也不触碰 YoutubeDL。保留安全白名单 User-Agent/Referer/Origin 等请求头。2 GiB 单文件上限、30 分钟任务上限、`.part` 暂存、长度/空文件/MIME/首块网页与 JSON/HLS 检查后才移为完成文件。取消断连接并清理本任务目录。
- HLS、DASH、分离轨或 yt-dlp 格式仍使用标准版引擎；精简版下载前禁用按钮并明确提示需要标准版，不假装可直下。
- 下载历史新增“从应用删除”，二次确认后仅删除经 ownedFile 验证的应用私有文件并更新历史；已另存到系统目录的副本不受影响。

## 回归与边界

新增 VideoBackendsTest 覆盖首成功不启动后续引擎、聚合去重/失败、父取消和超时、子后端超时回退、Kit9实际错误与成功合同、可配置路径、三平台合成嵌入JSON、本地域名拒绝及下载内容规则。保留既有 VideoParseCodecTest 和 VideoDownloadRulesTest 接口。

最终全量编译、测试、Lint、签名与 ARM64/精简版组件核验见 [0.6.0 验证记录](VERIFICATION-0.6.0.md)。本轮未操控手机或安装 APK，未下载官方示例中的第三方作品。
