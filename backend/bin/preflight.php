<?php
declare(strict_types=1);
/** Private CLI readiness checks. Does not send mail, call providers or print secrets. */
if (PHP_SAPI !== 'cli') { http_response_code(404); exit; }
$failed = 0;
function check_ready(string $label, bool $ok): void {
    global $failed;
    echo ($ok ? 'PASS ' : 'FAIL ').$label."\n";
    if (!$ok) ++$failed;
}
check_ready('PHP >= 8.2', version_compare(PHP_VERSION, '8.2.0', '>='));
foreach (['pdo_mysql', 'mbstring', 'openssl', 'curl', 'json'] as $extension) check_ready('extension '.$extension, extension_loaded($extension));
$configPath=dirname(__DIR__).'/config.php';
check_ready('private configuration exists', is_file($configPath));
if (is_file($configPath)) {
    try {
        $config=require $configPath;
        check_ready('HTTPS base URL', ($config['base_url']??'') === 'https://xcapp.xczy.cc.cd');
        check_ready('initial developer mailbox set', filter_var($config['initial_developer_email']??'',FILTER_VALIDATE_EMAIL)!==false);
        check_ready('SMTP selected and configured', ($config['mail']['transport']??'')==='smtp' && !empty($config['mail']['smtp']['host']) && !empty($config['mail']['smtp']['username']) && !empty($config['mail']['smtp']['password']));
        check_ready('Composer installed', is_file(dirname(__DIR__).'/vendor/autoload.php'));
        $db=new PDO($config['db']['dsn'],$config['db']['user'],$config['db']['password'],[PDO::ATTR_ERRMODE=>PDO::ERRMODE_EXCEPTION,PDO::ATTR_EMULATE_PREPARES=>false]);
        check_ready('MySQL/MariaDB connection', $db->getAttribute(PDO::ATTR_DRIVER_NAME)==='mysql');
        foreach (['users','email_codes','sessions','bans','admin_audit_events','ai_credit_wallets','ai_requests','ai_credit_ledger'] as $table) {
            $q=$db->prepare('SELECT ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?');$q->execute([$table]);
            check_ready('InnoDB table '.$table, $q->fetchColumn()==='InnoDB');
        }
        $q=$db->query("SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE() AND EVENT_OBJECT_TABLE='ai_credit_ledger'");
        check_ready('ledger immutability triggers', (int)$q->fetchColumn()>=2);
        check_ready('AI stays disabled until operationally verified', ($config['ai_enabled']??false)===false);
    } catch (Throwable $error) {
        check_ready('configuration/database readable (details intentionally hidden)', false);
    }
}
echo "Manual checks still required: actual document root, TLS, DNS, SMTP inbox delivery, cron execution, browser/client access and live AI interoperability.\n";
exit($failed===0 ? 0 : 1);
