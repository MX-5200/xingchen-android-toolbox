# Transactional security notes

The API targets PHP 8.1+, PDO MySQL/MariaDB and InnoDB. Configure the actual virtual host document root as `backend/public/`. Keep the server configuration, Composer dependencies, source, migrations and tests outside that public directory. The public Apache rules preserve Bearer authorization with FastCGI and redirect HTTP to HTTPS; check those rules on the actual host before accepting real credentials.

Apply migration `001_initial.sql`, then `002_security_transactions.sql`, once each. Existing bans have unknown creator authority and migrate to **developer-only revocation**. The separate AI feature has its own later migration. Do not skip the security migration or replace InnoDB with a nontransactional engine.

Copy the example configuration locally to `backend/config.php`, set the database DSN/user/password and a real `initial_developer_email`, then install the locked production Composer dependencies. Never commit that filled configuration or SMTP credentials. The initial developer must complete email verification from the configured address; public registration may be disabled during initialization. Bootstrap, OTP consumption, account creation, consent and session issuance commit together. One database mutex protects initialization and role/ban/settings changes, including rechecking the acting session after acquiring that mutex.

Only `user` and `admin` may be assigned through the role endpoint. Developer accounts cannot be demoted or account-banned through this API. Administrators may create ordinary-user account bans and revoke ordinary-user account bans created with administrator authority. They cannot manage privileged targets, developer-created bans, IP bans or installation bans. Developers may manage the latter, with a check preventing them from banning the IP or installation they are currently using. All privileged writes and authenticated denials have explicit audit targets. A failed durable audit write rolls the business mutation back.

Sessions are random 256-bit bearer values; only SHA-256 hashes are stored. They expire after 30 days and bind to the application-generated UUIDv4 installation header. A valid blocked session returns `403 network_access_blocked` and remains stored, allowing automatic recovery after ban expiry. Missing/expired/revoked/mismatched sessions return `401`; logout remains available to blocked users. Role changes revoke that user's sessions. Installation UUIDs are an abuse-control signal, not immutable hardware identity: uninstalling/clearing data can replace them, so abuse controls combine account, IP and installation scopes.

OTP hashes expire after ten minutes and bind to the requesting installation. Five failed code attempts exhaust a code. Expected authentication failures commit their counters and audit records; unexpected database failures roll everything back. Sends use rolling email/IP/installation quotas and an email cooldown shared across registration and login. Verification has separate rolling email/IP/installation quotas. The quotas use transaction-held row locks; replacing them with an unlocked `COUNT` followed by `INSERT` would reintroduce concurrency bypasses.

SMTP uses PHPMailer with required STARTTLS or implicit TLS, certificate verification and bounded timeouts. SMTP is fail-closed until configured; PHP `mail()` is an explicit host-supported alternative. Delivery happens after the database transaction so slow SMTP cannot hold security locks. A failed delivery removes only the matching delivery identifier, preventing a delayed failure from deleting a newer code. The API's success means the configured transport accepted the message; real inbox delivery still needs an operator test with the actual mail provider.

Set `risk_log_retention_days` between 30 and 365 (default 180). Run the cleanup script on the server at least daily:

```sh
php /absolute/path/to/backend/bin/cleanup.php
```

It deletes expired OTPs/sessions, old authentication and admin audit records using that same configured retention, quota events older than one day, unused locks older than two days, and aggregate statistics older than 730 days. Configure this job in the host's control panel or cron. The privacy endpoint states that scheduled cleanup is required. Ban records, accounts, submitted feedback and announcements remain operational data; this script does not silently delete them.

Only explicitly configured reverse proxies can influence the client IP. The parser walks their chain from the server toward the client and ignores spoofed leftmost forwarded entries. Leave `trusted_proxies` empty when there is no trusted proxy. Server logs intentionally omit SQL/SMTP error details that might contain sensitive values; regression tests use dummy data and no external delivery. See `tests/README.md` for the guarded SQLite and actual MySQL concurrency suites.
