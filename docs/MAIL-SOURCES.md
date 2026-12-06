# 双来源临时邮箱

星辰提供 `TempMailContent()` 原生页面，通过独立 `HttpURLConnection` 客户端接入两家服务。没有复制原应用的闭源实现、私有账号、Cookie 或固定凭据。第三方站点在未来可能调整接口、域名、会话或访问频率；当前不承诺永久可用。

## 来源与可追溯依据

### 1. 原工具箱使用的 Temp-mail.io

原研究目录 `/root/workspace/apk-research/voyage-93e8d977` 中：

- `network-audit/business-services.md` 的 `api.internal.temp-mail.io` 与 `temp-mail.io` 段，指向公共站点和 API。
- `decoded-strings/calls.jsonl` 中 `Ldn11` 方法字符串包含 API 根地址、`v4/domains`、`v3/email/{address}/messages`。
- 同文件 `Lyp11.lO` 方法字符串包含 `POST`、`v3`、`email`、`new`、`name`、`domain`、`min_name_length`、`max_name_length`。
- 邮件 DTO 字段为 `id/from/to/subject/body_text/body_html/created_at/attachments`；创建结果为 `email/token`。

公开站点：<https://temp-mail.io/>。

| 操作 | 接口 | 返回格式与处理 |
| --- | --- | --- |
| 域名 | `GET https://api.internal.temp-mail.io/api/v4/domains` | `domains[].name/type`；只展示 public 域名 |
| 生成 | `POST /api/v3/email/new` | JSON：`name`、`domain`、`min_name_length`、`max_name_length`；返回 `email/token` |
| 收件 | `GET /api/v3/email/{address}/messages`（保留 `@`，其余特殊字符编码） | JSON 数组；邮件正文随列表返回 |
| 详情 | 本机展示该邮件对象 | 优先 `body_text`，无文本则将 `body_html` 转纯文本 |

请求仅发送普通 `Accept`、浏览器兼容 User-Agent、`Origin`、`Referer`、公开 web 应用版本信息。没有从原 APK 复制 `X-CORS-Header` 的值，也没有注入验证码绕过代码。如果服务返回站点挑战或限流，页面显示实际错误并暂停该邮箱自动请求，用户可以手动重试。

### 2. 用户指定的云梦无限邮箱

站点：<https://ym-mail.ymmynb.com/>。本轮直接读取了首页、[/ym/](https://ym-mail.ymmynb.com/ym/)、[/mail-1](https://ym-mail.ymmynb.com/mail-1)、[/mail-2](https://ym-mail.ymmynb.com/mail-2) 的真实 HTML 和内嵌 JavaScript，按其请求、字段及差异重新实现。页面曾引用一个返回 404 的外部脚本，但实际邮箱功能脚本直接内嵌于页面，不依赖该脚本。

| 页面模式 | 接口 | 注意事项 |
| --- | --- | --- |
| 首页域名 | `GET /` | 解析 `select#domain > option[value]`，不写死后缀 |
| 首页生成 | `POST /mailbox/create` | JSON `{prefix,domain}`，返回 `{success,mailbox:{fullAddress},emails}` |
| 首页收件 | `GET /mailbox/{encodedAddress}/emails` | 实测仅 `{emails}`，不要求不存在的 success 字段 |
| 首页详情 | `GET /email/{id}/json` | `{success,email}` |
| 单自定义邮箱 `/ym` | `GET /ym/emails/{encodedAddress}` | `{success,emails}`，地址由站点校验 |
| 单自定义详情 | `GET /ym/email/{id}/json` | `{success,email}` |
| 已生成邮箱 `/mail-1` | `GET /mail-1/emails/{encodedAddress}` | 仅站点已生成/激活的地址，未激活明确报错 |
| 已生成详情 | `GET /mail-1/email/{id}/json` | `{success,email}` |
| 批量监控 `/mail-2` | `GET /mail-2` | 每个监控配置从页面取得新的动态 `sessionId` |
| 添加监控 | `POST /mail-2/add-emails` | JSON `{sessionId,emailText}`，`emailText` 为换行分隔地址 |
| 批量收件 | `GET /mail-2/emails?sessionId=...` | `{success,emails,mailboxes,totalEmails,totalMailboxes}` |
| 批量详情 | `GET /mail-2/email/{id}/json` | `{success,email}` |

云梦邮件字段为 `_id/from/to/subject/text/html/receivedAt/attachments`。服务端监控 session 每次从页面动态读取，仅留在当前页面会话内存，不硬编码、不复用其他用户的 session。Cookie 使用独立 `CookieManager`，只留在进程内存，不修改全局 CookieHandler。

## 2026-12-06 的真实网络验证

本轮在 Ubuntu/proot 工作环境独立执行了公开接口调用，并保留只含状态、字段名及数量的脱敏记录；没有在文档保存测试邮箱、邮箱令牌、Cookie、监控 session 或邮件隐私。

