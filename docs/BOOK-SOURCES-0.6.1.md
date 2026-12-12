# 0.6.1 声明式书源格式

本功能接受用户自行提供的「阅读」格式 JSON 的有限子集。它不附带 Voyage 提取出的 780 条原始书源，也不表示这些来源已联网验证。导入只检查格式及本引擎能够表达的规则；兼容项默认禁用，由来源管理完成网络校验和启用。

支持单个对象、对象数组，或 `{"version":1,"sources":[…]}`。每次最多 50 项、UTF-8 配置最多 256 KiB。重复 ID、重复地址生成的 ID、非标准 JSON、重复 JSON 字段、尾随代码以及超深嵌套会使整批解析失败。每个对象必须具有公开 HTTP(S) 域名、搜索规则、目录规则和正文规则。地址不接受凭据、私有签名参数、本地地址、非标准端口。

以下是从零编写的虚构格式示例；`example.org` 不提供小说服务：

```json
{
  "bookSourceName": "示例书库",
  "bookSourceUrl": "https://example.org/",
  "searchUrl": "/search?q={{key}}&page={{page}}",
  "ruleSearch": {
    "bookList": ".book",
    "name": "h2@text",
    "author": ".author@text",
    "bookUrl": "a@href",
    "nextPage": "a.next@href"
  },
  "ruleBookInfo": {
    "name": "h1@text",
    "tocUrl": "a.catalog@href"
  },
  "ruleToc": {
    "chapterList": ".chapters li",
    "chapterName": "a@text",
    "chapterUrl": "a@href",
    "isVip": ".vip"
  },
  "ruleContent": {
    "content": "#content"
  }
}
```

CSS 支持普通元素、类、ID、属性选择器、子孙关系，以及固定数字下标。可以使用 `@text`、`@ownText`、`@html`、`@href`、`@src`、`@content`、`@title`、`@alt`、`@data-src`、`@data-original`、`@value`。也支持 `class.book.0@tag.h2@text` 这类阅读式链。复杂伪类、CSS 正则与转义不在子集中。规则最多 2000 字符、8 段 CSS 链；最多 4 个 `||` 备选或 4 个 `&&` 合并部分。

JSON 响应使用字段、下标、数组通配符和有界递归字段查询，例如 `$.books[*]`、`$.title`、`$.data['rows'][0].name`、`$..rows[*]`。不支持过滤器、切片、负数下标、函数或脚本。`ruleBookInfo.init` 可以选择详情的 JSON 对象。目录用 `$.chapters[*]`、`$.name`、`$.url`；正文用 `$.content`。这些是字段提取规则，不执行表达式。

地址模板仅接受 `{{key}}`、`{{page}}`、`{{baseUrl}}` 和本引擎支持的 JSONPath。关键词和 JSON 字段值经过 URL 编码。地址以返回页面的实际 URL 为基准解析；搜索、详情、目录、章节和封面必须同源。网络层会在初始请求前以及每次跟随重定向前验证公开HTTP(S)地址和同源限制。具有页码占位符并不证明存在下一页，只有显式 `nextPage` 匹配才显示后续页。目录和正文翻页、正文解码等尚未实现的阶段规则会使来源标为不兼容。

JavaScript、宿主接口、网页脚本、登录、请求头、Cookie、设备身份、签名或私有鉴权、POST、请求体、内联请求选项及全部 `##` 替换规则都不可启用。正文统一移除脚本、样式、导航等标签并保留段落，无需用户提供替换正则。`isVip` 匹配为空的 HTML 标记也会标记为锁定；JSON 的 `false`、`0` 或空结果不锁定章节。

每个兼容项保留导入中的合法 `user-UUID` ID；未提供 ID 时，应用依据书源地址及搜索地址生成确定 ID。相同来源反复导入不应产生新关联；更改书源地址或搜索地址会生成不同 ID。导出包含稳定 ID 和受支持的最小字段，不包含未知字段、登录状态或收藏与阅读记录。不兼容项只返回分类和原因，不生成可启用配置。

每个响应最多 4 MiB；JSON 深度最多 40、值数量最多 100000、查询深度最多 16、选择结果最多 20000；搜索单页最多 500 本，目录最多 20000 章，正文最多 200 万字符。空搜索结果是正常结果；存在列表却无法解析任何书名或有效地址属于规则失败。

规则层自身不联网，也不进行 DNS 解析。调用方需为网络请求设置超时、取消、响应字节上限和每次跳转前的 URL 检查，避免在最终解析之前跟随到其他来源；仅检查最终页面不能代替请求阶段的限制。域名形式检查也不等于 DNS 地址或网络可用性验证。单元测试仅使用从零编写的示例 HTML/JSON，不代表任何真实站点已可搜索或阅读。
