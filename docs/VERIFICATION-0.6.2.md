# 星辰 0.6.2-preview 构建与验证记录

验证日期：2026-12-13（Asia/Shanghai）。本地 arm64-v8a 预览构建，使用本机 Debug 预览签名；不是商店正式签名。没有在手机上安装或操控 APK。

## 本地验证

- Android 标准版：`./scripts/build-local.sh :app:testDebugUnitTest :app:assemblePreview :app:lintPreview` 成功。
- JVM 单元测试：591 通过，0 失败、0 错误、0 跳过。
- Android Lint：标准版 0 错误、66 警告、4 提示；精简版 0 错误、67 警告、4 提示。
- 标准 APK：74,042,080 字节；SHA-256 `a8536b8514c271578390ec7b13aec160e8b41b62afd8b7c789d63d3af27318dc`。核验脚本通过版本、签名、Manifest、ABI、ZIP CRC、native ELF 对齐和源码一致性检查。
- 精简 APK：20,228,010 字节；SHA-256 `0a0ace7e6144c883e330a913127825b1691b67f4a90b54186cd07675fdf360fe`。同一核验脚本通过版本、签名、Manifest、ABI、ZIP CRC、native ELF 对齐和源码一致性检查。
- PHP 安全测试：20 项通过。AI 请求/响应协议、密钥别名和 SSRF 边界测试通过。项目 PHP 文件语法检查通过。
- MariaDB 并发测试未运行：当前工作区没有配置隔离测试库 DSN，因此没有连接生产数据库或执行线上写操作。

## 线上检查

2026-12-13 对 `https://xcapp.xczy.cc.cd` 检查：health、privacy、notices 返回 HTTP 200；`/console.php` 返回 HTTP 200。向认证接口请求一次开发者邮箱登录验证码返回 HTTP 429 `rate_limited`，请求没有进入账号查找或邮件发送步骤。账号是否已初始化、SMTP 投递和 App 登录均未验证。

默认 AI 保持关闭。生产数据库迁移状态由部署方报告为 001/002 及 003 主体已完成，账本 UPDATE/DELETE 触发器待核实；定时任务尚未验收。

## 未完成的设备与生产验收

- 等验证码限流解除后，首次使用邮箱需要在 App 或网页后台走“注册/初始化”，同邮箱验证码成功提交后，再用“登录”。线上代码未因此次本地文案更新而自动部署。
- 真实邮箱到达、首位开发者初始化、App 登录/退出、管理权限、数据库触发器、Cron 和真实 AI 均未通过线上端到端验收。
- 未做 Android 真机安装、交互、媒体播放或覆盖升级测试。

预览包可用于检查当前客户端改动；上述生产和真机限制仍适用。
