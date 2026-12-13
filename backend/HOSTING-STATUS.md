# 实际主机核验进度

2026-12-12（Asia/Shanghai）已通过用户授权的面板正常登录流程进入账号。营销/服务邮件许可由用户明确选择 I Disapprove，已提交。

## 域名与实际访问记录

所有权验证 CNAME 已生效，使用刷新后的官方表单成功绑定 xcapp.xgcc.fun。面板明确确认域名已创建，对应目录 /xcapp.xgcc.fun/htdocs。

主机权威 DNS ns1.byet.org（198.251.90.216）对 xcapp.xgcc.fun 查询返回 A 185.27.134.177，TTL 86400。用户需在 xgcc.fun 中添加 A 主机记录 xcapp，值185.27.134.177。这次值来自实际权威 DNS，非猜测；未修改主域名 NS。先前所有权 CNAME可保留。

## 文件访问与兼容性

FTPS已确认支持显式TLS并验证证书。授权账号登录成功；根目录包含新域名目录，htdocs初始只有index2.html。

曾在新站点htdocs上传随机名称最小PHP探针（只返回PHP版本/扩展是否可用，无phpinfo或秘密），通过已核实IP+Host访问。HTTP200返回877字节JavaScript/Cookie浏览器挑战HTML，非JSON，包含aes.js/__test等标记。未执行或绕过挑战。探针已从核对后的指定htdocs删除，生产代码尚未上传。

浏览器挑战会阻止原生Android/API请求，必须确认服务商支持关闭API路径挑战或更换适合API的主机，不能将HTML挑战当PHP执行成功。当前PHP实际版本/扩展未得到验证。

参考说明：https://forum.infinityfree.com/t/browser-security-system-features-and-limitations/49353 （InfinityFree管理员文档，不等同于本转售商服务承诺）。其中描述 /aes.js、__test、HTTP200 HTML 挑战，与本站实测特征一致，文档明确其平台不能为单路径关闭且不支持原生API访问。本账号面板只找到IP Blocker/SSL/Cron/CNAME/Error Pages，未见浏览器验证开关。当前没有采用模拟挑战Cookie、伪装爬虫或绕过验证的做法。

## 其他已核实能力与限制

- MySQL hostname：sql203.freehost.kdns.fr。
- FTP hostname：ftpupload.net。
- 尚未创建数据库；尚未安装SSL证书或部署生产代码。
- Cron 页面明确写明免费套餐没有 Cron，需付费升级。
- 用户表示此虚拟主机SMTP测试成功；本项目尚未配置具体发信凭据或验证真实投递。

无Cron时，用户访问额度接口可触发自身过期预留回收，不能保证无人访问时的全局退款和风险日志清理。需要可用调度或明确限制。未创建外部调度。

管理页面独立为 /console.php 与 /ai-console.php，普通用户Android界面不显示管理入口；管理API由服务端RBAC保护。
