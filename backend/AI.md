# AI proxy and integer request credits

This addition implements the **default server AI provider**, daily checkin, and an auditable integer-credit wallet. User-configured AI keys/endpoints stay in the Android client and do not pass through this server. No deployment or live provider call is part of the test suite.

Prices are a fixed integer number of credits **per request**, selected by the developer for each model. They are not token prices or an estimate of provider costs. `max_output_tokens` bounds the provider request only; it does not influence credits. Free models use price `0`, still consume rate quota, and still have idempotent request state.

## Integration

Apply `001_initial.sql`, `002_security_transactions.sql`, then `003_ai_credits.sql` once using a migration DB account. All tables must be InnoDB. Migration 003 adds immutable-ledger UPDATE/DELETE triggers; the migration account needs TRIGGER permission. Use a separate runtime DB user without DDL/TRIGGER permissions. Do not grant runtime UPDATE or DELETE on `ai_credit_ledger` if your host supports per-table grants. Never delete terminal request IDs as ordinary log retention: their existence is what prevents an old request ID from charging/sending again.

The main router needs these two additions (the account/backend agent may already have integrated them):

```php
// After the existing Core/Auth/Admin includes:
require_once __DIR__.'/Ai.php';

// Before the existing generic admin/developer fallback:
if (str_starts_with($path, '/api/v1/ai/')
    || str_starts_with($path, '/api/v1/admin/ai/')
    || str_starts_with($path, '/api/v1/developer/ai/')) {
    api_ai_route($method, $path);
}
```

`public/ai-console.php` uses the main console's session token/device ID in the same browser tab. Add a normal same-tab link from the main console. It has a nonce Content Security Policy, no external scripts or provider key input. Never embed keys in browser HTML or Android builds. Developer and administrator permissions are rechecked on the server inside privileged transactions.

## Private server configuration

Extend the server-only configuration outside the public document root:

```php
'ai_enabled' => false, // enable only after private settings and cron are ready
'ai_allowed_upstream_hosts' => [
    'api.openai.com',
    'api.anthropic.com',
    'generativelanguage.googleapis.com',
],
'ai_provider_keys' => [
    'openai' => 'env:XINGCHEN_OPENAI_KEY',
    'anthropic' => 'env:XINGCHEN_ANTHROPIC_KEY',
    'gemini' => 'env:XINGCHEN_GEMINI_KEY',
],
```

Only `env:UPPERCASE_ENV_NAME` references are accepted. Actual keys are environment values configured in the host's private runtime environment. They are not stored in MySQL model rows. Do not put environment files under the public root. If the hosting account cannot supply private environment variables, arrange that capability before enabling default AI; do not fall back to copying keys into model fields or public scripts.

Developer model creation body:

```json
{
  "name": "Default assistant",
  "protocol": "openai_chat",
  "base_url": "https://api.openai.com/v1",
  "provider_model": "YOUR_PROVIDER_MODEL_ID",
  "secret_alias": "openai",
  "price_credits": 3,
  "max_output_tokens": 1024,
  "enabled": false
}
```

`base_url` is a developer-managed protocol base, not the full generation endpoint. Supported suffixes:

| Protocol | Example base | Appended path | Credential header |
| --- | --- | --- | --- |
| `openai_chat` | `https://api.openai.com/v1` | `/chat/completions` | `Authorization: Bearer ...` |
| `openai_responses` | `https://api.openai.com/v1` | `/responses` | `Authorization: Bearer ...` |
| `anthropic` | `https://api.anthropic.com/v1` | `/messages` | `x-api-key` |
| `gemini` | `https://generativelanguage.googleapis.com/v1beta` | `/models/{provider_model}:generateContent` | `x-goog-api-key` |

An exact hostname must appear in `ai_allowed_upstream_hosts`. Only HTTPS on port 443 is permitted. Userinfo, query strings, fragments, IP literals, dot path traversal, redirect following and inherited HTTP proxies are disabled. DNS A/AAAA answers must all be public; the chosen public address is pinned into cURL while retaining hostname TLS verification. Private, loopback, link-local, documentation, multicast and transition/reserved addresses are rejected, including a mixed public/private DNS answer. A failed DNS lookup or missing cURL/key fails closed and refunds.

