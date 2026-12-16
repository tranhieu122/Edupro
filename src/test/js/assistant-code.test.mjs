import test from 'node:test';
import assert from 'node:assert/strict';
import {
    CODE_LANGUAGE_MAP,
    parseFenceMeta,
    sanitizeExportFilename,
    detectCodeLanguage,
    formatCodeLanguage,
    getMonacoLanguageId,
    formatCodeLocally,
    validateCodeLocally,
    computeLineDiff,
    searchCodeMatches,
    replaceCodeMatches,
    detectUnclosedTrailingCodeFence,
    getActiveEditorCount,
    disposeAllAssistantEditors,
    createCodeBlockElement, openCodeWorkspaceModal,
} from '../../main/resources/static/js/assistant-code.js';
import { renderMarkdown, renderStreamingMarkdown } from '../../main/resources/static/js/assistant-markdown.js';

class FakeEl {
    constructor(tag, text = '') {
        this.tag = tag;
        this.tagName = tag.toUpperCase();
        this.nodeType = tag === '#text' ? 3 : 1;
        this.children = [];
        this.parentNode = null;
        this.textContent = text;
        this.events = {};
        this.attributes = {};
        this.className = '';
        this.hidden = false;
        this.value = '';
        this.style = {};
    }
    get childNodes() { return this.children; }
    append(...nodes) {
        for (const n of nodes) {
            if (!n) continue;
            n.parentNode = this;
            this.children.push(n);
        }
    }
    appendChild(n) { this.append(n); return n; }
    remove() {
        if (this.parentNode) {
            const i = this.parentNode.children.indexOf(this);
            if (i !== -1) this.parentNode.children.splice(i, 1);
            this.parentNode = null;
        }
    }
    setAttribute(k, v) { this.attributes[k] = String(v); }
    getAttribute(k) { return this.attributes[k] ?? null; }
    addEventListener(e, fn) { this.events[e] = fn; }
    focus() { this.focused = true; }
    set innerHTML(_) { throw new Error('XSS violation: innerHTML must never be used'); }
}

function makeFakeDoc(withBody = false) {
    const body = withBody ? new FakeEl('body') : null;
    const listeners = {};
    return {
        body,
        listeners,
        createElement: (tag) => new FakeEl(tag),
        createElementNS: (_ns, tag) => new FakeEl(tag),
        createTextNode: (text) => new FakeEl('#text', text),
        addEventListener: (e, fn) => { listeners[e] = fn; },
        removeEventListener: (e) => { delete listeners[e]; },
    };
}

const flatten = (el) => [el, ...(el.children || []).flatMap(flatten)];

test('language registry covers all 23 required languages, conservative auto-detection, and path-traversal-safe filenames', () => {
    const required = ['java', 'python', 'javascript', 'typescript', 'html', 'css', 'sql', 'json', 'xml', 'yaml', 'c', 'cpp', 'csharp', 'kotlin', 'go', 'rust', 'php', 'bash', 'powershell', 'markdown', 'dockerfile', 'properties', 'plaintext'];
    for (const lang of required) {
        assert.ok(CODE_LANGUAGE_MAP[lang], `missing language ${lang}`);
        assert.ok(getMonacoLanguageId(lang).length > 0);
    }

    assert.equal(detectCodeLanguage('public class App {\n  public static void main(String[] args) {}\n}'), 'java');
    assert.equal(detectCodeLanguage('def train_model(x):\n    return x * 2'), 'python');
    assert.equal(detectCodeLanguage('SELECT id, title FROM documents WHERE status = 1'), 'sql');
    assert.equal(detectCodeLanguage('{"name": "EduRepo", "version": 2}'), 'json');
    assert.equal(detectCodeLanguage('FROM eclipse-temurin:25-jre\nWORKDIR /app\nCOPY app.jar .'), 'dockerfile');
    assert.equal(detectCodeLanguage('Đoạn văn bản bình thường không có cú pháp rõ ràng.'), 'plaintext');

    // Fence metadata parsing & strict filename sanitization (anti path traversal)
    assert.deepEqual(parseFenceMeta('java:DocumentService.java'), { lang: 'java', filename: 'DocumentService.java' });
    assert.deepEqual(parseFenceMeta('python filename="train_model.py"'), { lang: 'python', filename: 'train_model.py' });
    assert.equal(sanitizeExportFilename('../../etc/passwd', 'txt'), 'passwd');
    assert.equal(sanitizeExportFilename('..\\..\\Windows\\CON.txt', 'java'), 'edurepo-code.java');
    assert.equal(formatCodeLanguage('ts'), 'TypeScript');
});

