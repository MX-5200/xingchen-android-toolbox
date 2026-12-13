<?php
/** Copy to backend/config.php (outside the public document root) and fill locally. Never commit it. */
return [
    'app_name' => 'Xingchen',
    'base_url' => 'https://xcapp.xczy.cc.cd',
    'privacy_version' => '2026-12-v1',
    // The only email eligible for first-run developer bootstrap. Set before going live.
    'initial_developer_email' => 'CHANGE_ME',
    'registration_enabled' => true,
    // Used by both /privacy and the cleanup job; supported range is 30..365 days.
    'risk_log_retention_days' => 180,
    'allowed_origins' => ['https://xcapp.xczy.cc.cd'],
    // Set these only if requests arrive through a known trusted reverse proxy.
    'trusted_proxies' => [],
    // AI stays disabled until migrations, provider environment variables and model settings are ready.
    'ai_enabled' => false,
    // Exact lowercase HTTPS hostnames only: no URLs, ports, wildcards or IP literals.
    'ai_allowed_upstream_hosts' => ['api.openai.com', 'api.anthropic.com', 'generativelanguage.googleapis.com'],
    // These are environment variable REFERENCES, never raw API keys. Set values on the server only.
    'ai_provider_keys' => [
        'openai' => 'env:XINGCHEN_OPENAI_API_KEY',
        'anthropic' => 'env:XINGCHEN_ANTHROPIC_API_KEY',
        'gemini' => 'env:XINGCHEN_GEMINI_API_KEY',
    ],
    'db' => [
        'dsn' => 'mysql:host=localhost;dbname=CHANGE_ME;charset=utf8mb4',
        'user' => 'CHANGE_ME',
        'password' => 'CHANGE_ME',
    ],
    'mail' => [
        // Install backend Composer dependencies. SMTP fails closed until configured.
        // Select 'mail' only after the host confirms PHP mail() is supported.
        'transport' => 'smtp',
        'from' => 'no-reply@xcapp.xczy.cc.cd',
        'from_name' => '星辰工具箱',
        'smtp' => [
            'host' => '',
            'port' => 587,
            'encryption' => 'starttls', // starttls (usually 587) or smtps (usually 465)
            'username' => '',
            'password' => '', // Server-only configuration; never include in the Android app.
        ],
    ],
];
