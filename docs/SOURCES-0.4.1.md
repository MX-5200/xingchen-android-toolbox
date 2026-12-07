# 0.4.1 内容来源与自定义扩展

本轮来源管理覆盖阅读、影视和音乐三个现有页面。书架数据库、音乐收藏、本地 TXT、系统文件授权和缓存沿用已有的数据结构。

## 内置来源

| 类别 | 来源 | 接口/用途 | 本轮证据 |
| --- | --- | --- | --- |
| 书源 | QQ 阅读（保留） | 原站搜索、目录和公开章节 | 延续现有适配；付费章节保持锁定，不尝试解锁 |
| 书源 | 古腾堡（保留） | 原站搜索与公开整本 TXT | 延续现有适配，可读中文经典 |
| 书源 | **中文维基文库（新增）** | `https://zh.wikisource.org/w/api.php`，MediaWiki `action=query&list=search` + `action=parse&prop=text&formatversion=2` | 中文“紅樓夢”搜索 HTTP 200，返回 1799 个匹配，第一回正文接口复测成功 |
| 片源 | 360、豪华（保留） | MacCMS JSON `provide/vod` | 保留来源 ID 和现有直放行为 |
| 片源 | **非凡（新增）** | `https://api.ffzyapi.com/api.php/provide/vod/` | 中文“西游记”搜索 200、19 项；样本主 HLS 200、子 HLS 200、TS Range 206 且同步字节 0x47 |
| 音源 | 网易、酷我（保留） | 原站公开搜索及授权允许的音频地址 | 原收藏 ID 和临时地址重新解析行为保留；受限时显示原因 |
| 音源 | **SoundHelix 原创示例（新增）** | `https://www.soundhelix.com/audio-examples`；内置一首实际验证过的 `SoundHelix Song 1` | MP3 Range HTTP 206，Content-Type `audio/mpeg`，ID3 文件头；输入 `SoundHelix`、`Song`、`1` 或“示例”查找 |
| 音源 | **NASA Houston We Have a Podcast（新增）** | NASA 官方入口重定向到 `https://feeds.megaphone.fm/nationalaeronauticsandspaceadministration1776343825` | RSS HTTP 200，947521 字节；明确标为英文播客，搜索订阅中的最近条目 |

公开响应不等于内容的永久可用承诺或授权声明。应用只使用原站实际返回的公开正文/媒体直链，不代理账号、不模拟订阅、不解密 DRM。影视仅接受现有播放器能处理的明确媒体后缀，拒绝 HTML 解析页。分类中的成人标签延用既有过滤。

中文维基文库以页面为单位。某些总书名页面本身是版本/目录；请搜索或选择具体卷、回、篇页面。阅读文本保留页面公开内容，去除编辑导航和脚本；页面内部链接不被递归抓取。百科式总目录不宣称已下载整本书。

## 来源管理与搜索

三个页面均有“全部已启用”及单一来源选择，支持并发多源搜索；结果注明来源，不按相同影片数字 ID 跨源合并。每个来源单独显示返回条数或网络/协议错误，一个来源失败不抹掉其他结果。可选单源重新搜索；“加载更多”按当前搜索关键词和来源继续，结果按来源 ID + 项目 ID 去重。

“管理书源 / 片源 / 音源”提供：

- 内置来源启用/禁用、逐项联网协议校验。
- 自定义来源手动添加、编辑（保留 ID 和说明）、启用/禁用、确认移除；校验保存期间锁定表单，保存使用发起时的快照。
- “联网校验并保存”会先请求接口并解析，失败不保存；也可“保存为禁用”以便离线配置。
- 粘贴 JSON 或系统文件选择器导入 JSON，先检查整批结构、协议、URL、ID、重复项和数量。任意错误整批不写入，返回具体错误及条目序号。
- 导出所有类别的自定义来源为可复制 JSON，保留 ID、说明、启用状态和原地址参数；不导出书架、收藏或私人文件。地址参数可能含私人访问值，分享前检查。无自定义来源时明确提示，没有生成无法导回的空配置。累计配置按完整转义后的 UTF-8 导出体积限制为 256 KiB，超过上限整次不保存，避免保存成功后无法回读或导回。

