# 0.6.0 内容来源与公开协议证据

检查日期：2026-12-11（Asia/Shanghai）。本轮按 Voyage 静态资料中的主机/协议线索独立实现，不执行或移植原 APK 的 Python/JavaScript/DEX，不提取密钥、不生成未确认签名、不调用账号接口。公开 HTTP 成功不代表版权授权、全站稳定或 Android 播放验收。

## 参考资料边界

已读取参考包 README、network/网络与接口、network/业务服务目录、assets/资产与原生能力。该包明确地址仅为静态候选、未联网验证。影视候选的 `api.php/provide/vod`、iTunes `search`/`lookup`、番茄/七猫主机分别有静态证据；英文维基文库是基于现有 MediaWiki 协议的独立补充，并非宣称 Voyage 内置同一英文源。没有读取/复制私有 APK 实现。

## 新增内置源

|稳定 ID|来源|公开协议与本轮证据|
|---|---|---|
|`guangsu`|光速资源|[搜索](https://api.guangsuapi.com/api.php/provide/vod?ac=list&wd=%E8%A5%BF%E6%B8%B8%E8%AE%B0) HTTP 200、JSON code=1、total=32、pagecount=2；[详情](https://api.guangsuapi.com/api.php/provide/vod?ac=detail&ids=100826) HTTP 200、单条“西游记86版”、25集 gsm3u8；gsyun 网页线路被既有直链过滤器排除。|
|`uku`|U酷资源|旧 api.ukuapi.com 重定向 api.ukuapi88.com，固定使用已验证后者。[搜索](https://api.ukuapi88.com/api.php/provide/vod?ac=list&wd=%E8%A5%BF%E6%B8%B8%E8%AE%B0) HTTP 200、total=14、14条匹配；[详情](https://api.ukuapi88.com/api.php/provide/vod?ac=detail&ids=35333) HTTP 200、单条“西游记”、30集 ukm3u8；ukyun 网页线路排除。|
|`baofeng`|暴风资源|本机 urllib 只读探测：[搜索](https://bfzyapi.com/api.php/provide/vod?ac=detail&wd=%E8%A5%BF%E6%B8%B8%E8%AE%B0) total=158、list=20；[详情112466](https://bfzyapi.com/api.php/provide/vod?ac=detail&ids=112466) 单条“西游记1986”、bfzym3u8。|
|`wikisource-en`|英文维基文库|[MediaWiki search](https://en.wikisource.org/w/api.php?action=query&list=search&srsearch=Alice&format=json&srlimit=2) HTTP 200，totalhits=7575，pageid 1434；[parse](https://en.wikisource.org/w/api.php?action=parse&pageid=1434&prop=text&format=json&formatversion=2) HTTP 200，返回 Through the Looking-Glass 的公开页面 HTML（包括目录，非自动抓取整书）；支持按具体章节页面搜索阅读。|
|`itunes-preview`|iTunes 公开短试听|[search](https://itunes.apple.com/search?term=hello&entity=song&limit=1) 和 [lookup](https://itunes.apple.com/lookup?id=1544494392&entity=song) 均 HTTP 200、resultCount=1、Adele/Hello、trackId=1544494392，并有 audio-ssl.itunes.apple.com 的 m4a previewUrl。仅使用 previewUrl；不把 trackTimeMillis 的295502毫秒当成短试听时长。完整歌曲需前往原站。|

所有新增源使用固定稳定ID；中文文库旧 `wikisource:<pageid>` 缓存键/书架键保留，英文文库用独立命名空间，旧 QQ/古腾堡/网易/酷我收藏不改号。iTunes 收藏每次播放用 trackId lookup 重新解析试听地址，拒绝缺失试听和非 Apple 试听主机。MacCMS 仍按 source+id 区分条目，不将不同源的相同数字ID合并。

HTTP 证据来自只读 web_fetch 与本机 urllib 探测。另用已编译的 JVM 古籍适配器读取当次保存的真实 HTML，核对《老子》检索、81 章目录和首章 73 字原文，数据哈希见 [样本核验](verification-0.6.0/public-html-samples.json)。媒体清单/分片、播放器解码、后台服务和真实 Android 视觉仍需设备验收。

## 协议参数

- MacCMS：GET endpoint?ac=detail&pg=N&wd=UTF8关键词；详情使用 ac=detail&ids=编号。参数由应用替换，保留非应用参数。只接收明确 .m3u8/.mp4 等媒体直链，网页播放器不会执行。
- MediaWiki：GET action=query&list=search&srnamespace=0&srsearch=关键词&srlimit=20&sroffset=20*(N-1)&format=json&formatversion=2；正文 action=parse&pageid=ID&prop=text&format=json&formatversion=2。不执行返回脚本，去掉导航/样式。目录页只显示该页面正文，用户需搜索具体卷/回。
- iTunes：GET /search?term=关键词&entity=song&media=music&limit=20&offset=20*(N-1)；播放前 GET /lookup?id=trackId&entity=song。短试听不是完整歌曲、下载或绕过订阅能力。来源页明确试听边界，并提供主动打开原站按钮。

## 中文古籍独立补充：古文岛公开索引

新增稳定ID `guwendao`、协议 `GUWEN_INDEX`。这不是从 Voyage 规则代码移植；0.6.0 当时读取的脱敏副本 JSON 解析失败，不应据此推断原资产损坏。0.6.1 后续已对原 APK 的唯一书源资产严格解析出 780 项并逐项静态清点，见 [审计勘误与统计](VOYAGE-BOOK-SOURCES-0.6.1.md)。古文岛仍为星辰独立公开补充，不冒充恢复的 Voyage 规则。

- [公开古籍索引](https://www.guwendao.net/guwen/) HTTP200；子代理web_fetch确认，主代理本机读取66,603字节 HTML；提供《老子》《史记》《孙子兵法》等书名链接，应用仅筛选当前索引出现的最多500项并本地分页，**不是全站检索**。
- [《老子》目录](https://www.guwendao.net/guwen/book_db8fe8b5a11f.aspx) HTTP200，主线35,820字节；独立读取 `.bookcont a` 的81个章节链接，维持文档顺序。
- [道经第一章原文](https://www.guwendao.net/guwen/bookv_63ba586b03e1.aspx) HTTP200，主线21,901字节；正文位于 `#contson63ba586b03e1`，包含“道可道，非常道；名可名，非常名”。严格校验页面目录返回链接属于所选书籍，只读取公开原文，不运行脚本、不请求译注/鉴赏接口。
- `/search.aspx?value=老子&type=book` 转登录页；`Default.aspx?p=1&key=老子` 忽略key，因此不用这些路径冒充无登录全站搜索。其他索引未列书籍不会静默去全站抓取。
- 新增 GuwenContentCodecTest 四项：索引本地筛选和稳定书架ID、章节顺序/域名边界、正文与书籍匹配/脚本导航过滤、登录或缺正文拒绝。

## 未接入及失败候选

- 番茄：静态证据只确认 fanqienovel.com/page/、fanqiesdk 搜索等候选；本轮 author/search/search_book/v1 请求桥返回 HTTP200 但无可解析正文，library 页面仅有少量 JS shell 文本；没有确认搜索→目录→公开正文章节的无签名完整协议。因此未新增假占位或宣称免费全本，不逆向字符映射/签名。
- 七猫：www.qimao.com/shuku/ 静态候选存在，本轮请求失败，未确认检索/章节协议，未接入。
- QQ音乐：旧 c.y.qq.com/soso/fcgi-bin/client_search_cp?w=hello&p=1&n=5&format=json 返回HTTP500；u.y.qq.com 候选不能唯一确定无签名检索/试听参数，未接入或提取私有 vkey。
- 无尽、最大：HTTP200且能解析MacCMS，但本机与桥检查发现 wd=西游记 返回最新剧/篮球而非关键词结果；未新增，以免把列表接口冒充检索成功。
- 量子 cj.lziapi.com TLS/fetch失败，未新增。未来用户仍可用已有来源管理添加自行拥有权限的MacCMS/OPDS/JSON TXT/RSS，无脚本加载器。

## 页面体验改动及验证

小说/影视/音乐来源结果显示响应成功数，失败源可主动“单源重试”（切换到单一来源重搜，按钮明确表示单源，不伪造合并结果）；已有成功结果与其他来源状态仍可在原多源搜索中查看。影视切线路时停止当前集，避免不同线路集序不一致时自动播放错集。音乐当前播放卡明确标注 iTunes 仅短试听并可主动打开原站。

新增 PublicContentCodecTest 覆盖短试听时长/收藏ID、拒绝无试听与伪造主机、英文/中文文库书架ID隔离、MacCMS网页/媒体线路区分。新增 GuwenContentCodecTest 覆盖古籍索引、目录、正文与书籍匹配。合成 fixture 和真实 HTML 样本均按上文区分记录；最终全量测试、Lint 与安装包核验见 [0.6.0 验证记录](VERIFICATION-0.6.0.md)。
