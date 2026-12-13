<?php
declare(strict_types=1);
require_once __DIR__.'/ai_support.php';

try {
    if (($argv[1] ?? '') === '--worker') {
        global $DB;
        $payload = json_decode(base64_decode($argv[2] ?? '', true) ?: '', true, 32, JSON_THROW_ON_ERROR);
        $DB = ai_test_connect(); ai_test_context(); $_SERVER['HTTP_AUTHORIZATION'] = 'Bearer '.$payload['token'];
        ai_test_until((int)$payload['start_ms']);
        try {
            $result = match ($payload['op']) {
                'checkin' => api_ai_checkin(),
                'reserve' => api_ai_reserve($payload['request']),
                'finish' => api_ai_finish($payload['user_id'], $payload['request_id'], $payload['claim'], (bool)$payload['success']),
                'reconcile' => ['count' => api_ai_reconcile_expired(500)],
                default => throw new RuntimeException('Unknown AI worker operation'),
            };
            // Never serialize private model snapshots or messages out of worker results.
            if (isset($result['response'])) $result = ['dispatch' => $result['dispatch'], 'response' => $result['response']];
            echo json_encode(['ok' => true, 'result' => $result], JSON_THROW_ON_ERROR);
        } catch (ApiProblem $error) { echo json_encode(['ok' => false, 'error' => $error->error], JSON_THROW_ON_ERROR); }
        exit;
    }

    global $DB; $DB = ai_test_connect(); ai_test_initialize($DB); ai_test_context();
    $developer = ai_test_user('developer'); $admin = ai_test_user('admin'); $user = ai_test_user(); $other = ai_test_user();
    $modelId = ai_test_model($developer, 3);

    // Daily claims use UTC_DATE() on MySQL; client-controlled dates/rewards are rejected.
    ai_test_login($developer); api_ai_settings_update(['daily_checkin_reward' => 7, 'default_model_id' => $modelId]);
    ai_test_login($user); ai_test_problem('invalid_ai_field', fn() => api_ai_checkin(['date' => '2999-01-01']));
    $start = (int)round(microtime(true) * 1000) + 400;
    $jobs = []; for ($i = 0; $i < 8; ++$i) $jobs[] = ai_test_spawn(['op' => 'checkin', 'token' => $user['token'], 'start_ms' => $start]);
    $claimed = 0; foreach ($jobs as $job) { $r = ai_test_collect($job); ai_test_assert($r['ok'], 'Concurrent checkin error'); $claimed += $r['result']['credited'] ? 1 : 0; }
    ai_test_assert($claimed === 1 && ai_test_wallet($user['id'])['balance'] === 7, 'Only one daily checkin reward');
    $date = (string)$DB->query('SELECT UTC_DATE()')->fetchColumn();
    ai_test_assert(ai_test_count('ai_daily_checkins', 'user_id=? AND checkin_date=?', [$user['id'], $date]) === 1, 'Unique server UTC date');
    ai_test_assert(ai_test_count('ai_credit_ledger', "user_id=? AND kind='checkin'", [$user['id']]) === 1, 'Single checkin ledger entry');
    ai_test_login($developer); api_ai_settings_update(['daily_checkin_reward' => 123]); ai_test_login($user);
    $repeat = api_ai_checkin(); ai_test_assert(!$repeat['credited'] && $repeat['reward_credits'] === 7, 'Reward change cannot replay today');
    $summary = api_ai_credit_summary(); ai_test_assert($summary['server_date_utc'] === $date && $summary['checkin_reward'] === 123 && $summary['today_reward_credits'] === 7, 'Summary distinguishes reward snapshot');
    ai_test_invariant($user['id']);
    echo "PASS concurrent server-UTC daily checkin\n";

    // Same idempotency key, simultaneous requests: one reservation and one eventual claim only.
    $request = ai_test_request($modelId); $start = (int)round(microtime(true) * 1000) + 400; $jobs = [];
    for ($i = 0; $i < 8; ++$i) $jobs[] = ai_test_spawn(['op' => 'reserve', 'token' => $user['token'], 'request' => $request, 'start_ms' => $start]);
    $dispatches = 0; foreach ($jobs as $job) { $r = ai_test_collect($job); ai_test_assert($r['ok'], 'Concurrent reserve error'); $dispatches += $r['result']['dispatch'] ? 1 : 0; }
    ai_test_assert($dispatches === 1, 'Only one request dispatch reservation');
    ai_test_assert(ai_test_count('ai_credit_ledger', "user_id=? AND kind='reserve' AND operation_id=?", [$user['id'], $request['request_id']]) === 1, 'One debit for request id');
    ai_test_assert(ai_test_wallet($user['id']) === ['balance' => 4, 'reserved_credits' => 3], 'Fixed integer request price reserved');
    ai_test_login($user); $claim = api_ai_claim($user['id'], $request['request_id']); ai_test_assert(is_string($claim), 'Claim acquired');
    ai_test_assert(api_ai_claim($user['id'], $request['request_id']) === null, 'No repeat provider dispatch');
    $changed = $request; $changed['messages'][1]['content'] = 'Changed'; ai_test_problem('ai_idempotency_conflict', fn() => api_ai_reserve($changed));
    $finished = api_ai_finish($user['id'], $request['request_id'], $claim, true); ai_test_assert($finished['status'] === 'succeeded', 'Success finalizes reserve');
    api_ai_finish($user['id'], $request['request_id'], $claim, false); ai_test_assert(ai_test_wallet($user['id']) === ['balance' => 4, 'reserved_credits' => 0], 'A late failure cannot refund succeeded call');
    $replay = api_ai_generate($request, static function (): never { throw new RuntimeException('Provider must not be called on replay'); });
    ai_test_assert($replay['status'] === 'succeeded' && $replay['replayed'] && !isset($replay['text']), 'Successful retry queries status without retaining response');
    ai_test_invariant($user['id']);
    echo "PASS idempotent reservation, immutable price and exactly one dispatch\n";

    // Provider failure and invalid/oversized success payload both refund once without leaking errors.
    $failure = api_ai_generate(ai_test_request($modelId), static function (): never { throw new RuntimeException('secret-test-provider-error https://private/'); });
    ai_test_assert($failure['status'] === 'refunded' && $failure['failure_code'] === 'upstream_failed' && !str_contains(json_encode($failure), 'secret-test'), 'Provider failure redacted and refunded');
    ai_test_assert(ai_test_wallet($user['id']) === ['balance' => 4, 'reserved_credits' => 0], 'Failure net zero charge');
    $oversize = api_ai_generate(ai_test_request($modelId), static fn(): string => str_repeat('x', AI_MAX_TEXT_BYTES + 1)); ai_test_assert($oversize['status'] === 'refunded', 'Oversized result refunded');
    ai_test_assert(ai_test_wallet($user['id'])['balance'] === 4, 'Oversized result net zero charge');
    $textResult = api_ai_generate(ai_test_request($modelId), static fn(): string => 'Offline fake provider answer');
    ai_test_assert($textResult['status'] === 'succeeded' && $textResult['text'] === 'Offline fake provider answer' && $textResult['price_credits'] === 3, 'Fixed request price output');
    ai_test_assert(ai_test_wallet($user['id'])['balance'] === 1, 'Success charges exactly once'); ai_test_invariant($user['id']);
    echo "PASS provider failure refund, output bounds and no error/secret exposure\n";

    // Different request IDs must not overspend a shared wallet under contention.
    $spender = ai_test_user(); ai_test_fund($developer, $spender, 5); $start = (int)round(microtime(true) * 1000) + 400; $jobs = []; $spendRequests = [];
    for ($i = 0; $i < 8; ++$i) { $r = ai_test_request($modelId); $spendRequests[] = $r; $jobs[] = ai_test_spawn(['op' => 'reserve', 'token' => $spender['token'], 'request' => $r, 'start_ms' => $start]); }
    $accepted = 0; $insufficient = 0;
    foreach ($jobs as $job) { $r = ai_test_collect($job); if ($r['ok']) ++$accepted; elseif ($r['error'] === 'ai_insufficient_credits') ++$insufficient; else throw new RuntimeException('Unexpected spend error '.$r['error']); }
    ai_test_assert($accepted === 1 && $insufficient === 7 && ai_test_wallet($spender['id']) === ['balance' => 2, 'reserved_credits' => 3], 'Concurrent double spend prevented'); ai_test_invariant($spender['id']);
    echo "PASS real InnoDB concurrent double-spend prevention\n";

    // Crash recovery: reserved and running requests expire; replay never sends provider again.
    $q = $DB->prepare("UPDATE ai_requests SET lease_expires_at=DATE_SUB(UTC_TIMESTAMP(),INTERVAL 1 SECOND) WHERE user_id=? AND status='reserved'"); $q->execute([$spender['id']]);
    ai_test_assert(api_ai_reconcile_expired(500) >= 1, 'Crash reservation reconciled'); ai_test_assert(api_ai_reconcile_expired(500) === 0, 'Recovery idempotent');
    ai_test_assert(ai_test_wallet($spender['id']) === ['balance' => 5, 'reserved_credits' => 0], 'Crash refunds available credits');
    ai_test_login($spender);
    // Rejected siblings have no reservation; select the actual terminal request, regardless of race order.
    $q = $DB->prepare("SELECT request_id FROM ai_requests WHERE user_id=? AND status='refunded' LIMIT 1"); $q->execute([$spender['id']]); $expiredId = $q->fetchColumn();
    $expiredBody = null; foreach ($spendRequests as $r) if ($r['request_id'] === $expiredId) $expiredBody = $r;
    ai_test_assert(is_array($expiredBody), 'Expired request identified'); $expiredReplay = api_ai_generate($expiredBody, static function (): never { throw new RuntimeException('Must not retry expired provider dispatch'); });
    ai_test_assert($expiredReplay['status'] === 'refunded', 'Expired request replay is terminal');
    $running = api_ai_reserve(ai_test_request($modelId)); $runningClaim = api_ai_claim($spender['id'], $running['request_id']);
    $DB->prepare('UPDATE ai_requests SET lease_expires_at=DATE_SUB(UTC_TIMESTAMP(),INTERVAL 1 SECOND) WHERE user_id=? AND request_id=?')->execute([$spender['id'], $running['request_id']]);
    $start = (int)round(microtime(true) * 1000) + 400;
    $jobs = [ai_test_spawn(['op' => 'finish', 'token' => $spender['token'], 'user_id' => $spender['id'], 'request_id' => $running['request_id'], 'claim' => $runningClaim, 'success' => true, 'start_ms' => $start]), ai_test_spawn(['op' => 'reconcile', 'token' => $spender['token'], 'start_ms' => $start])];
    foreach ($jobs as $job) ai_test_assert(ai_test_collect($job)['ok'], 'Finish/reconcile race error');
    ai_test_login($spender); $state = api_ai_request_status($running['request_id']); ai_test_assert($state['status'] === 'refunded' && ai_test_wallet($spender['id'])['reserved_credits'] === 0, 'Late success cannot spend refunded credits');
    ai_test_assert(ai_test_count('ai_credit_ledger', "user_id=? AND kind='refund' AND operation_id=?", [$spender['id'], $running['request_id']]) === 1, 'Refund occurs exactly once'); ai_test_invariant($spender['id']);
    echo "PASS crash reconciliation and late-success/refund race\n";

    // An INSERT error after debit must roll back balance, reservation and ledger as one transaction.
    $rollbackUser = ai_test_user(); ai_test_fund($developer, $rollbackUser, 10); ai_test_login($rollbackUser); $rollbackRequest = ai_test_request($modelId);
    $DB->exec("CREATE TRIGGER ai_test_fail_ledger BEFORE INSERT ON ai_credit_ledger FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Intentional AI test rollback'");
    try { api_ai_reserve($rollbackRequest); throw new RuntimeException('Expected ledger SQL failure'); }
    catch (PDOException $expected) { }
    finally { $DB->exec('DROP TRIGGER ai_test_fail_ledger'); }
    ai_test_assert(ai_test_wallet($rollbackUser['id']) === ['balance' => 10, 'reserved_credits' => 0] && ai_test_count('ai_requests', 'user_id=?', [$rollbackUser['id']]) === 0, 'Rollback leaves no partial debit');
    ai_test_invariant($rollbackUser['id']);
    echo "PASS SQL failure rollback of balance/request/ledger\n";

    // Model revision is a snapshot: a price change cannot alter an existing reservation.
    $fixed = api_ai_reserve(ai_test_request($modelId)); ai_test_login($developer); api_ai_model_update($modelId, ['price_credits' => 8]); ai_test_login($rollbackUser);
    $fixedClaim = api_ai_claim($rollbackUser['id'], $fixed['request_id']); $fixedDone = api_ai_finish($rollbackUser['id'], $fixed['request_id'], $fixedClaim, true);
    ai_test_assert($fixedDone['price_credits'] === 3 && ai_test_wallet($rollbackUser['id'])['balance'] === 7, 'Reserved price remains fixed across model update');
    ai_test_login($developer); api_ai_model_update($modelId, ['price_credits' => 3]);
    echo "PASS fixed per-request price across live model configuration change\n";

    // RBAC, audit targets, adjustment idempotency and fail-closed balances.
    ai_test_login($admin); ai_test_problem('forbidden', fn() => api_ai_model_create(ai_test_model_body()));
    ai_test_problem('invalid_ai_field', fn() => api_ai_model_update($modelId, ['price_credits' => 0]));
    api_ai_model_update($modelId, ['name' => 'Admin may edit display name', 'enabled' => true]);
    ai_test_problem('forbidden', fn() => api_ai_settings_update(['daily_checkin_reward' => 999]));
    ai_test_problem('forbidden', fn() => api_ai_user_credits($other['id']));
    ai_test_problem('forbidden', fn() => api_ai_adjust_credits($other['id'], ['request_id' => api_uuid(), 'delta' => 10, 'reason' => 'Unauthorized']));
    ai_test_login($developer); $adjustId = api_uuid(); $adjustBody = ['request_id' => $adjustId, 'delta' => 9, 'reason' => 'Explicit credit review'];
    api_ai_adjust_credits($other['id'], $adjustBody); $twice = api_ai_adjust_credits($other['id'], $adjustBody); ai_test_assert($twice['replayed'] && $twice['balance'] === 9, 'Adjustment idempotent');
    ai_test_assert(api_ai_user_credits($other['id'])['balance'] === 9, 'Developer can query target credits with audit');
    ai_test_problem('ai_idempotency_conflict', fn() => api_ai_adjust_credits($other['id'], array_replace($adjustBody, ['delta' => 10])));
    ai_test_problem('ai_insufficient_credits', fn() => api_ai_adjust_credits($other['id'], ['request_id' => api_uuid(), 'delta' => -10, 'reason' => 'Must not underflow']));
    ai_test_assert(ai_test_count('admin_audit_events', "actor_id=? AND action='ai_credit_adjustment' AND target_type='user' AND target_id=? AND outcome='allowed'", [$developer['id'], $other['id']]) >= 2, 'Explicit adjustment audit target');
    ai_test_assert(ai_test_count('admin_audit_events', "actor_id=? AND action='ai_credit_adjustment' AND target_id=? AND outcome='denied'", [$admin['id'], $other['id']]) === 1, 'Denied adjustment audited'); ai_test_invariant($other['id']);
    echo "PASS developer-only balance adjustment and target audit\n";

    // Immutable ledger guards and reserved headroom keep refunds safe at the credit ceiling.
    $ceiling = ai_test_user(); ai_test_fund($developer, $ceiling, AI_CREDIT_LIMIT); ai_test_login($ceiling); $ceilingRequest = api_ai_reserve(ai_test_request($modelId));
    ai_test_login($developer); ai_test_problem('ai_balance_limit', fn() => api_ai_adjust_credits($ceiling['id'], ['request_id' => api_uuid(), 'delta' => 1, 'reason' => 'Reserved headroom protected']));
    ai_test_login($ceiling); $ceilingClaim = api_ai_claim($ceiling['id'], $ceilingRequest['request_id']); api_ai_finish($ceiling['id'], $ceilingRequest['request_id'], $ceilingClaim, false);
    ai_test_assert(ai_test_wallet($ceiling['id']) === ['balance' => AI_CREDIT_LIMIT, 'reserved_credits' => 0], 'Refund safe at balance ceiling');
    foreach (['UPDATE ai_credit_ledger SET delta=delta WHERE user_id=?', 'DELETE FROM ai_credit_ledger WHERE user_id=?'] as $sql) {
        try { $DB->prepare($sql)->execute([$ceiling['id']]); throw new RuntimeException('Ledger mutation must be denied'); } catch (PDOException $expected) { }
    }
    ai_test_invariant($ceiling['id']); echo "PASS append-only ledger and credit ceiling refund safety\n";

    // No secret aliases/URLs in user model output; server-only env key never appears in any admin response.
    ai_test_login($user); $public = json_encode(api_ai_models(), JSON_THROW_ON_ERROR); ai_test_assert(!str_contains($public, 'safe.example') && !str_contains($public, 'test_provider'), 'Public model config minimizes exposure');
    ai_test_login($admin); $adminModels = json_encode(api_ai_admin_models(), JSON_THROW_ON_ERROR); ai_test_assert(!str_contains($adminModels, 'safe.example') && !str_contains($adminModels, 'test_provider'), 'Admin sees no endpoint or key alias');
    ai_test_login($developer); $developerModels = json_encode(api_ai_admin_models(), JSON_THROW_ON_ERROR); ai_test_assert(str_contains($developerModels, 'test_provider') && !str_contains($developerModels, 'test-only-do-not-send'), 'Developer references aliases without receiving keys');
    ai_test_login($other); ai_test_problem('ai_request_not_found', fn() => api_ai_request_status($request['request_id']));
    ai_test_login($developer); api_ai_model_retire($modelId); ai_test_login($user); ai_test_problem('ai_model_unavailable', fn() => api_ai_reserve(ai_test_request($modelId)));
    echo "PASS RBAC config secrecy, cross-user status isolation and model retirement\n";
    echo "AI MYSQL TESTS PASSED (no live AI calls; fixtures intentionally retained in dedicated test database)\n";
} catch (Throwable $error) {
    fwrite(STDERR, 'AI TEST FAILURE: '.get_class($error).': '.$error->getMessage()."\n".$error->getTraceAsString()."\n"); exit(1);
}
