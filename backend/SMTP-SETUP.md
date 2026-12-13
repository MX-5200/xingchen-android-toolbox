# 当前SMTP配置资料

用户提供的非秘密服务信息：

- 服务器：relay.mailsenpai.com
- 用户名：relay1493@relay.mailsenpai.com
- 首选587/STARTTLS，可选2525或25/STARTTLS；465使用隐式SSL/TLS（配置encryption为smtps）。

尚未提供：SMTP密码或授权码、服务商已验证且允许发送的From邮箱。登录用户名不是已确认的From地址，不得自动当作From；网站域名的no-reply地址也未验证，不应视为可发送。

真实配置只写服务器public外的config.php，不进源码归档、Git或APK。不通过读取手机密码管理器或抓取会话获得密码。实际收件验证码需完成SMTP投递与收件箱验收，不能只凭端口连接成功宣称通过。

端口切换保留TLS验证：587/2525/25需要STARTTLS；465需要smtps。不要关闭证书校验或退回明文发信。失败时记录固定错误，不输出SMTP服务端细节或认证内容。
