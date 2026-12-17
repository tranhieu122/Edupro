import test from 'node:test';
import assert from 'node:assert/strict';
import { safeStorage, safeSessionStorage, getCsrfHeaders, fetchJsonSafe } from '../../main/resources/static/js/modules/core.js';

test('safeStorage and safeSessionStorage handle restricted/throwing storage cleanly', () => {
    const origWin = globalThis.window;
    globalThis.window = {
        localStorage: {
            getItem() { throw new Error('SecurityError'); },
            setItem() { throw new Error('QuotaExceededError'); },
            removeItem() { throw new Error('SecurityError'); }
        },
        sessionStorage: {
            getItem() { throw new Error('SecurityError'); },
            setItem() { throw new Error('QuotaExceededError'); },
            removeItem() { throw new Error('SecurityError'); }
        }
    };
    try {
        assert.equal(safeStorage.get('k'), null);
        assert.doesNotThrow(() => safeStorage.set('k', 'v'));
        assert.doesNotThrow(() => safeStorage.remove('k'));
        assert.equal(safeSessionStorage.get('k'), null);
        assert.doesNotThrow(() => safeSessionStorage.set('k', 'v'));
        assert.doesNotThrow(() => safeSessionStorage.remove('k'));
    } finally {
        globalThis.window = origWin;
    }
});

test('fetchJsonSafe injects CSRF on POST, parses JSON, and rejects HTML redirects or errors cleanly', async () => {
    const origFetch = globalThis.fetch;
    const origDoc = globalThis.document;

    globalThis.document = {
        querySelector(sel) {
            if (sel === 'meta[name="_csrf"]') return { getAttribute: () => 'csrf-tok-123' };
            if (sel === 'meta[name="_csrf_header"]') return { getAttribute: () => 'X-CSRF-TOKEN' };
            return null;
        }
    };

    try {
        assert.deepEqual(getCsrfHeaders(), { 'X-CSRF-TOKEN': 'csrf-tok-123' });

        // 1. POST injects X-CSRF-TOKEN and serializes JSON body
        let captured = null;
        globalThis.fetch = async (url, opts) => {
            captured = { url, opts };
            return {
                ok: true,
                status: 200,
                headers: { get: (k) => k.toLowerCase() === 'content-type' ? 'application/json;charset=UTF-8' : null },
                json: async () => ({ ok: true, id: 7 })
            };
        };
        const res = await fetchJsonSafe('/api/test', { method: 'POST', body: { hello: 'world' } });
        assert.deepEqual(res, { ok: true, id: 7 });
        assert.equal(captured.opts.headers['X-CSRF-TOKEN'], 'csrf-tok-123');
        assert.equal(captured.opts.headers['Content-Type'], 'application/json');
        assert.equal(captured.opts.body, '{"hello":"world"}');

        // 2. HTML redirect (expired session) rejects with NON_JSON_RESPONSE instead of SyntaxError
        globalThis.fetch = async () => ({
            ok: true,
            status: 200,
            headers: { get: () => 'text/html;charset=UTF-8' },
            json: async () => { throw new SyntaxError('Unexpected token <'); }
        });
        await assert.rejects(
            () => fetchJsonSafe('/api/protected'),
            (err) => err.code === 'NON_JSON_RESPONSE'
        );

        // 3. ProblemDetail JSON error preserves status and code
        globalThis.fetch = async () => ({
            ok: false,
            status: 403,
            headers: { get: () => 'application/problem+json' },
            json: async () => ({ detail: 'Không có quyền', code: 'ACCESS_DENIED' })
        });
        await assert.rejects(
            () => fetchJsonSafe('/api/admin/secret'),
            (err) => err.status === 403 && err.code === 'ACCESS_DENIED' && err.message === 'Không có quyền'
        );
    } finally {
        globalThis.fetch = origFetch;
        globalThis.document = origDoc;
    }
});
