# 0.4.1 来源联网验证记录

2026-12-06 至 2026-12-07（北京时间）执行公开 HTTP 探测。媒体请求只读取清单或前 1 KiB 样本。

## 成功请求

| 项目 | 实际 URL / 响应 | 验证层级 |
| --- | --- | --- |
| 中文维基文库搜索 | `https://zh.wikisource.org/w/api.php?action=query&list=search&srsearch=%E7%B4%85%E6%A8%93%E5%A4%A2&format=json` → HTTP 200，`application/json; charset=utf-8`，11801 字节 | JSON `query.searchinfo.totalhits=1799`；首结果“紅樓夢”，pageid 7683，另有继续页字段 |
| NASA 官方 RSS | `https://www.nasa.gov/feeds/podcasts/houston-we-have-a-podcast` → 最终 `https://feeds.megaphone.fm/nationalaeronauticsandspaceadministration1776343825`，HTTP 200，`application/xml; charset=utf-8`，947521 字节 | RSS 2.0，频道 `Houston We Have a Podcast`、版权字段 NASA，官方链接 `https://www.nasa.gov/podcasts/houston-we-have-a-podcast/` |
| SoundHelix MP3 | `https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3` → HTTP 206，`audio/mpeg`，读取 1024 字节 | 前缀十六进制 `49443303000000000039545045310000000b000000536f756e6448656c697854`，开头为 ID3；只将这一首已验证曲目列入示例目录 |
| 非凡 MacCMS 中文搜索 | `https://api.ffzyapi.com/api.php/provide/vod`，请求 `ac=detail` 与“西游记”关键词 → HTTP 200，响应 Content-Type 为 `text/html;charset=utf-8`，内容为可解析 MacCMS JSON，19 项 | 标题样本“西游记 动画”“西游记归来”“西游记之天蓬元帅”；不能仅凭其 MIME 当 HTML 拒绝，需按 JSON 结构判断 |
| 非凡主 HLS | `https://vip.ffzy-play9.com/20260620/44710_dbc97b12/index.m3u8` → HTTP 200，`application/vnd.apple.mpegurl`，97 字节 | 确认 `#EXTM3U` 与子清单 |
| 非凡子 HLS | `https://vip.ffzy-play9.com/20260620/44710_dbc97b12/2000k/hls/mixed.m3u8` → HTTP 200，`application/vnd.apple.mpegurl`，16430 字节 | 前缀 `234558544d33550a234558542d582d56455253494f4e3a33`（`#EXTM3U`） |
| 非凡 TS 样本 | `https://vip.ffzy-play9.com/20260620/44710_dbc97b12/2000k/hls/523495166539ebafae9d4c477f6205a6.ts` → HTTP 206，`video/mp2t`，1024 字节 | 前缀 `474011100042f0250001c10000ff01ff0001fc8014481201`；首字节 MPEG-TS 同步字 0x47 |
| OPDS 官方规范 | `https://specs.opds.io/opds-1.2` → HTTP 200 | 已读取 acquisition link、媒体类型、公开访问及搜索模板的官方规范；协议回归用合成 fixture，不伪称有额外 OPDS 站点实测 |
| NASA 最新样本 enclosure（最终复核） | 订阅首项 `Beyond the Spark: The Oxygen Team Protecting Spaceflight`，GUID `461be926-efec-11f1-9ae6-635311d7712f`；`https://traffic.megaphone.fm/NATIONALAERONAUTICSANDSPACEADMINISTRATION9691361001.mp3` → HTTP 206，`audio/mpeg`，最终主机 `dcs-cached.megaphone.fm` | RSS 复测 HTTP 200 后，再用 Range 读取 1024 字节，`Content-Range: bytes 0-1023/33835372`，文件头 `494433030000001547165449543200000073000001fffe4200650079006f006e`，确认为 ID3。仅媒体头验证，未声称真机播放 |

“HTTP/媒体头通过”只证明该网络环境、当次样本可获取，不证明全部条目、全部地区、播放器解码、锁屏服务、未来可用性或传播授权。设备验证状态见 [0.4.1 验证记录](VERIFICATION-0.4.1.md)。

## 失败候选：未新增为内置来源

| 候选 | 本轮实际结果 |
| --- | --- |
| Blender Peach/Durian 官方电影目录及 BigBuckBunny MP4 样本 | HTTP 403 |
| `https://www.soundhelix.com/examples/feed.xml` | HTTP 500；因此使用已成功验证的 MP3 示例，不伪造 RSS |
| `https://gutendex.com/books/?search=Alice` | 读取超时，另用关键词 `pride and prejudice` 重试仍超时 |
| `https://www.fadedpage.com/opds/` | HTTP 404 |
| `https://bfzyapi.com/api.php/provide/vod` | Network is unreachable |
| `https://cj.lziapi.com/api.php/provide/vod` | Network is unreachable |
| `https://api.wujinapi.com/api.php/provide/vod` | 读取超时 |
| `https://api.ukuapi.com/api.php/provide/vod` | Network is unreachable |
| `https://www.hongniuzy3.com/api.php/provide/vod` | Remote end closed connection without response |

失败候选没有作为可用来源宣传，也没有用其他媒体替换请求的节目。旧内置来源保留其 ID 与适配，是否临时不可用由搜索状态明确报告。

## 维基文库正文复测

2026-12-07 请求 MediaWiki Parse API（`action=parse&prop=text&format=json&formatversion=2`），页面 7683《紅樓夢》返回 28,132 字符的 HTML，页面 9911《紅樓夢/第001回》返回 17,921 字符的 HTML，后者含「甄士隱」及「賈雨村」等正文。
