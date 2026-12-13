<?php
declare(strict_types=1);
require_once __DIR__.'/ai_support.php';

try {
    ai_test_context();
    $base = ai_test_model_body();
    foreach (['http://safe.example.invalid/v1', 'https://safe.example.invalid:8443/v1', 'https://safe.example.invalid@evil.example/v1', 'https://user:pass@safe.example.invalid/v1', 'https://safe.example.invalid/v1?key=secret', 'https://safe.example.invalid/v1#part', 'https://safe.example.invalid/v1/../x', 'https://safe.example.invalid/%2fprivate', 'https://127.0.0.1/v1', 'https://[::1]/v1', 'https://safe.example.invalid./v1', 'https://not-allowed.invalid/v1'] as $url) {
        try { api_ai_base_url($url); throw new RuntimeException('Expected upstream rejection: '.$url); }
        catch (ApiProblem $expected) { ai_test_assert(in_array($expected->error, ['invalid_ai_upstream', 'ai_upstream_denied'], true), 'Wrong URL rejection'); }
    }
    ai_test_assert(api_ai_base_url('https://safe.example.invalid/v1/') === 'https://safe.example.invalid/v1', 'Normalized exact-host HTTPS URL');
    ai_test_assert(api_ai_base_url('https://safe.example.invalid:443/v1') === 'https://safe.example.invalid/v1', 'Explicit HTTPS 443');
    ai_test_problem('invalid_ai_field', fn() => api_ai_messages([['role' => 'user', 'content' => 'x', 'image_url' => 'https://private/']]));
    ai_test_problem('invalid_ai_messages', fn() => api_ai_messages([['role' => 'assistant', 'content' => 'No user']]));
    ai_test_problem('invalid_ai_messages', fn() => api_ai_messages([['role' => 'user', 'content' => 'x'], ['role' => 'system', 'content' => 'late']]));
    ai_test_problem('ai_input_too_large', fn() => api_ai_messages([['role' => 'user', 'content' => str_repeat('x', 12001)]]));
    ai_test_problem('invalid_ai_field', fn() => api_ai_reserve(['request_id' => api_uuid(), 'model_id' => api_uuid(), 'messages' => [['role' => 'user', 'content' => 'x']], 'base_url' => 'https://private/']));
    ai_test_problem('invalid_ai_secret_alias', fn() => api_ai_secret_reference('unknown'));
    global $CONFIG; $CONFIG['ai_provider_keys']['raw'] = 'THIS_MUST_NOT_BE_A_DIRECT_KEY';
    ai_test_problem('invalid_ai_secret_alias', fn() => api_ai_secret_reference('raw'));
    ai_test_assert(api_ai_secret('test_provider') === 'test-only-do-not-send', 'Key resolves from environment alias');
    putenv('XINGCHEN_AI_TEST_FAKE_KEY=bad key');
    try { api_ai_secret('test_provider'); throw new LogicException('Whitespace-bearing key accepted'); } catch (RuntimeException $expected) { ai_test_assert(!$expected instanceof LogicException, 'Invalid key must fail'); }
    putenv('XINGCHEN_AI_TEST_FAKE_KEY=test-only-do-not-send');
    echo "PASS URL/key/input validation without network or database\n";

    foreach (['0.0.0.0','0.1.2.3','10.1.2.3','100.64.0.1','127.0.0.1','169.254.169.254','172.16.0.1','192.0.0.1','192.0.2.1','192.168.1.1','198.18.0.1','198.51.100.1','203.0.113.1','224.0.0.1','255.255.255.255','::','::1','::ffff:8.8.8.8','fc00::1','fe80::1','ff02::1','2001::1','2001:db8::1','2002:0808:0808::1','3fff::1'] as $ip) ai_test_assert(!api_ai_public_ip($ip), 'Reject private/reserved DNS address '.$ip);
    foreach (['8.8.8.8','1.1.1.1','2606:4700:4700::1111','2001:4860:4860::8888'] as $ip) ai_test_assert(api_ai_public_ip($ip), 'Allow public address '.$ip);
    $publicIp = api_ai_resolve_public('safe.example.invalid', static fn(): array => [['type' => 'A', 'ip' => '8.8.8.8']]); ai_test_assert($publicIp === '8.8.8.8', 'Public DNS is pinned');
    foreach ([[], [['ip' => '127.0.0.1']], [['ip' => '8.8.8.8'], ['ipv6' => '::1']], [['ip' => '8.8.8.8'], ['ip' => '169.254.169.254']]] as $records) {
        try { api_ai_resolve_public('safe.example.invalid', static fn(): array => $records); throw new LogicException('Mixed/private DNS accepted'); }
        catch (RuntimeException $expected) { ai_test_assert(!$expected instanceof LogicException, 'DNS must reject any private answer'); }
    }
    echo "PASS public-only DNS including mixed-answer and reserved IPv6 denial\n";

    $messages = api_ai_messages([['role' => 'system', 'content' => 'System instruction'], ['role' => 'user', 'content' => 'Question'], ['role' => 'assistant', 'content' => 'Previous answer'], ['role' => 'user', 'content' => 'Follow up']]);
    foreach (['openai_chat', 'openai_responses', 'anthropic', 'gemini'] as $protocol) {
        $model = array_replace($base, ['protocol' => $protocol]);
        if ($protocol === 'gemini') $model['base_url'] = 'https://generativelanguage.googleapis.com/v1beta';
        if ($protocol === 'anthropic') $model['base_url'] = 'https://api.anthropic.com/v1';
        $request = api_ai_provider_request($model, $messages); $body = $request['body'];
        ai_test_assert(!str_contains(json_encode($request), 'test-only-do-not-send') && !str_contains($request['url'], '?'), 'Provider request shape has no key/query');
        if ($protocol === 'openai_chat') ai_test_assert(str_ends_with($request['url'], '/chat/completions') && $body['max_tokens'] === 64 && $body['stream'] === false && $body['messages'] === $messages, 'OpenAI chat wire protocol');
        if ($protocol === 'openai_responses') ai_test_assert(str_ends_with($request['url'], '/responses') && $body['max_output_tokens'] === 64 && $body['store'] === false && $body['input'] === $messages, 'OpenAI responses wire protocol');
        if ($protocol === 'anthropic') ai_test_assert(str_ends_with($request['url'], '/messages') && $body['system'] === 'System instruction' && count($body['messages']) === 3 && $body['messages'][0]['role'] === 'user', 'Anthropic wire protocol');
        if ($protocol === 'gemini') ai_test_assert(str_ends_with($request['url'], '/models/test-model:generateContent') && $body['contents'][1]['role'] === 'model' && $body['systemInstruction']['parts'][0]['text'] === 'System instruction', 'Gemini wire protocol');
    }
    ai_test_assert(api_ai_provider_text('openai_chat', ['choices' => [['message' => ['content' => 'Chat text']]]]) === 'Chat text', 'Chat response parsing');
    $responsesExample = ['output' => [
        ['type' => 'reasoning', 'content' => [['type' => 'output_text', 'text' => 'Ignore reason']]],
        ['type' => 'message', 'content' => [['type' => 'output_text', 'text' => 'Response text']]],
    ]];
    ai_test_assert(api_ai_provider_text('openai_responses', $responsesExample) === 'Response text', 'Responses text only');
    ai_test_assert(api_ai_provider_text('anthropic', ['content' => [['type' => 'thinking', 'thinking' => 'Ignore thinking'], ['type' => 'text', 'text' => 'Anthropic text']]]) === 'Anthropic text', 'Anthropic text only');
    ai_test_assert(api_ai_provider_text('gemini', ['candidates' => [['content' => ['parts' => [['text' => 'Ignore thought', 'thought' => true], ['text' => 'Gemini text']]]]]]) === 'Gemini text', 'Gemini text only');
    foreach ([['openai_chat', []], ['openai_responses', ['output' => []]], ['anthropic', ['content' => [['type' => 'tool_use']]]], ['gemini', ['candidates' => []]],
        ['openai_chat', ['error' => ['message' => 'Provider failure'], 'choices' => [['message' => ['content' => 'Must not deliver']]]]],
        ['openai_responses', array_replace($responsesExample, ['status' => 'failed'])]] as [$protocol, $root]) {
        try { api_ai_provider_text($protocol, $root); throw new LogicException('Missing response text accepted'); }
        catch (RuntimeException $expected) { ai_test_assert(!$expected instanceof LogicException, 'Missing content must fail'); }
    }
    echo "PASS four fixed non-streaming text protocol builders/parsers\n";
    echo "AI PROTOCOL TESTS PASSED (no DNS resolution, cURL execution or live AI calls)\n";
} catch (Throwable $error) {
    fwrite(STDERR, 'AI PROTOCOL TEST FAILURE: '.get_class($error).': '.$error->getMessage()."\n".$error->getTraceAsString()."\n"); exit(1);
}
