# 替代主机当前状态

## 已完成并验证

- 当前临时域名：xcapp.xczy.cc.cd，绑定新主机191.40.47.40；A记录生效。
- Let's Encrypt证书申请成功，独立验证域名匹配与受信任链，有效期截至2027-03-13。
- 面板官方ZIP上传/解压流程曾成功运行。实测PHP8.5.12、PDO MySQL/cURL/mbstring/OpenSSL可用、执行时限300秒。
- HTTPS最小检查曾成功连接专属MySQL5.7.43数据库；当次检查文件和ZIP均删除。
- 后端文件已上传；公开根设置为/xingchen-backend/public，Nginx路由已配置。私有config.php位于public之外；公网配置/依赖路径404，SQL路径403。
- 原xcapp.xgcc.fun绑定保留但暂不用；不得继续指示使用旧主机185.27.134.177。

## 当前未完成

API health/privacy返回JSON503 server_error，未完成上线。health不查询业务表，但boot先加载config、连接PDO、设置UTC时区；不得以503推断缺表并重跑迁移。

一次性迁移请求返回空/非JSON，执行状态未知；迁移入口已通过面板确认删除。必须先只读检查表清单，避免MySQL非事务DDL的重复执行。

本地生成配置与面板资料逐字比较账号/密码/库名一致，仅输出布尔值；语法/类型有效，但未能回读线上配置。源码有新增脱敏stage/class/code服务端日志，尚未同步线上。

面板zj.vi7r.cn可在手机浏览器正常访问；本机多次出现TLS EOF、超时和RemoteDisconnected，原因未确认，不应认定服务器本身不稳定。官方FTPS返回自签名且名称不匹配的证书，未发送凭据。未采用关闭TLS校验或明文FTP。

## 上传结果核对

曾完整回读根目录仅.well-known/xingchen-backend/.htaccess，public仅.htaccess/ai-console.php/console.php/index.php，确认当时无旧诊断ZIP和迁移入口。

最新xc-boot-*.zip上传遇RemoteDisconnected，尚未解压；回查因本机TLS失败未完成。临时名称/令牌保留在工程外私有临时记录。恢复后先列根目录核对，若存在仅删除核准的诊断ZIP，不盲目重复上传或删除其他文件。

## 邮件、AI与调度

用户提供SMTP：relay.mailsenpai.com，用户名relay1493@relay.mailsenpai.com。587/STARTTLS从本机验证证书成功，未认证/发信；密码及允许的From地址尚未提供，不得假定用户名就是发件地址。

默认AI仍关闭，无生产服务密钥。主机“监控任务”可见但尚未配置调度，也未证明可替代CLI Cron。待核实调度后才承诺无人访问时全局额度回收和日志清理。

## 恢复步骤

1. 恢复稳定受验证HTTPS面板连接或由用户在浏览器完成必要操作；核对最新诊断ZIP状态。
2. 通过随机令牌保护、无秘密输出的只读诊断检查配置加载/PDO连接/UTC时区/表清单；诊断用后删除。
3. 空库才执行初始迁移；部分库需明确核对已执行语句，不自动重放。MySQL5.7不强制CHECK约束，保留应用校验和流水触发器并验证权限。
4. 验证health与业务接口、私有目录拒绝访问、独立网页后台。
5. 配置SMTP秘密/合法From，真实投递及开发者邮箱验证；配置默认AI并测试扣费/退款；最后真机验收和APK发布。