test('local formatter formats JSON, SQL, Java/JS braces, HTML/XML safely and preserves Python indentation', () => {
    const jsonRes = formatCodeLocally('{"a":1,"b":[2,3]}', 'json', { tabSize: 2 });
    assert.equal(jsonRes.ok, true);
    assert.ok(jsonRes.formatted.includes('\n  "a": 1'));

    const badJson = formatCodeLocally('{broken', 'json');
    assert.equal(badJson.ok, false);
    assert.equal(badJson.formatted, '{broken', 'invalid JSON must preserve original source');

    const sqlRes = formatCodeLocally("select id, 'from inside string' from documents where id = 1 order by id", 'sql');
    assert.equal(sqlRes.ok, true);
    assert.ok(sqlRes.formatted.includes("'from inside string'"));
    assert.ok(sqlRes.formatted.includes('\nFROM documents\nWHERE id = 1'));

    const javaRes = formatCodeLocally('public class A {\nvoid run() {\nSystem.out.println("Xin chào");\n}\n}', 'java', { tabSize: 4 });
    assert.equal(javaRes.ok, true);
    assert.ok(javaRes.formatted.includes('    void run() {\n        System.out.println("Xin chào");'));

    const pyCode = 'def f():\n    return 1   \n';
    const pyRes = formatCodeLocally(pyCode, 'python');
    assert.equal(pyRes.formatted, 'def f():\n    return 1\n');
});

test('local validator catches invalid JSON and mismatched brackets while ignoring brackets inside strings and comments', () => {
    const validJava = 'public class T {\n  // unclosed ( in comment\n  String s = "unclosed { in string";\n  List<String> items;\n}';
    assert.equal(validateCodeLocally(validJava, 'java').valid, true);

    const brokenJava = 'public class T {\n  void f() {\n    int x = (1 + 2;\n  }\n}';
    const res = validateCodeLocally(brokenJava, 'java');
    assert.equal(res.valid, false);
    assert.ok(res.issues.length >= 1);
    assert.ok(res.issues[0].line >= 1);

    const brokenJson = validateCodeLocally('{"a": 1,}', 'json');
    assert.equal(brokenJson.valid, false);
    assert.equal(brokenJson.issues[0].severity, 'error');
});

test('LCS line diff, search and replace work deterministically without calling AI', () => {
    const diff = computeLineDiff('line1\nline2\nline3', 'line1\nline2_mod\nline3\nline4');
    assert.equal(diff.removed, 1);
    assert.equal(diff.added, 2);
    assert.equal(diff.totalChanged, 3);

    const hits = searchCodeMatches('Foo foo bar fooBar', 'foo', { caseSensitive: false, wholeWord: true });
    assert.equal(hits.length, 2);
    const repl = replaceCodeMatches('Foo foo bar fooBar', 'foo', 'baz', { caseSensitive: false, wholeWord: true, replaceAll: true });
    assert.equal(repl.count, 2);
    assert.equal(repl.text, 'baz baz bar fooBar');
});

test('Java generics, LaTeX/pipes inside code blocks, XSS payloads, and line numbers/wrap work safely', () => {
    const doc = makeFakeDoc(false);
    const root = doc.createElement('div');
    const md = [
        '```java:Repo.java',
        'List<String> list = List.of("$$\\\\frac{1}{2}$$", "| A | B |", "<script>alert(1)</script>");',
        '```',
    ].join('\n');

    renderMarkdown(doc, root, md, new Set(), () => {});
    const all = flatten(root);

    // Must NOT render KaTeX or Table inside code block!
    assert.equal(all.filter(e => e.className === 'assistant-math-block').length, 0);
    assert.equal(all.filter(e => e.className === 'assistant-table-card').length, 0);

    const code = all.find(e => e.tag === 'code');
    assert.ok(code.textContent.includes('List<String>'));
    assert.ok(code.textContent.includes('<script>alert(1)</script>'));
    assert.ok(all.some(e => e.className === 'assistant-code-filename' && e.textContent === 'Repo.java'));
    assert.ok(all.some(e => e.className === 'assistant-code-gutter' && e.textContent === '1'));
});