The proxy uses non-streaming plain text only: at most 32 messages, one optional first system message, at least one user message, at most 12000 UTF-8 content bytes total. The existing HTTP body boundary remains 16 KiB. No tools, uploaded media, arbitrary request URLs or client headers are accepted. The upstream body is bounded to 24 KiB, provider response to 256 KiB, response headers to 16 KiB, and delivered text to 64 KiB / 32768 characters. Provider timeouts are 10 seconds to connect and 45 seconds total. Provider usage/reasoning/tool-call data is not returned as user output. cURL errors, provider error bodies and keys are never reflected into responses or logs.

## Client API

All endpoints require the existing bearer session and matching `X-Xingchen-Device`, and use the existing ban check. Offline tools are not involved.

| Method | Route | Purpose |
| --- | --- | --- |
| GET | `/api/v1/ai/models` | Enabled public models, fixed prices, `gateway_enabled`, `default_model_id` |
| GET | `/api/v1/ai/credits` | `balance`, `reserved_credits`, `server_date_utc`, `checkin_timezone=UTC`, `checkin_reward`, `checked_in_today`, `today_reward_credits` |
| POST | `/api/v1/ai/checkin` | Empty object, server UTC date and current configured reward only |
| GET | `/api/v1/ai/credits/ledger?before={id}` | Own immutable entries, 100 per page, `next_before` cursor |
| POST | `/api/v1/ai/generate` | Reserve once, send once, finalize or refund |
| GET | `/api/v1/ai/requests/{uuid}` | Own request status; expired reservations are refunded |

Generation body:

```json
{
  "request_id": "CLIENT_GENERATED_UUID_V4",
  "model_id": "MODEL_UUID_V4",
  "messages": [
    {"role": "user", "content": "Your prompt"}
  ]
}
```

Exact status values: `reserved`, `running`, `succeeded`, `refunded`. Responses include `price_credits`, `price_unit="request"`, `credits_consumed` (only nonzero once succeeded), `request_reserved_credits` (this pending request), `balance` (available), `reserved_credits` (all current pending), `replayed`, `failure_code` and `result_retained=false`. A first successful generation response includes `text`. The API wrapper adds `ok=true`. A provider failure is a terminal response with `status=refunded` / `failure_code=upstream_failed`; HTTP success alone does not mean generation succeeded. Insufficient credits returns HTTP 402 / `ai_insufficient_credits` before any provider call.

**Keep returned text locally if needed.** Prompts and results are not persisted on the server. Replaying a successful request ID returns `succeeded` without `text`; a refunded request ID remains refunded. The same ID plus a different model/messages returns `ai_idempotency_conflict`. A timeout must first be resolved through the status endpoint or the original request ID; never silently create a new request ID and bill again. To intentionally retry a terminal refunded generation, create a new ID with user intent. A rare DB-success / client-disconnect gap may leave a succeeded charge without a delivered response; status still reports the charge, and a developer can issue a clearly audited adjustment after review. No implementation claims atomic delivery across MySQL, the upstream and the client.

## Administration and audit

| Permission | Operations |
| --- | --- |
| Administrator | Read public model metadata/status and settings; update model display name/enabled only |
| Developer | Create model; edit upstream/protocol/provider-model/alias/price/output bound; retire model; configure daily reward and default model; query and adjust individual credit wallets |

Routes under `/api/v1/admin/ai/`: GET `models`, GET `settings`, PATCH `models/{id}` (administrator fields only unless developer).

Developer routes under `/api/v1/developer/ai/`: GET/POST `models`, PATCH `models/{id}`, POST `models/{id}/retire`, GET/PATCH `settings`, GET/POST `users/{userId}/credits`.

Settings PATCH accepts `daily_checkin_reward` (0..1000000 integer) and `default_model_id` (enabled model UUID or null). Credit POST accepts `{request_id,delta,reason}`. A nonzero integer `delta` is bounded by the 1000000000-credit wallet limit. The adjustment ID is scoped to the target account and replay must match the same actor/delta/reason. Debit cannot use already reserved credits. All privileged changes use explicit target audit records; balances, request IDs and field names are recorded without provider keys, prompts, outputs, URLs or key aliases in audit details. Adjustment reason is also visible in the target user's ledger: write an appropriate user-visible reason.

