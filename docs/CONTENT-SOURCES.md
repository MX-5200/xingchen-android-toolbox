# 小说、影视与音乐：来源、协议和验证边界

本次实现直接使用原工具箱证据中出现的公开来源。网络适配器、解析器、存储和页面均为新写代码；未复制 APK 的闭源实现、签名算法、账号 Cookie、设备凭据或私有密钥。界面中的书籍、影片和歌曲列表都由网络请求或用户选择的本机文件生成。

## 原工具箱证据

- [功能目录](</root/workspace/apk-research/voyage-93e8d977/功能目录.md>)：`online_novel`、`video_search`、`online_music` 的注册与功能描述。
- [业务来源审计](</root/workspace/apk-research/voyage-93e8d977/network-audit/business-services.md>)：公开主机、URL 与对应类引用。静态注册只能证明原应用包含来源，不能证明来源现在可用。
- [已解码字符串](</root/workspace/apk-research/voyage-93e8d977/decoded-strings/calls.jsonl>)：仅用于确认公开协议和字段。QQ 阅读来源 `Li3p0;`；影视采集源 `Le9d;`；网易公开搜索/音频路径 `La6f0;`；酷我公开音频路径 `Lsk30;`；Gutenberg 主机 `La1x;`。

## 已接入的来源

| 模块 | 来源 | 实际请求与原站协议 |
| --- | --- | --- |
| 小说 | QQ 阅读 | `GET https://book.qq.com/book-search/{关键词}`；`/book-chapter/{bookId}`；`/book-read/{bookId}/{chapterId}`。读取公开 HTML，完整目录使用 `.book-dir a`，正文使用 `#article p`；目录中的 `.lock` 标为需原平台授权。 |
| 小说 | Project Gutenberg | 原站 `/ebooks/search/?query=...` 检索；原站提供的 `/ebooks/{id}.txt.utf-8` 下载纯文本，在应用内按章节阅读。支持中文经典及其他语言图书。 |
| 影视 | 360 资源 | `https://360zy.com/api.php/provide/vod/`，MacCMS JSON：`ac=detail`、`wd`、`pg`、`ids`。 |
| 影视 | 豪华资源 | `https://www.haohuazy.com/api.php/provide/vod/`，同一公开 MacCMS 协议。 |
| 音乐 | 网易云音乐 | 原站 `GET /api/search/get/web`，`type=1`、`s`、`offset`、`limit`；播放时重新请求 `/api/song/enhance/player/url?ids=[id]&br=128000`。 |
| 音乐 | 酷我音乐 | `https://search.kuwo.cn/r.s` 的公开曲目检索；`https://antiserver.kuwo.cn/anti.s?type=convert_url&rid=MUSIC_{id}&format=mp3&response=url` 获取原站音频。 |

MacCMS 中的 `vod_play_from` 与 `vod_play_url` 按 `$$$` 对齐，`#` 分集，`$` 分隔集名与地址。只把原站返回的 HLS、DASH、MP4 等直放媒体交给内置播放器；返回 HTML 解析页的线路不会伪装成可播放媒体。来源返回的成人类别不进入默认列表。

音乐收藏只保存平台和曲目 ID，不保存短期有效的音频地址。每次点播重新从原站解析；下架、版权、地区或账号受限曲目明确报错，不用另一首音频顶替。平台提供的试听长度由原站决定。

## 真实联网记录

验证日期：2026-12-06，北京时间。本节记录本次实际观察到的结果，不能保证外部站点永久可用。

