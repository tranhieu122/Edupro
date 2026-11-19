import test from 'node:test';
import assert from 'node:assert/strict';
import {
    CHAT_SCOPES,
    isDocumentScope,
    requiresDocumentSession,
    resolveChatScope
} from '../../main/resources/static/js/assistant-scope.js';

test('no session and no document context uses global chat', () => {
    assert.equal(resolveChatScope({}), CHAT_SCOPES.GLOBAL);
});

test('a matching authenticated document session uses document chat', () => {
    const session = { id: 'session-15', documentId: 15, scopeType: 'SINGLE_DOCUMENT' };
    assert.equal(isDocumentScope(session, 15), true);
    assert.equal(resolveChatScope({ session, currentDocumentId: 15 }), CHAT_SCOPES.DOCUMENT);
});

test('a stale session cannot be reused after switching documents', () => {
    const session = { id: 'session-15', documentId: 15, scopeType: 'SINGLE_DOCUMENT' };
    assert.equal(isDocumentScope(session, 20), false);
    assert.equal(resolveChatScope({ session, currentDocumentId: 20 }), CHAT_SCOPES.GLOBAL);
    assert.equal(requiresDocumentSession({ session, currentDocumentId: 20 }), true);
});

test('document context without a session must create one before routing', () => {
    assert.equal(requiresDocumentSession({ currentDocumentId: 15 }), true);
    assert.equal(requiresDocumentSession({ privateFileToken: 'private', currentDocumentId: 15 }), false);
});

test('global history sessions never become document sessions', () => {
    const session = { id: 'global-history', documentId: 15, scopeType: 'GLOBAL_CORPUS' };
    assert.equal(isDocumentScope(session, 15), false);
    assert.equal(resolveChatScope({ session, currentDocumentId: null }), CHAT_SCOPES.GLOBAL);
});

test('private file token has priority over public and document scopes', () => {
    const session = { id: 'session-15', documentId: 15, scopeType: 'SINGLE_DOCUMENT' };
    assert.equal(resolveChatScope({ privateFileToken: 'private-token', session, currentDocumentId: 15 }),
        CHAT_SCOPES.PRIVATE_FILE);
});