Deleting a model is a soft retirement; referenced models/requests/ledger entries remain for reconciliation. Settings and model metadata are not a key manager: change actual provider credentials only in private server environment. Raw keys cannot be created/read through these APIs, even by a developer.

## Atomicity and crash recovery

For each wallet all mutations acquire the same InnoDB wallet row lock before requests/checkins/ledger. The server stores available and reserved credits separately; available plus reserved is capped, protecting future refund headroom. Reservation inserts a request and a single negative ledger row in the same transaction. A random internal claim prevents any second dispatch. Provider I/O occurs outside database transactions. Success releases reserved credits; failure appends a single matching refund and restores the available balance atomically. Unique `(user_id,checkin_date)`, `(user_id,request_id)` and `(user_id,kind,operation_id)` constraints enforce retries even under concurrent PHP workers. If an insertion fails, the entire wallet mutation rolls back.

A 180-second lease bounds `reserved`/`running`. Cron refunds expired requests exactly once; a late success cannot charge or deliver after the refund. There is deliberately no automatic provider resend: after an ambiguous provider timeout the provider may have done billable work even though the user's credits were refunded. Operators need provider spending limits and monitoring for that unavoidable external-cost risk.

The existing cleanup script must call `api_ai_reconcile_expired()` after creating the configured PDO connection and requiring `src/Ai.php` (the owning backend agent/parent handles this integration). Run reconciliation **every minute**, in bounded batches until fewer than the batch size are returned, with a small per-run batch count. It must not delete ledger/request rows. The user's balance/checkin/reserve/status paths also perform bounded recovery of their own stale requests, but this is supplemental to cron.

Example addition to a private CLI cleanup script:

```php
require_once dirname(__DIR__).'/src/Ai.php';
for ($batch = 0; $batch < 10; ++$batch) {
    if (api_ai_reconcile_expired(100) < 100) break;
}
```

Set the DB session timezone UTC in CLI just as the HTTP boot does. Check virtual-host capabilities: PHP 8.2+, PDO MySQL, mbstring, cURL with HTTPS/TLS verification, public DNS, environment access, MySQL/MariaDB InnoDB CHECK/trigger support and one-minute CLI cron. If cron is unavailable, do not promise unattended recovery to dormant users.

## Tests without live AI

```sh
php -l backend/src/Ai.php
php -l backend/public/ai-console.php
php backend/tests/ai_protocols.php
```

`ai_protocols.php` is entirely offline and checks four protocol builders/parsers, key/URL validation, reserved-address rejection and mixed DNS answers through an injected resolver.

Real MySQL tests need a **dedicated empty database** named `xingchen_ai_test_<suffix>` or `xingchen_backend_test_ai<suffix>`. Use a test database account capable of applying the migrations and creating the intentional failure trigger. The test refuses other database names and nonempty databases without its own marker. It never resets the auth agent's shared test database. Fixture rows are intentionally retained so the immutable ledger stays immutable.

```sh
XINGCHEN_AI_TEST_DSN='mysql:unix_socket=/tmp/xingchen-mysql.sock;dbname=xingchen_ai_test_round1;charset=utf8mb4' \
XINGCHEN_TEST_USER=root \
XINGCHEN_TEST_PASSWORD='' \
php backend/tests/ai_mysql.php
```

Parallel PHP subprocesses use independent PDO connections to exercise real InnoDB locks: concurrent daily claims, simultaneous same-ID reservation, different-ID double-spend, and finalize/refund race. Tests also cover snapshot pricing, failure rollback via an actual SQL trigger, ledger immutability, reserved refund headroom at maximum balance, developer-only adjustments, audit targets, public/admin key redaction, cross-user status access and model retirement. Fake provider callbacks only return local test strings or throw; there are no live calls. The suite requires `proc_open` in the CLI test environment. Do not execute it against a deployed database.

`ai-console.php` should also have its rendered JavaScript syntax checked. Browser interaction is not claimed by the PHP/MySQL tests. Before release, manually verify the same-tab login flow, administrator restrictions, model create/edit/retire, rewards/default configuration, and an adjustment retry after interrupted response using a local test backend; keep live provider calls disabled during that check.
