<?php
declare(strict_types=1);

/** SMTP uses PHPMailer; PHP mail() is available only when explicitly selected by the operator. */
function api_send_email_code(string $email, string $code): bool {
    $settings = api_config()['mail'] ?? [];
    $from = (string)($settings['from'] ?? ''); $name = (string)($settings['from_name'] ?? '星辰工具箱');
    if (!filter_var($email, FILTER_VALIDATE_EMAIL) || !filter_var($from, FILTER_VALIDATE_EMAIL)
        || preg_match('/[\r\n]/', $name) || !preg_match('/^\d{6}$/D', $code)) return false;
    $subject = '星辰工具箱邮箱验证码';
    $body = "你的验证码是：{$code}\n\n验证码 10 分钟内有效，请在请求验证码的应用或浏览器中使用，请勿转发给他人。若非本人操作，请忽略此邮件。";
    $transport = $settings['transport'] ?? 'smtp';
    if ($transport === 'mail') {
        $encodedName = '=?UTF-8?B?'.base64_encode($name).'?=';
        $headers = "From: {$encodedName} <{$from}>\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\nX-Auto-Response-Suppress: All";
        return mail($email, '=?UTF-8?B?'.base64_encode($subject).'?=', $body, $headers);
    }
    if ($transport !== 'smtp') return false;
    $autoload = dirname(__DIR__).'/vendor/autoload.php';
    if (!is_file($autoload)) return false;
    require_once $autoload;
    if (!class_exists(\PHPMailer\PHPMailer\PHPMailer::class)) return false;
    $smtp = $settings['smtp'] ?? [];
    $host = (string)($smtp['host'] ?? ''); $encryption = $smtp['encryption'] ?? 'starttls';
    $port = $smtp['port'] ?? ($encryption === 'smtps' ? 465 : 587);
    if ($host === '' || !preg_match('/^[a-zA-Z0-9][a-zA-Z0-9.-]{0,252}$/D', $host)
        || !in_array($encryption, ['starttls', 'smtps'], true) || !is_int($port) || $port < 1 || $port > 65535) return false;
    try {
        $mail = new \PHPMailer\PHPMailer\PHPMailer(true);
        $mail->isSMTP(); $mail->Host = $host; $mail->Port = $port;
        $mail->SMTPSecure = $encryption === 'smtps' ? \PHPMailer\PHPMailer\PHPMailer::ENCRYPTION_SMTPS : \PHPMailer\PHPMailer\PHPMailer::ENCRYPTION_STARTTLS;
        $mail->SMTPAutoTLS = false; $mail->SMTPDebug = 0; $mail->Timeout = 10; $mail->Timelimit = 20;
        $mail->SMTPOptions = ['ssl' => ['verify_peer' => true, 'verify_peer_name' => true, 'allow_self_signed' => false]];
        $mail->Username = (string)($smtp['username'] ?? ''); $mail->Password = (string)($smtp['password'] ?? '');
        $mail->SMTPAuth = $mail->Username !== '';
        if ($mail->SMTPAuth && $mail->Password === '') return false;
        $mail->CharSet = 'UTF-8'; $mail->setFrom($from, $name); $mail->addAddress($email);
        $mail->Subject = $subject; $mail->Body = $body;
        $mail->addCustomHeader('X-Auto-Response-Suppress', 'All');
        return $mail->send();
    } catch (Throwable $error) {
        // SMTP responses can contain recipient addresses and credentials. Never log ErrorInfo or exception text.
        error_log('xingchen-mail: SMTP delivery failed');
        return false;
    }
}