| 来源 | 操作 | 实际结果 |
| --- | --- | --- |
| Temp-mail.io | `GET /api/v4/domains` | HTTP 200，返回 `domains` |
| Temp-mail.io | `POST /api/v3/email/new`，随机长度 10–12 | HTTP 200，返回 `email` 和 `token`，两者存在 |
| Temp-mail.io | 同接口带定制 `name/domain` | HTTP 200，返回 `email` 和 `token` |
| Temp-mail.io | `GET /api/v3/email/{address}/messages`，保留地址中的 `@`，发送普通 Application 头 | HTTP 200，响应为 JSON 数组，邮件数 0 |
| 云梦 | `POST /mailbox/create` | HTTP 200，`success=true`，返回 `mailbox.fullAddress` |
| 云梦 | 新生成地址的首页收件 | HTTP 200，`emails=[]`，没有 success 字段 |
| 云梦 | 同一测试地址的 `/ym/emails/...` | HTTP 200，`success=true`，`emails=[]` |
| 云梦 | 同一测试地址的 `/mail-1/emails/...` | HTTP 200，`success=true`，`emails=[]` |
| 云梦 | `/mail-2/add-emails` | HTTP 200，`success=true`，新增 1 个监控地址 |
| 云梦 | `/mail-2/emails` | HTTP 200，`success=true`，`mailboxes` 数量 1，`emails=[]` |

源1收件诊断中，先前一个将 `@` 编码且未包含完整普通 Application 头的请求曾返回 HTTP 400；后续采用保留 `@`、添加 `Application-Name: web` 和 `Application-Version: 4.0.0` 的组合返回 HTTP 200。实现采用已通过的组合，没有据此断言 HTTP 400 只由编码或某一个请求头导致。原邮箱路径中其他特殊字符仍按 URL 路径段编码。

这些结果证明了两家公开 API 创建地址、建立监控及读取空收件箱的流程。**本轮没有通过 SMTP 或第三方账号实际投递测试邮件，没有以真实来信完成详情/验证码端到端验收。** 正文和验证码处理使用与真实前端一致的合成 JSON 单元测试验证；不能把空列表接口通过写成已实发收件通过。

没有在 Android 真机逐项验证 Keystore 故障、进程恢复、窄屏或系统大字体；这些属于设备验收。编译、单元测试与完整 Lint 结果见 [0.4.0 验证记录](VERIFICATION-0.4.0.md)。

## 页面行为、边界和隐私

- 原生地址卡、域名选择、前缀/随机生成、手动连接云梦两个单邮箱模式、收件箱、邮件详情、正文选择与复制、验证码候选一键复制。
- 本机最多 30 个邮箱，最多同时监控 10 个。当前收件箱在页面可见且自动刷新开启时每 10 秒请求一次；批量模式每 15 秒检查，Temp-mail.io 逐邮箱查询，云梦走真实 `/mail-2` 会话。应用退后台、离开该页面后取消轮询；不宣称后台推送或常驻监控。
- 请求失败后停止该邮箱或云梦监控会话的自动请求，需手动「刷新 / 重试收件」。无自动 POST 重试、无跨源重放。网络使用独立、固定 3 个工作线程的执行器，协程取消立即调用活动连接的 `disconnect()` 并中断工作线程；取消不撤销服务器已处理的生成或添加监控操作。等待网络时有加载状态；空收件箱、未激活、服务不可用、挑战与限流都有说明和重试入口。
- 所有按钮与邮箱长地址可换行；功能选项使用 FlowRow，不依赖固定宽度横排。详情采用可滚动容器，正文可选择复制。
- 历史以 AES-256-GCM 加密；密钥由 Android Keystore 生成，随机 IV，固定用途 AAD。密文通过 AtomicFile 写到 `noBackupFilesDir`，不参与系统备份。访问 token、地址、监控选项都在密文内。解密失败不静默清空或覆盖，页面提供重试和明确确认后的清除入口。
- 邮件正文只存在本次页面内存，不写本机历史，不进入 SavedState。邮箱凭据不进入 `rememberSaveable`，`TempMailbox.toString()` 脱敏，网络层不输出 URL、请求体或响应正文日志。复制内容标记为 Android 敏感剪贴板。
- HTML 默认转换成普通文本，不运行脚本、不加载远程图片、iframe 或样式，也不自动打开邮件链接。附件当前仅显示名称，尚未实现下载；没有暗示附件下载已完成。
- 每次 HTTP 响应上限 2 MiB，单列表最多显示 200 封邮件，单正文最多 150,000 字符。HTTPS 目标限制为两家来源的确切主机；自动跳转只允许同主机 GET，禁止将 POST 或凭据带到其他主机。
- 临时邮箱由第三方托管；能够知道地址或站点访问链接的人可能查看邮件，请勿用于重要账号。移除操作只清除本机历史，不删除第三方服务器内容。

## 文件与集成

- `features/TempMailCodec.kt`：独立数据模型、地址/前缀校验、两个来源 JSON 与域名/监控会话解析、HTML 纯文本、验证码候选。
- `features/TempMailService.kt`：独立 HTTPS 网络类、地址生成、三个云梦单邮箱收件模式、详情、真实云梦批量监控。
- `features/TempMailHistoryStore.kt`：Android Keystore/AES-GCM 历史。
- `ui/TempMailTools.kt`：`TempMailContent()`、MaterialTheme/GlassCard 原生页面、生命周期轮询。
- `TempMailCodecTest.kt`：合成响应测试覆盖源间格式差异、无 success 的首页收件、纯文本处理、验证码、重复/缺失 ID、大小限制和错误脱敏。

本模块已接入工具目录、原生工具页面、图标和首页；共享构建依赖与权限清单统一声明在应用工程中。