批量导入仅校验配置结构，不批量声称远端媒体可用；导入后可逐项联网校验。联网校验的“可解析条目”也不等于每条视频或音频都能在当时播放。HTTP 401/403/429、地域限制、上游维护、连接失败、超时和格式不支持均保留错误说明。

每类最多同时启用 12 个来源、全局最多 50 个自定义来源。单次多源搜索最多 4 路并发，每个开始执行的请求组 25 秒预算；手动协议校验 30 秒。底层请求维持 12 秒连接、18 秒读取超时和取消断连。订阅/书目最大 4 MiB、最多处理 500 条；静态书目/订阅每页显示 20 条。MacCMS 沿用 12 MiB/200 条单页限制，正文沿用 16 MiB、缓存总量和本地文件边界。

## 支持的自定义协议

### MacCMS JSON 片源：`MACCMS`

填写 HTTP(S) `api.php/provide/vod/` 或同协议端点。应用追加：

- 列表/搜索：`ac=detail&pg=N&wd=关键词`。
- 详情：`ac=detail&ids=已选编号`。

响应必须含 `list` 数组和既有 MacCMS 字段；支持 `vod_play_from` / `vod_play_url` 的线路与集数分隔。仅保留 HTTP(S) 且路径带 `.m3u8/.mp4/.mkv/.webm/.mpd/.mov/.m4v/.ts` 的直接媒体地址；不执行 JS、解析站页面或自定义请求脚本。

### OPDS TXT 书源：`OPDS`

采用 OPDS 1.x / Atom acquisition feed 的受限公开子集。`entry` 必须有 `title` 和 `link`：

```xml
<link rel="http://opds-spec.org/acquisition/open-access"
      type="text/plain; charset=utf-8"
      href="https://your-server.example/books/book.txt" />
```

也接受通用 `http://opds-spec.org/acquisition`；不跟随购买、借阅、订阅或间接获取关系。仅支持 TXT，正文链接不能返回 HTML/XML 登录页。EPUB、PDF、DRM、导航层级和自动 OpenSearch 发现不在本轮范围内，添加导航目录会明确提示没有 TXT 获取链接。

地址可含 `{searchTerms}` 和 `{page}`，关键词按 URL 参数编码。配置了搜索模板则由服务端搜索；否则只筛选当前 acquisition feed 返回的前 500 项。配置了页码模板时，只有响应中的 `rel="next"` 才允许继续加载；无页码模板时只对当前 feed 本地分页，不擅自爬取 next/目录层级。相对资源链接按最终响应 URL 和继承的 `xml:base` 解析。仅 feed 的直接子 `rel="next"` 控制服务端分页，entry 内的 next 不触发目录翻页；有效 TXT 链接前存在空或不安全地址时，继续寻找后续有效候选。服务端单页在 500 条处理上限内完整保留，不静默截断到 200 条。

### 明确 JSON TXT 书目：`JSON_BOOKS`

适合自建静态书库，不需要编写提取规则：

```json
{
  "books": [
    {
      "id": "my-classic-001",
      "title": "书名",
      "author": "作者",
      "description": "说明",
      "textUrl": "https://your-server.example/book.txt",
      "cover": "https://your-server.example/cover.jpg"
    }
  ],
  "hasNext": false
}
```

也接受根数组。`title` / `textUrl` 必需；ID 缺省时按正文 URL 生成稳定散列。`textUrl` 可为相对 URL。支持与 OPDS 相同的搜索/页码模板；服务端页码模板用布尔 `hasNext` 表示后续页。无搜索模板只筛选当前书目，不宣称搜索整站。正文 UTF-8/UTF-16/GB18030 识别和现有章节切分继续适用。

