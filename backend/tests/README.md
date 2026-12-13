# Backend security regression tests

PHP 8.1+ with PDO SQLite and mbstring is sufficient for the fast test suite:

```sh
php backend/tests/security.php
```

The same 20 tests can exercise the actual MySQL/MariaDB migrations and InnoDB behavior. Create a new, empty **local test-only** database whose name matches `xingchen_backend_test_[a-z0-9_]+`. Set these variables locally; do not put production credentials into shell history or this repository:

```sh
export XINGCHEN_TEST_DSN='mysql:unix_socket=/tmp/xingchen-mysql.sock;dbname=xingchen_backend_test_security;charset=utf8mb4'
export XINGCHEN_TEST_USER=root
php backend/tests/security.php
php backend/tests/concurrency.php
```

`XINGCHEN_TEST_PASSWORD` is optional and read only from the environment. Tests never read backend/config.php and never use the configured mail transport. Dummy addresses, installation UUIDs and captured/fake mail callbacks replace external email delivery.

The first run applies migrations 001 and 002 to an empty database and adds a test marker. Later runs clear only the known test tables, after checking both the database-name guard and the marker. **Do not point the test DSN at a real database.** A partially initialized database without the marker is refused; recreate that isolated test database to retry a failed initial migration.

The concurrency suite starts eight independent PHP processes behind a pipe barrier. It verifies:

- One successful first-developer bootstrap with one consumed OTP and one session.
- One accepted send inside an email cooldown and an enforced IP hourly quota with rotating emails/devices.
- One session per successful OTP under concurrent verification.
- No lost failed-attempt increments.
- Administrator writes, demotion and ban-target promotion follow the same committed authorization order.

The regular suite covers failed-session/audit transaction rollback, OTP expiry/replay/device binding, committed verification failures and quotas, delayed mail failures, session-invalid versus access-blocked errors, role/ban separation, protected developer/self actions, real response IDs, audit targets, UTC validation, trusted-proxy parsing, retention configuration and mail fail-closed behavior.

These tests do not prove external SMTP delivery, Apache rewrite/TLS behavior or the target shared host's PHP/extension/database capabilities. Those require a separate deployment acceptance check; no deployment or real mail is performed by these tests.