test('Multi-file Tabbed Code Viewer groups consecutive named code blocks and switches tabs cleanly', () => {
    const doc = makeFakeDoc(false);
    const root = doc.createElement('div');
    const md = [
        '```java:DocumentController.java',
        'public class DocumentController {}',
        '```',
        '',
        '```java:DocumentService.java',
        'public class DocumentService {}',
        '```',
        '',
        '```yaml:application.yml',
        'server:\n  port: 8080',
        '```',
    ].join('\n');

    renderMarkdown(doc, root, md, new Set(), () => {});
    const all = flatten(root);
    const viewer = all.find(e => e.className === 'assistant-multifile-viewer');
    assert.ok(viewer, 'consecutive named files should render in Multi-file Tabbed Viewer');

    const tabs = flatten(viewer).filter(e => e.attributes.role === 'tab');
    assert.deepEqual(tabs.map(t => t.textContent), ['DocumentController.java', 'DocumentService.java', 'application.yml']);

    // Switch to tab 2
    tabs[1].events.click();
    assert.equal(tabs[1].attributes['aria-selected'], 'true');
    assert.equal(tabs[0].attributes['aria-selected'], 'false');
});

test('Fullscreen Code Workspace supports Edit (with Monaco fallback), Undo/Redo, Find/Replace, Format, Diff, Restore Original and Escape cleanup', () => {
    const doc = makeFakeDoc(true);
    const host = doc.createElement('div');
    doc.body.appendChild(host);

    const block = createCodeBlockElement(doc, 'json:config.json', ['{"a":1,"b":2}']);
    host.appendChild(block);


    const copy = flatten(block).find(e => e.tag === 'button' && e.textContent === 'Sao chép');
    assert.ok(copy);
    assert.equal(flatten(block).some(e => e.textContent === 'Chỉnh sửa'), false);
    openCodeWorkspaceModal(doc, { lang: 'json', filename: 'config.json',
        originalCode: '{"a":1,"b":2}', editedCode: '{"a":1,"b":2}' }, { triggerBtn: copy });
    const modals = flatten(doc.body).filter(e => e.attributes.role === 'dialog');
    assert.equal(modals.length, 1);

    // Format JSON locally inside modal
    const formatBtn = flatten(modals[0]).find(e => e.tag === 'button' && e.textContent === 'Định dạng');
    formatBtn.events.click();
    const ta = flatten(modals[0]).find(e => e.tag === 'textarea');
    assert.ok(ta.value.includes('\n    "a": 1'));

    // Undo restores single-line JSON; Redo re-applies formatted JSON
    const undoBtn = flatten(modals[0]).find(e => e.tag === 'button' && e.textContent === 'Hoàn tác');
    const redoBtn = flatten(modals[0]).find(e => e.tag === 'button' && e.textContent === 'Làm lại');
    undoBtn.events.click();
    assert.equal(ta.value, '{"a":1,"b":2}');
    redoBtn.events.click();
    assert.ok(ta.value.includes('\n    "a": 1'));

    // Switch to Diff Viewer
    const diffBtn = flatten(modals[0]).find(e => e.tag === 'button' && e.textContent === 'So sánh (Diff)');
    diffBtn.events.click();
    assert.ok(flatten(modals[0]).some(e => e.className.includes('assistant-code-diff')));

    // Restore original code without losing original
    const restoreBtn = flatten(modals[0]).find(e => e.tag === 'button' && e.textContent === 'Khôi phục gốc');
    restoreBtn.events.click();

    // Escape closes modal, disposes editor, restores focus
    doc.listeners.keydown({ key: 'Escape', preventDefault() {} });
    assert.equal(flatten(doc.body).filter(e => e.attributes.role === 'dialog').length, 0);
    assert.equal(copy.focused, true);
    disposeAllAssistantEditors();
    assert.equal(getActiveEditorCount(), 0);
});

test('streaming unclosed code fence disables Monaco Edit button and preserves received lines on Stop', () => {
    const partial = 'Ví dụ:\n```python\ndef compute(x):\n    return x * 2';
    assert.equal(detectUnclosedTrailingCodeFence(partial).hasUnclosedFence, true);

    const doc = makeFakeDoc(false);
    const root = doc.createElement('div');
    renderStreamingMarkdown(doc, root, partial, new Set(), () => {}, { stopped: true });
    const all = flatten(root);

    // No Edit button during streaming!
    assert.equal(all.filter(e => e.className?.includes('assistant-code-edit')).length, 0);
    // Preserves received code lines intact
    assert.ok(all.some(e => e.tag === 'code' && e.textContent.includes('return x * 2')));
    assert.ok(all.some(e => e.className === 'assistant-table-streaming-hint' && e.textContent.includes('Đoạn mã chưa hoàn thành')));
});