| 请求 | 观察结果 |
| --- | --- |
| [QQ 搜索「西游记」](<https://book.qq.com/book-search/%E8%A5%BF%E6%B8%B8%E8%AE%B0>) | HTTP 200，返回中文书名、简介、书号与作者链接；不是只有输入框的空壳页。 |
| [QQ 图书详情 51664274](<https://book.qq.com/book-detail/51664274>) | HTTP 200，返回真实作者、简介、阅读入口与 776 章目录入口。 |
| [QQ 完整目录](<https://book.qq.com/book-chapter/51664274>) | HTTP 200。主代理另保存并回读原始 HTML，约 717 KiB；隐藏的 `.book-dir` 中包含真实分章链接和授权锁标记。 |
| [QQ 第一章正文](<https://book.qq.com/book-read/51664274/1>) | HTTP 200，原始 `#article.chapter-content p` 包含中文正文；页面标注本章约 2060 字。没有执行页面脚本。 |
| [Gutenberg 中文检索](<https://www.gutenberg.org/ebooks/search/?query=l.zh>) | HTTP 200，返回《西遊記》《紅樓夢》《三國志演義》等真实条目。 |
| [Gutenberg《西遊記》](<https://www.gutenberg.org/ebooks/23962>) 与 [原站 TXT](<https://www.gutenberg.org/cache/epub/23962/pg23962.txt>) | 两者均 HTTP 200，正文含真实分回内容，详情页公开提供 UTF-8 TXT 链接。 |
| [360 检索「西游记」](<https://360zy.com/api.php/provide/vod/?ac=detail&wd=%E8%A5%BF%E6%B8%B8%E8%AE%B0>) | HTTP 200，`code=1`，返回真实影片详情、集名及 HLS 地址。 |
| [豪华检索「西游记」](<https://www.haohuazy.com/api.php/provide/vod/?ac=detail&wd=%E8%A5%BF%E6%B8%B8%E8%AE%B0>) | HTTP 200，`code=1`，有 `hhyun` HTML 线路和 `hhm3u8` 直放线路，解析器保留后者并正确对齐。 |
| [网易检索「稻香」](<https://music.163.com/api/search/get/web?s=%E7%A8%BB%E9%A6%99&type=1&offset=0&total=true&limit=10>) | HTTP 200，`code=200`，返回多条真实曲目、歌手、专辑、时长。 |
| [网易曲目 3372049929 音频解析](<https://music.163.com/api/song/enhance/player/url?ids=%5B3372049929%5D&br=128000>) | HTTP 200，返回原站 MP3 地址、128000 码率、196623 ms 时长。临时签名地址未写入源码或文档。 |
| [网易曲目 186016 音频解析](<https://music.163.com/api/song/enhance/player/url?ids=%5B186016%5D&br=128000>) | HTTP 200，但曲目级 `code=404`、`url=null`。作为“接口成功但曲目不可播”的真实失败样例；应用显示具体受限错误。 |
| [酷我检索「稻香」](<https://search.kuwo.cn/r.s?all=%E7%A8%BB%E9%A6%99&ft=music&itemset=web_2013&client=kt&pn=0&rn=10&rformat=json&encoding=utf8>) | HTTP 200，原站返回单引号对象结构，含真实 `MUSICRID`、`SONGNAME`、歌手及秒数。使用 JSONTokener 解析，未执行 JavaScript。 |
| [酷我曲目 91637031 音频解析](<https://antiserver.kuwo.cn/anti.s?type=convert_url&rid=MUSIC_91637031&format=mp3&response=url>) | HTTP 200，正文为 `https://kw-er.kuwo.cn/...mp3` 原站音频地址。临时签名地址未归档。 |

原始 QQ 页面作为本机研究证据保存在工程外的 [研究目录](</root/workspace/xingchen-content-research/qq-chapter.html>)，不会打进 APK 或提交整本小说正文。HTTP 客户端另行验证了媒体传输，脱敏结果已归档为 [联网证据](<CONTENT-NETWORK-2026-12-06.json>)，采集时间为 2026-12-06 17:11:33（北京时间）：

| 媒体 | 清单/解析 | 实际媒体传输 |
| --- | --- | --- |
| 360 HLS | API 200，搜索返回 3 项；清单 200 且含 `EXTM3U` | 分片 Range 206，1024 字节，`application/octet-stream`，主机 `vod1.maowushi.com` |
| 豪华 HLS | API 200，搜索返回 5 项；清单 200 且含 `EXTM3U` | 分片 Range 206，1024 字节，`video/mp2t`，主机 `play.hhuus.com` |
| 网易曲目 33894312 | 音频解析 200 | 音频 Range 206，1024 字节，`audio/mpeg`，主机 `m10.music.126.net`，内容不是 HTML |
| 酷我曲目 91637031 | 音频解析 200 | 音频 Range 206，1024 字节，`audio/mpeg`，主机 `kw-er.kuwo.cn`，内容不是 HTML |

两个 HLS 清单均含 `EXT-X-KEY`。本次只验证清单和分片传输，未提取密钥、未执行解密或 Android 解码；不能由此判定 DRM，也不宣称设备端播放验收通过。另一个公开 MP4 地址返回 403，未把该样例作为可用媒体内置。本次来源与正文验证、传输验证都不能替代安装后的播放操作，设备验证状态见 [0.4.0 验证记录](VERIFICATION-0.4.0.md)。

## 未接入来源的实际失败证据

| 原来源/尝试 | 结果与处理 |
| --- | --- |
| [番茄原 API](<https://api.fanqiesdk.com/api/novel/channel/homepage/search/search/v1/?q=%E8%A5%BF%E6%B8%B8%E8%AE%B0>) | HTTP 200，但 `data=null`、`message="invalid client"`。不复制原 APK 的设备注册、客户端签名或解密凭据；未作为可用内置书源。 |
| [番茄公开网页检索](<https://fanqienovel.com/search/%E8%A5%BF%E6%B8%B8%E8%AE%B0>) | HTTP 200，但服务器返回“获取搜索结果中，请稍等…”，未返回可直接解析的搜索条目，未伪造结果。 |
| [七猫官网检索](<https://www.qimao.com/search/index/?keyword=%E8%A5%BF%E6%B8%B8%E8%AE%B0>) 与 [书库](<https://www.qimao.com/shuku/>) | 本次网络工具两条请求均 `fetch failed`，没有取得响应状态。此为当前环境取证失败，不宣称该站全网失效。 |
| [风读检索路径尝试](<https://www.fengduxiaoshuo.com/search?keyword=%E8%A5%BF%E6%B8%B8%E8%AE%B0>) | HTTP 404，`NoSuchKey`。未把未核实的路径加入内置来源。 |

## 实现与集成

- 数据/解析：[ContentModels.kt](<../app/src/main/java/app/xingchen/toolbox/features/ContentModels.kt>)；来源适配：[ContentProviders.kt](<../app/src/main/java/app/xingchen/toolbox/features/ContentProviders.kt>)；独立网络类：[ContentHttp.kt](<../app/src/main/java/app/xingchen/toolbox/features/ContentHttp.kt>)。
- 本机书架、阅读进度、音乐收藏、导入与缓存：[ContentLibraryStore.kt](<../app/src/main/java/app/xingchen/toolbox/features/ContentLibraryStore.kt>)。数据库独立；TXT 复制到应用私有文件夹；正文缓存有 64 MiB 清理阈值，导入图书与缓存分开。TXT 支持 UTF-8、带 BOM 的 UTF-16 和 GB18030，单文件最大 16 MiB；无章节标题时按约 8000 字符分节。
- 页面入口：[NovelContent](<../app/src/main/java/app/xingchen/toolbox/ui/ContentNovelTools.kt>)、[VideoLibraryContent](<../app/src/main/java/app/xingchen/toolbox/ui/ContentVideoTools.kt>)、[MusicContent](<../app/src/main/java/app/xingchen/toolbox/ui/ContentMusicTools.kt>)。卡片、按钮按窄屏换行；长列表使用 LazyColumn；阅读字号 15–32 sp、三种纸色、自动保存章节与段落位置。
- 共享播放器：[ContentPlayer.kt](<../app/src/main/java/app/xingchen/toolbox/ui/ContentPlayer.kt>)，签名 `StreamPlayer(url: String, title: String, headers: Map<String,String> = emptyMap(), modifier: Modifier = Modifier)`。支持内嵌/全屏、失败重试、页面退出释放和视频前后台暂停；播放位置按地址摘要保存在本机。
- 音乐后台服务：[ContentPlaybackService.kt](<../app/src/main/java/app/xingchen/toolbox/features/ContentPlaybackService.kt>)。MediaSessionService + ExoPlayer 是唯一的音乐播放所有者；页面退出仅释放 MediaController，正在播放的媒体服务继续提供通知/锁屏控制。处理音频焦点与耳机拔出；本地队列可连续播放，在线歌曲逐曲重新解析地址。

应用统一声明 Media3 `exoplayer`、`exoplayer-hls`、`exoplayer-dash`、`ui`、`session`，版本 `1.11.1`；jsoup `1.24.1`。清单包含 INTERNET、FOREGROUND_SERVICE、FOREGROUND_SERVICE_MEDIA_PLAYBACK、WAKE_LOCK，以及 `.features.ContentPlaybackService` 的 `mediaPlayback` 前台类型和 `androidx.media3.session.MediaSessionService` action。

## 解析回归与剩余验收

[ContentCodecTest.kt](<../app/src/test/java/app/xingchen/toolbox/features/ContentCodecTest.kt>) 提供 46 项独立回归：QQ 真实 DOM 结构、目录去重/排序/锁标记、正文与推荐隔离、Gutenberg 搜索结构、MacCMS 双分隔符和线路对齐、无效 URL/HTML 线路拒绝、网易曲目级失败、Kuwo 单引号对象、三种 TXT 编码、章节和段落切分、收藏记录与本机 URI 边界；另覆盖无空格章节标题、同编号正文/页眉保留、中文/阿拉伯数字归一化和分卷编号重启。测试使用结构化合成夹具，不携带原站小说全文或动态凭据。最终执行结果见 [0.4.0 验证记录](VERIFICATION-0.4.0.md)。

本次没有实现完整 Legado JavaScript/XPath 书源运行时、付费章节解锁、影视网页嗅探/投屏/缓存下载或在线音乐登录。本次小说的实际内置源是 QQ 阅读公开章节与 Gutenberg，另支持本机 TXT；QQ 目录仍需联网读取，已读正文可缓存。外部来源和媒体 CDN 的持续可用性不可由一次测试保证，来源失败时保留重试、换源和明确错误。
