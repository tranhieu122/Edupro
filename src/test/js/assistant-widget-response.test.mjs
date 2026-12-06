import test from 'node:test';
import assert from 'node:assert/strict';
import { readAssistantResponse, requestWithFreshSession } from '../../main/resources/static/js/assistant-widget-response.js';

test('widget reads Spring ProblemDetail JSON and preserves the 404 code', async () => {
    const response = new Response(JSON.stringify({ code: 'NOT_AVAILABLE', detail: 'Hội thoại không còn truy cập được.' }), {
        status: 404,
        headers: { 'Content-Type': 'application/problem+json;charset=UTF-8' }
    });
    await assert.rejects(readAssistantResponse(response), error =>
        error.status === 404 && error.code === 'NOT_AVAILABLE' && /Hội thoại/.test(error.message));
});

test('widget clears a stale session and resends once as a new conversation', async () => {
    const sent = [];
    let cleared = 0;
    const answer = await requestWithFreshSession(async sessionId => {
        sent.push(sessionId);
        if (sessionId) throw Object.assign(new Error('Expired'), { status: 404, code: 'NOT_AVAILABLE' });
        return { answer: 'OK', sessionId: 'new-session' };
    }, 'old-session', () => { cleared++; });
    assert.deepEqual(sent, ['old-session', null]);
    assert.equal(cleared, 1);
    assert.equal(answer.sessionId, 'new-session');
});

test('widget does not retry unrelated 404 responses', async () => {
    let calls = 0;
    await assert.rejects(requestWithFreshSession(async () => {
        calls++;
        throw Object.assign(new Error('Missing route'), { status: 404 });
    }, 'old-session', () => { throw new Error('Session must stay intact'); }), /Missing route/);
    assert.equal(calls, 1);
});