### 音频 RSS / Atom：`AUDIO_RSS`

填写完整订阅 URL，不使用搜索模板。RSS 2.0 `item/enclosure` 或 Atom `entry/link rel="enclosure"` 必须指向 `audio/*`，兼容 `application/ogg`；无 MIME 时只接受明确音频后缀。普通网页、视频 enclosure 不作为音频。

搜索范围为当前订阅返回的前 500 条标题/作者/专辑，不是服务端全库搜索。收藏按 GUID/Atom ID（缺省为 enclosure URL）生成稳定 ID，每次播放重新读取订阅，通过 ID 更新音频 URL；退出最近 500 条的旧节目显示原因，保留收藏。RSS 不是默认商业音乐平台替身。

当前不实现 Subsonic 登录、密码、令牌管理；用户可添加公开 RSS 或明确可解析的公开音频订阅。不支持 TVBox/阅读 App 的 JS/正则规则包，不静默兼容未知格式。

## 配置示例与存储

以下域名为**格式示例，不是可用内置来源**，请替换为自己可访问且有权使用的服务器。

```json
{
  "version": 1,
  "sources": [
    {
      "name": "我的影视库",
      "protocol": "MACCMS",
      "url": "https://your-server.example/api.php/provide/vod/",
      "enabled": false
    },
    {
      "name": "我的 TXT 书库",
      "protocol": "JSON_BOOKS",
      "url": "https://your-server.example/books.json",
      "enabled": false
    },
    {
      "name": "我的音频 RSS",
      "protocol": "AUDIO_RSS",
      "url": "https://your-server.example/feed.xml",
      "enabled": false
    }
  ]
}
```

配置仅写入应用私有 `content-sources-v1` SharedPreferences。自定义 ID 采用 `user-UUID`，导出保留 ID；恢复同一 ID 可以恢复原收藏/书架的关联。内置 ID `qq/gutenberg/360/haohua/netease/kuwo` 不变，旧 JSON 记录继续可读，新增 `textUrl` 字段有缺省值。没有数据库升级或数据清空。

禁用只影响搜索选择，不中止当前播放器，也不删旧收藏。移除只删除自定义来源配置；本地 TXT、音乐授权、书架、阅读位置和缓存不删除。已缓存的自定义正文仍可读取；需要重新联网的收藏若来源已删除，会提示恢复原 ID 配置。查询参数可能含私人地址/访问值，导出前自行检查；地址中的用户名密码、非 HTTP(S) scheme、控制字符、未知占位符和 XML DTD/实体声明被拒绝。自托管局域网 HTTP(S) 可用性仍受 Android 网络策略与服务器可达性约束。

## 公开依据与验证记录

- OPDS 1.2 规范：<https://specs.opds.io/opds-1.2>（本轮 HTTP 200 读取；本实现只支持上述公开 TXT acquisition 子集）。
- MediaWiki Search API：<https://www.mediawiki.org/wiki/API:Search>；Parse API：<https://www.mediawiki.org/wiki/API:Parse>。
- RSS enclosure 规范：<https://www.rssboard.org/rss-specification#ltenclosuregtSubelementOfLtitemgt>。
- NASA 官方入口：<https://www.nasa.gov/feeds/podcasts/houston-we-have-a-podcast>。
- SoundHelix 公开音频页：<https://www.soundhelix.com/audio-examples>。
- MacCMS 字段以公开 JSON 实际响应为准；只复用已公开端点与协议行为，没有搬用原应用私有实现。

联网样本与失败候选见 [SOURCES-NETWORK-0.4.1.md](SOURCES-NETWORK-0.4.1.md)。回归用例为 `ContentSourcesTest`（配置、Feed、并发/取消）和原 `ContentCodecTest`（旧收藏兼容等）。完整构建与设备验证范围见 [0.4.1 验证记录](VERIFICATION-0.4.1.md)。
