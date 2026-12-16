/**
 * EduRepo Advanced Code Rendering & Interactive Code Editor 2.0 (Zero-API · Light Mode · XSS-Safe).
 * Two-Tier Architecture for Windows 16 GB RAM:
 * - Tier 1 (Default Lightweight Viewer): HTML <pre><code> + deterministic multi-language highlighter
 *   + line numbers + word wrap + folding + in-block search + local validation/formatting/diff + Blob export.
 *   Downloads 0 bytes of Monaco Editor when just reading code!
 * - Tier 2 (On-Demand Monaco Editor 0.58.0 Local AMD): lazy-loaded from /js/vendor/monaco/vs/ ONLY when
 *   user clicks Edit / Diff / Fullscreen Workspace. Bounded active instances + deterministic dispose().
 *
 * Security: ZERO eval(), ZERO new Function(), ZERO untrusted code execution, ZERO innerHTML on code content.
 */

import { createRichIcon, decorateButtonIcon, flashCopyFeedback } from './assistant-ui-icons.js';
import { bindImeSafeInput, closeActiveRichModal, getActiveRichModal, openManagedRichModal, toggleRichDropdown } from './assistant-modal-manager.js';

const CODE_COLLAPSE_THRESHOLD = 16;
const MAX_HIGHLIGHT_CHARS = 50_000;
const MAX_HIGHLIGHT_LINES = 800;
const MAX_SEARCH_LEN = 200;
const MAX_DIFF_LINES = 1200;
const MAX_ACTIVE_EDITORS = 2;

export const CODE_LANGUAGE_MAP = Object.freeze({
    java: { label: 'Java', monaco: 'java', ext: 'java' },
    py: { label: 'Python', monaco: 'python', ext: 'py' },
    python: { label: 'Python', monaco: 'python', ext: 'py' },
    js: { label: 'JavaScript', monaco: 'javascript', ext: 'js' },
    javascript: { label: 'JavaScript', monaco: 'javascript', ext: 'js' },
    ts: { label: 'TypeScript', monaco: 'typescript', ext: 'ts' },
    typescript: { label: 'TypeScript', monaco: 'typescript', ext: 'ts' },
    html: { label: 'HTML', monaco: 'html', ext: 'html' },
    css: { label: 'CSS', monaco: 'css', ext: 'css' },
    sql: { label: 'SQL', monaco: 'sql', ext: 'sql' },
    json: { label: 'JSON', monaco: 'json', ext: 'json' },
    xml: { label: 'XML', monaco: 'xml', ext: 'xml' },
    yaml: { label: 'YAML', monaco: 'yaml', ext: 'yaml' },
    yml: { label: 'YAML', monaco: 'yaml', ext: 'yaml' },
    c: { label: 'C', monaco: 'c', ext: 'c' },
    cpp: { label: 'C++', monaco: 'cpp', ext: 'cpp' },
    'c++': { label: 'C++', monaco: 'cpp', ext: 'cpp' },
    cs: { label: 'C#', monaco: 'csharp', ext: 'cs' },
    csharp: { label: 'C#', monaco: 'csharp', ext: 'cs' },
    kt: { label: 'Kotlin', monaco: 'kotlin', ext: 'kt' },
    kotlin: { label: 'Kotlin', monaco: 'kotlin', ext: 'kt' },
    go: { label: 'Go', monaco: 'go', ext: 'go' },
    rust: { label: 'Rust', monaco: 'rust', ext: 'rs' },
    rs: { label: 'Rust', monaco: 'rust', ext: 'rs' },
    php: { label: 'PHP', monaco: 'php', ext: 'php' },
    bash: { label: 'Bash', monaco: 'shell', ext: 'sh' },
    sh: { label: 'Shell', monaco: 'shell', ext: 'sh' },
    shell: { label: 'Shell', monaco: 'shell', ext: 'sh' },
    ps1: { label: 'PowerShell', monaco: 'powershell', ext: 'ps1' },
    powershell: { label: 'PowerShell', monaco: 'powershell', ext: 'ps1' },
    md: { label: 'Markdown', monaco: 'markdown', ext: 'md' },
    markdown: { label: 'Markdown', monaco: 'markdown', ext: 'md' },
    dockerfile: { label: 'Dockerfile', monaco: 'dockerfile', ext: 'Dockerfile' },
    docker: { label: 'Dockerfile', monaco: 'dockerfile', ext: 'Dockerfile' },
    properties: { label: 'Properties', monaco: 'ini', ext: 'properties' },
    ini: { label: 'Properties', monaco: 'ini', ext: 'ini' },
    mermaid: { label: 'Mermaid', monaco: 'plaintext', ext: 'mmd' },
    text: { label: 'Plain Text', monaco: 'plaintext', ext: 'txt' },
    txt: { label: 'Plain Text', monaco: 'plaintext', ext: 'txt' },
    plaintext: { label: 'Plain Text', monaco: 'plaintext', ext: 'txt' },
});

const TOKEN_RE = /(?<comment>\/\/[^\n]*|\/\*[\s\S]*?\*\/|<!--[\s\S]*?-->|--[^\n]*|#[^\n]*)|(?<string>"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|`(?:\\.|[^`\\])*`)|(?<annotation>@[A-Za-z_][A-Za-z0-9_]*)|(?<keyword>\b(?:public|private|protected|class|interface|enum|record|struct|trait|impl|fn|func|extends|implements|static|final|void|return|if|else|elif|for|while|do|switch|case|default|match|try|catch|finally|throw|throws|new|import|export|package|module|super|this|self|true|false|null|None|True|False|undefined|var|let|const|val|function|async|await|yield|from|def|lambda|pass|with|as|in|of|typeof|instanceof|SELECT|FROM|WHERE|JOIN|LEFT|RIGHT|INNER|OUTER|ON|GROUP|BY|ORDER|HAVING|LIMIT|OFFSET|INSERT|INTO|VALUES|UPDATE|SET|DELETE|CREATE|TABLE|ALTER|DROP|INDEX|AND|OR|NOT|IS|NULL|DISTINCT|COUNT|SUM|AVG|DESC|ASC|FROM|RUN|CMD|COPY|WORKDIR|EXPOSE|ENV|ENTRYPOINT)\b)|(?<fn>[A-Za-z_][A-Za-z0-9_]*(?=\s*\())|(?<type>\b[A-Z][A-Za-z0-9_]{1,}\b)|(?<number>\b(?:0x[0-9a-fA-F]+|\d+(?:\.\d+)?)\b)/g;

/**
 * Parses fenced code block info string into { lang, filename } safely.
 * Supports: `java`, `java:DocumentService.java`, `java filename="App.java"`, `python title=main.py`.
 */
export function parseFenceMeta(rawInfo) {
    const info = String(rawInfo || '').trim();
    if (!info) return { lang: '', filename: null };

    let lang = '';
    let filename = null;

    // Pattern 1: lang:path/File.ext
    const colonMatch = info.match(/^([a-zA-Z0-9_+#.-]+):([^\s]+)$/);
    if (colonMatch) {
        lang = colonMatch[1].toLowerCase().replace(/[^a-z0-9_+-]/g, '');
        filename = sanitizeExportFilename(colonMatch[2], lang, true);
        return { lang, filename };
    }

    const parts = info.split(/\s+/);
    lang = parts[0].toLowerCase().replace(/[^a-z0-9_+-]/g, '');
    const rest = parts.slice(1).join(' ');
    const metaFile = rest.match(/(?:filename|file|title)\s*=\s*(?:"([^"]+)"|'([^']+)'|([^\s]+))/i);
    if (metaFile) {
        filename = sanitizeExportFilename(metaFile[1] || metaFile[2] || metaFile[3], lang, true);
    }
    return { lang, filename };
}

/**
 * Sanitizes filenames strictly against path traversal, null bytes, and Windows reserved names.
 */
export function sanitizeExportFilename(rawName, lang = 'txt', returnNullIfInvalid = false) {
    const base = String(rawName || '').replace(/[\u0000-\u001f\u007f]/g, '').trim();
    // Strip any directory traversal components
    const leaf = base.split(/[\\/]/).pop() || '';
    const cleaned = leaf.replace(/[^A-Za-z0-9._-]/g, '_').replace(/^\.+/, '').slice(0, 80);
    const reserved = /^(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\.|$)/i;
    if (!cleaned || reserved.test(cleaned)) {
        if (returnNullIfInvalid) return null;
        const meta = CODE_LANGUAGE_MAP[lang] || CODE_LANGUAGE_MAP.txt;
        return meta.ext === 'Dockerfile' ? 'Dockerfile' : `edurepo-code.${meta.ext}`;
    }
    return cleaned;
}

/**
 * Conservative deterministic automatic language detection (only when language tag is omitted).
 * Defaults safely to 'plaintext' when confidence is not clear.
 */
export function detectCodeLanguage(rawCode) {
    const src = String(rawCode || '').trim();
    if (!src || src.length < 8) return 'plaintext';
    if ((src.startsWith('{') && src.endsWith('}')) || (src.startsWith('[') && src.endsWith(']'))) {
        try { JSON.parse(src); return 'json'; } catch {}
    }
    if (/^<!DOCTYPE\s+html\b|^<html\b/i.test(src)) return 'html';
    if (/^<\?xml\b/i.test(src)) return 'xml';
    if (/^<\?php\b/i.test(src)) return 'php';
    if (/^FROM\s+\S+[\s\S]*\b(?:RUN|WORKDIR|COPY|CMD|EXPOSE)\b/m.test(src)) return 'dockerfile';
    if (/^\s*(?:SELECT|INSERT\s+INTO|UPDATE\s+\w+\s+SET|DELETE\s+FROM|CREATE\s+TABLE)\b/im.test(src)) return 'sql';
    if (/\b(?:public|private)\s+(?:class|interface|record|enum)\s+[A-Z]|@RestController|@Service|System\.out\.println/.test(src)) return 'java';
    if (/^\s*(?:def\s+\w+\s*\(|class\s+\w+\s*(?:\([^)]*\))?:|from\s+\w+\s+import\s+)/m.test(src)) return 'python';
    if (/\b(?:interface\s+\w+\s*\{|type\s+\w+\s*=|:\s*(?:string|number|boolean)\b)/.test(src)) return 'typescript';
    if (/\b(?:const|let|function|export\s+default|=>\s*\{)/.test(src)) return 'javascript';
    if (/^#!\/bin\/(?:ba)?sh\b/m.test(src)) return 'bash';
    if (/^\s*\$[A-Za-z_]+\s*=|Write-Host|Get-ChildItem/m.test(src)) return 'powershell';
    return 'plaintext';
}

export function formatCodeLanguage(rawLang) {
    const clean = String(rawLang || '').trim().toLowerCase().replace(/[^a-z0-9_+-]/g, '');
    if (!clean) return 'Code';
    return CODE_LANGUAGE_MAP[clean]?.label || clean.toUpperCase();
}

export function getMonacoLanguageId(rawLang) {
    const clean = String(rawLang || '').trim().toLowerCase().replace(/[^a-z0-9_+-]/g, '');
    return CODE_LANGUAGE_MAP[clean]?.monaco || 'plaintext';
}

/**
 * Lightweight syntax highlighter (DOM-only, zero innerHTML, preserves generics like List<String>).
 * Automatically falls back to fast plain text for oversized inputs (> 50 KB or > 800 lines).
 */
export function highlightCodeInto(doc, codeEl, rawText, safeLang) {
    const langLower = String(safeLang || '').toLowerCase();
    const lineCount = rawText ? rawText.split('\n').length : 0;
    if (!rawText
        || langLower === 'mermaid'
        || langLower === 'text'
        || langLower === 'txt'
        || langLower === 'plaintext'
        || rawText.length > MAX_HIGHLIGHT_CHARS
        || lineCount > MAX_HIGHLIGHT_LINES
        || typeof codeEl.classList === 'undefined') {
        codeEl.textContent = rawText;
        return;
    }

    const regex = new RegExp(TOKEN_RE.source, 'g');
    let last = 0;
    let matchedAny = false;
    let match;
    while ((match = regex.exec(rawText)) !== null) {
        if (match.index > last) {
            codeEl.append(doc.createTextNode(rawText.slice(last, match.index)));
        }
        const g = match.groups || {};
        let cls = '';
        if (g.comment) cls = 'hl-comment';
        else if (g.string) cls = 'hl-string';
        else if (g.annotation) cls = 'hl-annotation';
        else if (g.keyword) cls = 'hl-keyword';
        else if (g.fn) cls = 'hl-function';
        else if (g.type) cls = 'hl-type';
        else if (g.number) cls = 'hl-number';

        if (cls) {
            const span = doc.createElement('span');
            span.className = cls;
            span.textContent = match[0];
            codeEl.append(span);
            matchedAny = true;
        } else {
            codeEl.append(doc.createTextNode(match[0]));
        }
        last = regex.lastIndex;
    }
    if (!matchedAny) {
        codeEl.textContent = rawText;
        return;
    }
    if (last < rawText.length) {
        codeEl.append(doc.createTextNode(rawText.slice(last)));
    }
}

/**
 * Local Code Formatting Engine (0 OpenAI calls, preserves logic, comments, strings & Unicode).
 */
export function formatCodeLocally(code, lang, options = {}) {
    const src = String(code ?? '');
    const tabSize = Math.max(2, Math.min(8, Number(options.tabSize) || 4));
    const indentUnit = options.useTabs ? '\t' : ' '.repeat(tabSize);
    const l = String(lang || '').toLowerCase();

    if (!src.trim()) return { ok: true, formatted: src, changed: false, message: 'Mã nguồn trống.' };

    // 1. JSON
    if (l === 'json') {
        try {
            const parsed = JSON.parse(src, (k, v) => (k === '__proto__' || k === 'constructor' || k === 'prototype') ? undefined : v);
            const formatted = JSON.stringify(parsed, null, indentUnit);
            return { ok: true, formatted, changed: formatted !== src, message: 'Đã định dạng JSON cục bộ.' };
        } catch (err) {
            return { ok: false, formatted: src, changed: false, message: `JSON không hợp lệ: ${err.message}` };
        }
    }

    // 2. SQL
    if (l === 'sql') {
        const keywords = ['SELECT', 'FROM', 'WHERE', 'LEFT JOIN', 'RIGHT JOIN', 'INNER JOIN', 'OUTER JOIN', 'JOIN', 'GROUP BY', 'ORDER BY', 'HAVING', 'LIMIT', 'OFFSET', 'UNION', 'VALUES', 'SET'];
        // Protect string literals before formatting
        const strings = [];
        let protectedSql = src.replace(/'(?:''|[^'])*'/g, m => { strings.push(m); return `__SQL_STR_${strings.length - 1}__`; });
        protectedSql = protectedSql.replace(/\s+/g, ' ').trim();
        for (const kw of keywords) {
            const re = new RegExp(`\\b${kw.replace(/\s+/g, '\\s+')}\\b`, 'gi');
            protectedSql = protectedSql.replace(re, `\n${kw}`);
        }
        let formatted = protectedSql.replace(/[ \t]*\n+[ \t]*/g, '\n').replace(/^\n+/, '').trim();
        formatted = formatted.replace(/__SQL_STR_(\d+)__/g, (_, i) => strings[Number(i)]);
        return { ok: true, formatted, changed: formatted !== src, message: 'Đã định dạng SQL cục bộ.' };
    }

    // 3. Brace-structured languages (Java, JS, TS, C, C++, C#, Kotlin, Go, Rust, PHP, CSS)
    if (['java', 'js', 'javascript', 'ts', 'typescript', 'c', 'cpp', 'c++', 'cs', 'csharp', 'kt', 'kotlin', 'go', 'rust', 'rs', 'php', 'css'].includes(l)) {
        const lines = src.replace(/\r\n?/g, '\n').split('\n');
        let depth = 0;
        const out = [];
        for (const rawLine of lines) {
            const trimmed = rawLine.trim();
            if (!trimmed) { out.push(''); continue; }
            const leadingClose = /^\}/.test(trimmed) ? 1 : 0;
            const currentDepth = Math.max(0, depth - leadingClose);
            out.push(indentUnit.repeat(currentDepth) + trimmed);
            // Count non-string/non-comment braces on this line
            const stripped = trimmed.replace(/"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\/\/.*$/g, '');
            const opens = (stripped.match(/\{/g) || []).length;
            const closes = (stripped.match(/\}/g) || []).length;
            depth = Math.max(0, depth + opens - closes);
        }
        const formatted = out.join('\n');
        return { ok: true, formatted, changed: formatted !== src, message: `Đã chuẩn hóa thụt lề ${formatCodeLanguage(l)} cục bộ.` };
    }

    // 4. HTML / XML
    if (l === 'html' || l === 'xml') {
        const lines = src.replace(/\r\n?/g, '\n').split('\n').map(s => s.trim()).filter(Boolean);
        let depth = 0;
        const out = [];
        const voidRe = /^<(?:area|base|br|col|embed|hr|img|input|link|meta|param|source|track|wbr|!|\?)/i;
        for (const line of lines) {
            if (/^<\//.test(line)) depth = Math.max(0, depth - 1);
            out.push(indentUnit.repeat(depth) + line);
            if (/^<[A-Za-z][^>]*>$/.test(line) && !/\/>$/.test(line) && !/<\/[A-Za-z]/.test(line) && !voidRe.test(line)) {
                depth++;
            }
        }
        const formatted = out.join('\n');
        return { ok: true, formatted, changed: formatted !== src, message: `Đã chuẩn hóa thụt lề ${formatCodeLanguage(l)} cục bộ.` };
    }

    // 5. Python / YAML / Bash / Markdown / Plain Text: trim trailing whitespace only (never alter Python indentation!)
    const formatted = src.replace(/\r\n?/g, '\n').split('\n').map(line => line.replace(/[ \t]+$/, '')).join('\n');
    return {
        ok: true,
        formatted,
        changed: formatted !== src,
        message: 'Đã chuẩn hóa khoảng trắng cuối dòng (giữ nguyên cấu trúc thụt lề gốc).',
    };
}

/**
 * Local Code Validation Engine (0 OpenAI calls).
 * Explicitly scoped to basic local syntax/structure checks (JSON parsing, bracket matching, quotes).
 * Never claims full Java/Python compilation or type checking.
 */
export function validateCodeLocally(code, lang) {
    const src = String(code ?? '');
    const l = String(lang || '').toLowerCase();
    const issues = [];
    const scopeNote = 'Kiểm tra cú pháp cơ bản cục bộ (không phải trình biên dịch đầy đủ).';

    if (!src.trim()) return { valid: true, issues, scopeNote };

    if (l === 'json') {
        try {
            JSON.parse(src, (k, v) => (k === '__proto__' || k === 'constructor' || k === 'prototype') ? undefined : v);
            return { valid: true, issues, scopeNote: 'Đã kiểm tra cú pháp JSON chuẩn cục bộ.' };
        } catch (err) {
            const posMatch = String(err.message || '').match(/position\s+(\d+)/i);
            let line = 1;
            let column = 1;
            if (posMatch) {
                const pos = Number(posMatch[1]);
                const prefix = src.slice(0, pos);
                const lines = prefix.split('\n');
                line = lines.length;
                column = lines[lines.length - 1].length + 1;
            }
            issues.push({ severity: 'error', line, column, message: `JSON không hợp lệ: ${err.message}` });
            return { valid: false, issues, scopeNote: 'Kiểm tra cú pháp JSON cục bộ.' };
        }
    }

    // Bracket / Parenthesis / Brace & Quote balancing check (string & comment aware)
    if (['java', 'js', 'javascript', 'ts', 'typescript', 'py', 'python', 'c', 'cpp', 'c++', 'cs', 'csharp', 'kt', 'kotlin', 'go', 'rust', 'rs', 'php', 'css', 'sql'].includes(l)) {
        const stack = [];
        const pairs = { '(': ')', '{': '}', '[': ']' };
        const closing = new Set([')', '}', ']']);
        const hashComment = l === 'py' || l === 'python' || l === 'bash' || l === 'sh' || l === 'yaml' || l === 'yml';
        const dashComment = l === 'sql';
        let line = 1;
        let col = 0;
        let inStr = null;
        let inLineComment = false;
        let inBlockComment = false;

        for (let i = 0; i < src.length; i++) {
            const ch = src[i];
            const next = src[i + 1] || '';
            if (ch === '\n') {
                line++;
                col = 0;
                inLineComment = false;
                if (inStr && inStr !== '`') {
                    issues.push({ severity: 'warning', line: line - 1, column: 1, message: `Chuỗi ký tự ${inStr} có thể chưa đóng trên dòng ${line - 1}.` });
                    inStr = null;
                }
                continue;
            }
            col++;
            if (inLineComment) continue;
            if (inBlockComment) {
                if (ch === '*' && next === '/') { inBlockComment = false; i++; col++; }
                continue;
            }
            if (inStr) {
                if (ch === '\\') { i++; col++; continue; }
                if (ch === inStr) inStr = null;
                continue;
            }
            if (ch === '/' && next === '/') { inLineComment = true; i++; col++; continue; }
            if (ch === '/' && next === '*') { inBlockComment = true; i++; col++; continue; }
            if (hashComment && ch === '#') { inLineComment = true; continue; }
            if (dashComment && ch === '-' && next === '-') { inLineComment = true; i++; col++; continue; }
            if (ch === '"' || ch === "'" || (ch === '`' && (l === 'js' || l === 'javascript' || l === 'ts' || l === 'typescript'))) {
                inStr = ch;
                continue;
            }
            if (pairs[ch]) {
                stack.push({ ch, expected: pairs[ch], line, col });
            } else if (closing.has(ch)) {
                if (!stack.length) {
                    issues.push({ severity: 'error', line, column: col, message: `Dư dấu đóng '${ch}' không có dấu mở tương ứng.` });
                } else {
                    const top = stack.pop();
                    if (top.expected !== ch) {
                        issues.push({ severity: 'error', line, column: col, message: `Ngoặc không khớp: mở '${top.ch}' (dòng ${top.line}) nhưng đóng '${ch}'.` });
                    }
                }
            }
        }
        if (inBlockComment) {
            issues.push({ severity: 'error', line, column: col, message: 'Chú thích khối /* ... */ chưa được đóng.' });
        }
        for (const unclosed of stack.slice(0, 5)) {
            issues.push({ severity: 'error', line: unclosed.line, column: unclosed.col, message: `Dấu '${unclosed.ch}' chưa được đóng (thiếu '${unclosed.expected}').` });
        }
    }

    return { valid: issues.filter(i => i.severity === 'error').length === 0, issues, scopeNote };
}

/**
 * Pure JS Line-by-Line LCS Code Diff Engine (0 OpenAI calls).
 * Distinguishes added, removed, and unchanged lines with total change counts.
 */
export function computeLineDiff(originalText, editedText) {
    const a = String(originalText ?? '').replace(/\r\n?/g, '\n').split('\n');
    const b = String(editedText ?? '').replace(/\r\n?/g, '\n').split('\n');

    // Fast fallback if extremely large to keep browser responsive on 16 GB RAM
    if (a.length > MAX_DIFF_LINES || b.length > MAX_DIFF_LINES) {
        const maxLen = Math.max(a.length, b.length);
        const hunks = [];
        let added = 0;
        let removed = 0;
        for (let i = 0; i < maxLen; i++) {
            if (a[i] === b[i]) {
                hunks.push({ type: 'same', origLine: i + 1, newLine: i + 1, text: a[i] ?? '' });
            } else {
                if (i < a.length) { hunks.push({ type: 'del', origLine: i + 1, newLine: null, text: a[i] }); removed++; }
                if (i < b.length) { hunks.push({ type: 'add', origLine: null, newLine: i + 1, text: b[i] }); added++; }
            }
        }
        return { hunks, added, removed, totalChanged: added + removed };
    }

    const m = a.length;
    const n = b.length;
    const dp = Array.from({ length: m + 1 }, () => new Uint16Array(n + 1));
    for (let i = m - 1; i >= 0; i--) {
        for (let j = n - 1; j >= 0; j--) {
            dp[i][j] = a[i] === b[j] ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1]);
        }
    }

    const hunks = [];
    let i = 0;
    let j = 0;
    let added = 0;
    let removed = 0;
    while (i < m && j < n) {
        if (a[i] === b[j]) {
            hunks.push({ type: 'same', origLine: i + 1, newLine: j + 1, text: a[i] });
            i++; j++;
        } else if (dp[i + 1][j] >= dp[i][j + 1]) {
            hunks.push({ type: 'del', origLine: i + 1, newLine: null, text: a[i] });
            removed++; i++;
        } else {
            hunks.push({ type: 'add', origLine: null, newLine: j + 1, text: b[j] });
            added++; j++;
        }
    }
    while (i < m) { hunks.push({ type: 'del', origLine: i + 1, newLine: null, text: a[i] }); removed++; i++; }
    while (j < n) { hunks.push({ type: 'add', origLine: null, newLine: j + 1, text: b[j] }); added++; j++; }

    return { hunks, added, removed, totalChanged: added + removed };
}

/**
 * Safe Code Search & Replace Engine (ReDoS-safe, bounded query length, zero Backend/OpenAI calls).
 */
export function searchCodeMatches(code, query, options = {}) {
    const src = String(code ?? '');
    const q = String(query ?? '');
    if (!q || q.length > MAX_SEARCH_LEN) return [];
    const { caseSensitive = false, wholeWord = false } = options;

    const escaped = q.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    const pattern = wholeWord ? `\\b${escaped}\\b` : escaped;
    const flags = caseSensitive ? 'g' : 'gi';
    const re = new RegExp(pattern, flags);

    const matches = [];
    let m;
    while ((m = re.exec(src)) !== null && matches.length < 2000) {
        const prefix = src.slice(0, m.index);
        const lines = prefix.split('\n');
        matches.push({
            index: m.index,
            length: m[0].length,
            line: lines.length,
            column: lines[lines.length - 1].length + 1,
            text: m[0],
        });
        if (m[0].length === 0) re.lastIndex++;
    }
    return matches;
}

export function replaceCodeMatches(code, query, replacement, options = {}) {
    const src = String(code ?? '');
    const q = String(query ?? '');
    if (!q || q.length > MAX_SEARCH_LEN) return { text: src, count: 0 };
    const { caseSensitive = false, wholeWord = false, replaceAll = true } = options;
    const escaped = q.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    const pattern = wholeWord ? `\\b${escaped}\\b` : escaped;
    const re = new RegExp(pattern, `${caseSensitive ? '' : 'i'}${replaceAll ? 'g' : ''}`);
    let count = 0;
    const text = src.replace(re, () => { count++; return String(replacement ?? ''); });
    return { text, count };
}

/**
 * Streaming-safe detector for unclosed trailing fenced code blocks (Section XIX).
 */
export function detectUnclosedTrailingCodeFence(markdown) {
    if (!markdown || typeof markdown !== 'string') return { hasUnclosedFence: false };
    const lines = markdown.split('\n');
    let openFenceChar = null;
    let openFenceLen = 0;
    let openLang = '';
    for (const line of lines) {
        const m = line.match(/^\s*(`{3,}|~{3,})\s*([^\s`~]*)/);
        if (!openFenceChar && m) {
            openFenceChar = m[1][0];
            openFenceLen = m[1].length;
            openLang = m[2] || '';
        } else if (openFenceChar) {
            const closeRe = new RegExp(`^\\s*${openFenceChar}{${openFenceLen},}\\s*$`);
            if (closeRe.test(line)) {
                openFenceChar = null;
                openFenceLen = 0;
                openLang = '';
            }
        }
    }
    return { hasUnclosedFence: openFenceChar !== null, lang: openLang };
}

/**
 * Lazy local Monaco Editor 0.58.0 AMD Loader (/js/vendor/monaco/vs/loader.js — MIT, 0 CDN).
 * Loaded ONLY when user actively requests Edit or Diff mode.
 */
let monacoLoadPromise = null;
const activeEditors = new Set();

export function loadMonacoLibrary(doc = globalThis.document) {
    if (typeof globalThis.window === 'undefined') return Promise.resolve(null);
    if (globalThis.window.monaco && globalThis.window.monaco.editor) {
        return Promise.resolve(globalThis.window.monaco);
    }
    if (!doc || !doc.head) return Promise.resolve(null);

    if (!doc.querySelector?.('link[data-edurepo-monaco-css="1"]')) {
        const css = doc.createElement('link');
        css.rel = 'stylesheet';
        css.href = '/js/vendor/monaco/vs/editor/editor.main.css';
        css.setAttribute('data-edurepo-monaco-css', '1');
        doc.head.append(css);
    }

    if (!monacoLoadPromise) {
        monacoLoadPromise = new Promise((resolve) => {
            const initRequire = () => {
                const amdRequire = globalThis.window.require;
                if (typeof amdRequire !== 'function' || typeof amdRequire.config !== 'function') {
                    resolve(null);
                    return;
                }
                amdRequire.config({ paths: { vs: '/js/vendor/monaco/vs' } });
                amdRequire(['vs/editor/editor.main'], () => {
                    resolve(globalThis.window.monaco || null);
                }, () => {
                    monacoLoadPromise = null;
                    resolve(null);
                });
            };

            if (typeof globalThis.window.require === 'function' && typeof globalThis.window.require.config === 'function') {
                initRequire();
                return;
            }
            const script = doc.createElement('script');
            script.src = '/js/vendor/monaco/vs/loader.js';
            script.async = true;
            script.setAttribute('data-edurepo-monaco-loader', '1');
            script.onload = initRequire;
            script.onerror = () => { monacoLoadPromise = null; resolve(null); };
            doc.head.append(script);
        });
    }
    return monacoLoadPromise;
}

export function getActiveEditorCount() {
    return activeEditors.size;
}

export function disposeAllAssistantEditors() {
    for (const entry of [...activeEditors]) {
        try { entry.dispose(); } catch {}
        activeEditors.delete(entry);
    }
}

function registerActiveEditor(disposeFn) {
    while (activeEditors.size >= MAX_ACTIVE_EDITORS) {
        const oldest = activeEditors.values().next().value;
        try { oldest.dispose(); } catch {}
        activeEditors.delete(oldest);
    }
    const entry = { dispose: disposeFn };
    activeEditors.add(entry);
    return () => {
        try { disposeFn(); } catch {}
        activeEditors.delete(entry);
    };
}

function downloadCodeBlob(doc, text, filename) {
    if (typeof Blob === 'undefined' || typeof URL === 'undefined' || typeof URL.createObjectURL !== 'function') return false;
    try {
        const blob = new Blob([text], { type: 'text/plain;charset=utf-8' });
        const url = URL.createObjectURL(blob);
        const a = doc.createElement('a');
        a.href = url;
        a.download = filename;
        doc.body?.appendChild?.(a);
        a.click?.();
        a.remove?.();
        setTimeout(() => { try { URL.revokeObjectURL(url); } catch {} }, 1000);
        return true;
    } catch {
        return false;
    }
}

async function copyClipboardSafe(text) {
    try {
        if (globalThis.navigator?.clipboard?.writeText) {
            await globalThis.navigator.clipboard.writeText(text);
            return true;
        }
    } catch {}
    return false;
}

/**
 * Renders an inline or side-by-side Diff view (DOM-only, zero innerHTML).
 */
function renderDiffView(doc, host, originalCode, editedCode, sideBySide = false) {
    const diff = computeLineDiff(originalCode, editedCode);
    const wrap = doc.createElement('div');
    wrap.className = sideBySide ? 'assistant-code-diff is-side-by-side' : 'assistant-code-diff';

    const summary = doc.createElement('div');
    summary.className = 'assistant-code-diff-summary';
    summary.textContent = diff.totalChanged === 0
        ? 'Không có sự khác biệt giữa mã gốc và mã đang chỉnh sửa.'
        : `Thay đổi: +${diff.added} dòng thêm · -${diff.removed} dòng xóa (tổng ${diff.totalChanged} dòng)`;
    wrap.append(summary);

    const list = doc.createElement('div');
    list.className = 'assistant-code-diff-lines';
    for (const h of diff.hunks) {
        const row = doc.createElement('div');
        row.className = `assistant-code-diff-row is-${h.type}`;
        const ln = doc.createElement('span');
        ln.className = 'assistant-code-diff-ln';
        ln.textContent = `${h.origLine ?? ''} ${h.newLine ?? ''}`.trim();
        const sig = doc.createElement('span');
        sig.className = 'assistant-code-diff-sig';
        sig.textContent = h.type === 'add' ? '+' : h.type === 'del' ? '-' : ' ';
        const txt = doc.createElement('span');
        txt.className = 'assistant-code-diff-txt';
        txt.textContent = h.text;
        row.append(ln, sig, txt);
        list.append(row);
    }
    wrap.append(list);

    if (typeof host.replaceChildren === 'function') host.replaceChildren(wrap);
    else if (Array.isArray(host.children)) { host.children.length = 0; host.children.push(wrap); }
    else host.append(wrap);
    return diff;
}

/**
 * Singleton Fullscreen Interactive Code Workspace (coordinated via assistant-modal-manager.js):
 * Edit with lazy Monaco / Textarea fallback, ViewState & Cursor preservation, Monaco-aware Escape,
 * Local Format, Local Validation, Find/Replace, Diff Viewer, Font Size, Restore Original, Download.
 */
let modelUriCounter = 0;

export function openCodeWorkspaceModal(doc, blockState, options = {}) {
    if (!doc.body || typeof doc.body.appendChild !== 'function') return false;

    const { initialMode = 'edit', triggerBtn = null, onDraftChange = null } = options;
    let mode = initialMode; // 'edit' | 'diff'
    let sideBySide = false;
    let fontSize = 14;
    let wordWrap = false;
    let minimapEnabled = false;
    let cursorLine = 1;
    let cursorCol = 1;
    let issueCount = 0;
    let monacoEditor = null;
    let monacoModel = null;
    let unregisterEditor = null;
    let fallbackTextarea = null;
    let modalClosed = false;

    const undoStack = [blockState.editedCode];
    let undoIdx = 0;

    const modal = doc.createElement('div');
    modal.id = 'edurepo-code-workspace-modal';
    modal.className = 'assistant-table-modal-backdrop';
    modal.setAttribute('role', 'dialog');
    modal.setAttribute('aria-modal', 'true');
    modal.setAttribute('aria-label', `Trình soạn thảo mã nguồn: ${blockState.filename || formatCodeLanguage(blockState.lang)}`);

    const dialog = doc.createElement('div');
    dialog.className = 'assistant-code-modal-dialog';

    // Top Header
    const head = doc.createElement('div');
    head.className = 'assistant-table-modal-head';

    const titleGroup = doc.createElement('div');
    titleGroup.className = 'assistant-code-modal-title-group';
    const titleEl = doc.createElement('span');
    titleEl.className = 'assistant-table-modal-title';
    titleEl.textContent = blockState.filename
        ? `${blockState.filename} (${formatCodeLanguage(blockState.lang)})`
        : `Trình soạn thảo ${formatCodeLanguage(blockState.lang)}`;
    const badgeEl = doc.createElement('span');
    badgeEl.className = 'assistant-code-draft-badge';
    const syncDraftBadge = () => {
        const dirty = blockState.editedCode !== blockState.originalCode;
        badgeEl.textContent = dirty ? 'Bản chỉnh sửa (không ghi đè gốc)' : 'Mã gốc';
    };
    syncDraftBadge();
    titleGroup.append(titleEl, badgeEl);

    const closeBtn = doc.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'assistant-table-modal-close';
    closeBtn.textContent = '×';
    closeBtn.title = 'Đóng trình soạn thảo (Esc)';
    closeBtn.setAttribute('aria-label', 'Đóng trình soạn thảo mã nguồn');
    closeBtn.addEventListener('click', closeActiveRichModal);
    head.append(titleGroup, closeBtn);

    // Workspace Action Bar
    const bar = doc.createElement('div');
    bar.className = 'assistant-code-modal-bar';

    const mkBtn = (label, tip, fn) => {
        const b = doc.createElement('button');
        b.type = 'button';
        b.className = 'assistant-table-btn';
        b.textContent = label;
        b.title = tip;
        b.setAttribute('aria-label', tip);
        b.addEventListener('click', fn);
        return b;
    };

    const getCurrentValue = () => {
        if (monacoEditor && typeof monacoEditor.getValue === 'function') return monacoEditor.getValue();
        if (fallbackTextarea) return fallbackTextarea.value;
        return blockState.editedCode;
    };

    const setCurrentValue = (val, pushHistory = true) => {
        blockState.editedCode = val;
        if (pushHistory && undoStack[undoIdx] !== val) {
            undoStack.splice(undoIdx + 1);
            undoStack.push(val);
            undoIdx = undoStack.length - 1;
        }
        if (monacoEditor && typeof monacoEditor.setValue === 'function' && monacoEditor.getValue() !== val) {
            monacoEditor.setValue(val);
        }
        if (fallbackTextarea && fallbackTextarea.value !== val) {
            fallbackTextarea.value = val;
        }
        syncDraftBadge();
        onDraftChange?.(val);
    };

    const statusBar = doc.createElement('div');
    statusBar.className = 'assistant-code-modal-status';
    statusBar.setAttribute('role', 'status');

    const statusLeft = doc.createElement('div');
    statusLeft.className = 'assistant-code-status-left';
    const statusMsgEl = doc.createElement('span');
    statusMsgEl.textContent = 'Sẵn sàng · Chỉnh sửa cục bộ (0 API call)';
    const statusErrEl = doc.createElement('span');
    statusErrEl.className = 'assistant-code-status-pill';
    statusErrEl.textContent = '0 lỗi';
    statusLeft.append(statusMsgEl, statusErrEl);

    const statusRight = doc.createElement('div');
    statusRight.className = 'assistant-code-status-right';
    const statusPosEl = doc.createElement('span');
    statusPosEl.className = 'assistant-code-status-pill';
    const statusMetaEl = doc.createElement('span');
    statusMetaEl.className = 'assistant-code-status-pill';
    const updateStatusMeta = () => {
        statusPosEl.textContent = `Ln ${cursorLine}, Col ${cursorCol}`;
        statusMetaEl.textContent = `UTF-8 · ${formatCodeLanguage(blockState.lang)} · Spaces: 4`;
        statusErrEl.textContent = `${issueCount} lỗi`;
    };
    updateStatusMeta();
    statusRight.append(statusPosEl, statusMetaEl);
    statusBar.append(statusLeft, statusRight);

    const setStatusMessage = (msg) => { statusMsgEl.textContent = msg; };

    const stage = doc.createElement('div');
    stage.className = 'assistant-code-modal-stage';

    const findBar = doc.createElement('div');
    findBar.className = 'assistant-code-find-bar';
    findBar.hidden = true;
    const findIn = doc.createElement('input');
    findIn.type = 'search';
    findIn.className = 'assistant-table-search';
    findIn.placeholder = 'Tìm trong code…';
    findIn.setAttribute('aria-label', 'Tìm kiếm từ khóa trong code');
    const replIn = doc.createElement('input');
    replIn.type = 'text';
    replIn.className = 'assistant-table-search';
    replIn.placeholder = 'Thay thế bằng…';
    replIn.setAttribute('aria-label', 'Chuỗi thay thế');
    const findCount = doc.createElement('span');
    findCount.className = 'assistant-table-meta';
    const doFind = () => {
        const m = searchCodeMatches(getCurrentValue(), findIn.value);
        findCount.textContent = findIn.value ? `${m.length} kết quả` : '';
    };
    bindImeSafeInput(findIn, doFind);
    const replAllBtn = mkBtn('Thay tất cả', 'Thay thế tất cả kết quả khớp', () => {
        const res = replaceCodeMatches(getCurrentValue(), findIn.value, replIn.value, { replaceAll: true });
        if (res.count > 0) setCurrentValue(res.text);
        setStatusMessage(`Đã thay thế ${res.count} vị trí.`);
        doFind();
    });
    findBar.append(findIn, replIn, replAllBtn, findCount);

    const issuesPanel = doc.createElement('div');
    issuesPanel.className = 'assistant-code-issues';
    issuesPanel.hidden = true;

    const disposeEditorInstance = () => {
        if (monacoEditor && typeof monacoEditor.saveViewState === 'function') {
            try { blockState.savedViewState = monacoEditor.saveViewState(); } catch {}
        }
        if (unregisterEditor) { unregisterEditor(); unregisterEditor = null; }
        monacoEditor = null;
        monacoModel = null;
        fallbackTextarea = null;
    };

    const mountStage = () => {
        disposeEditorInstance();
        if (typeof stage.replaceChildren === 'function') stage.replaceChildren();
        else if (Array.isArray(stage.children)) stage.children.length = 0;

        if (mode === 'diff') {
            renderDiffView(doc, stage, blockState.originalCode, blockState.editedCode, sideBySide);
            return;
        }

        const editorHost = doc.createElement('div');
        editorHost.className = 'assistant-code-monaco-host';
        stage.append(editorHost);

        // Immediately mount accessible fallback textarea (Vietnamese IME-safe) so user can edit right away
        const ta = doc.createElement('textarea');
        ta.className = 'assistant-code-fallback-textarea';
        ta.value = blockState.editedCode;
        ta.setAttribute('spellcheck', 'false');
        ta.setAttribute('aria-label', 'Vùng chỉnh sửa mã nguồn');
        if (ta.style) ta.style.fontSize = `${fontSize}px`;
        bindImeSafeInput(ta, () => setCurrentValue(ta.value));
        editorHost.append(ta);
        fallbackTextarea = ta;

        loadMonacoLibrary(doc).then(monaco => {
            if (modalClosed || getActiveRichModal()?.modal !== modal || mode !== 'edit') return;
            if (!monaco || !monaco.editor) return;
            try {
                ta.remove?.();
                fallbackTextarea = null;
                const modelUri = monaco.Uri?.parse?.(`inmemory://edurepo/code-${++modelUriCounter}/${sanitizeExportFilename(blockState.filename || '', blockState.lang, false)}`);
                const existingModel = modelUri && monaco.editor.getModel ? monaco.editor.getModel(modelUri) : null;
                if (existingModel) existingModel.dispose();
                monacoModel = monaco.editor.createModel(blockState.editedCode, getMonacoLanguageId(blockState.lang), modelUri);
                monacoEditor = monaco.editor.create(editorHost, {
                    model: monacoModel,
                    theme: 'vs',
                    automaticLayout: true,
                    minimap: { enabled: minimapEnabled },
                    fontSize,
                    wordWrap: wordWrap ? 'on' : 'off',
                    scrollBeyondLastLine: false,
                    lineNumbers: 'on',
                    folding: true,
                    bracketPairColorization: { enabled: true },
                });
                if (blockState.savedViewState && typeof monacoEditor.restoreViewState === 'function') {
                    try { monacoEditor.restoreViewState(blockState.savedViewState); } catch {}
                }
                if (typeof requestAnimationFrame === 'function') {
                    requestAnimationFrame(() => {
                        if (!modalClosed && monacoEditor) {
                            try { monacoEditor.layout(); } catch {}
                        }
                    });
                }
                const sub = monacoModel.onDidChangeContent(() => {
                    blockState.editedCode = monacoEditor.getValue();
                    syncDraftBadge();
                    onDraftChange?.(blockState.editedCode);
                });
                const cursorSub = monacoEditor.onDidChangeCursorPosition((ev) => {
                    cursorLine = ev?.position?.lineNumber || 1;
                    cursorCol = ev?.position?.column || 1;
                    updateStatusMeta();
                });
                unregisterEditor = registerActiveEditor(() => {
                    try { sub?.dispose?.(); } catch {}
                    try { cursorSub?.dispose?.(); } catch {}
                    try { monacoEditor?.dispose?.(); } catch {}
                    try { monacoModel?.dispose?.(); } catch {}
                });
                setStatusMessage('Monaco Editor 0.58.0 (Local · Light Mode · 0 API call)');
            } catch {
                // Keep textarea fallback cleanly
            }
        });
    };

    const modeEditBtn = mkBtn('Chỉnh sửa', 'Chế độ chỉnh sửa mã nguồn', () => { mode = 'edit'; mountStage(); });
    const modeDiffBtn = mkBtn('So sánh (Diff)', 'So sánh mã gốc và mã đã chỉnh sửa', () => { mode = 'diff'; mountStage(); });
    const sideBtn = mkBtn('Song song', 'Chuyển đổi hiển thị Diff nội tuyến / song song', () => {
        sideBySide = !sideBySide;
        if (mode === 'diff') mountStage();
    });
    const formatBtn = mkBtn('Định dạng', 'Định dạng mã nguồn cục bộ (0 API)', () => {
        const res = formatCodeLocally(getCurrentValue(), blockState.lang);
        if (res.ok && res.changed) setCurrentValue(res.formatted);
        setStatusMessage(res.message);
        if (mode === 'diff') mountStage();
    });
    const validateBtn = mkBtn('Kiểm tra lỗi', 'Kiểm tra cú pháp cơ bản cục bộ', () => {
        const res = validateCodeLocally(getCurrentValue(), blockState.lang);
        issueCount = res.issues.length;
        updateStatusMeta();
        if (typeof issuesPanel.replaceChildren === 'function') issuesPanel.replaceChildren();
        else if (Array.isArray(issuesPanel.children)) issuesPanel.children.length = 0;
        issuesPanel.hidden = false;
        const headP = doc.createElement('div');
        headP.className = 'assistant-code-issues-head';
        headP.textContent = res.issues.length === 0
            ? `Không phát hiện lỗi cú pháp cơ bản · ${res.scopeNote}`
            : `Phát hiện ${res.issues.length} cảnh báo/lỗi · ${res.scopeNote}`;
        issuesPanel.append(headP);
        res.issues.forEach(iss => {
            const row = doc.createElement('div');
            row.className = `assistant-code-issue is-${iss.severity}`;
            row.textContent = `[Dòng ${iss.line}, Cột ${iss.column}] ${iss.message}`;
            issuesPanel.append(row);
        });
        setStatusMessage(headP.textContent);
    });
    const findToggleBtn = mkBtn('Tìm / Thay', 'Mở thanh tìm kiếm và thay thế cục bộ', () => {
        findBar.hidden = !findBar.hidden;
        if (!findBar.hidden) findIn.focus?.();
    });
    const undoBtn = mkBtn('Hoàn tác', 'Hoàn tác thay đổi (Undo)', () => {
        if (monacoEditor) { monacoEditor.trigger('toolbar', 'undo', null); return; }
        if (undoIdx > 0) { undoIdx--; setCurrentValue(undoStack[undoIdx], false); }
    });
    const redoBtn = mkBtn('Làm lại', 'Làm lại thay đổi (Redo)', () => {
        if (monacoEditor) { monacoEditor.trigger('toolbar', 'redo', null); return; }
        if (undoIdx < undoStack.length - 1) { undoIdx++; setCurrentValue(undoStack[undoIdx], false); }
    });
    const wrapToggleBtn = mkBtn('Wrap', 'Bật hoặc tắt tự động xuống dòng trong editor', () => {
        wordWrap = !wordWrap;
        monacoEditor?.updateOptions?.({ wordWrap: wordWrap ? 'on' : 'off' });
        setStatusMessage(wordWrap ? 'Đã bật tự động xuống dòng.' : 'Đã tắt tự động xuống dòng.');
    });
    const minimapBtn = mkBtn('Minimap', 'Bật hoặc tắt Minimap trong Monaco Editor', () => {
        minimapEnabled = !minimapEnabled;
        monacoEditor?.updateOptions?.({ minimap: { enabled: minimapEnabled } });
        setStatusMessage(minimapEnabled ? 'Đã bật Minimap.' : 'Đã tắt Minimap.');
    });
    const fontUpBtn = mkBtn('A+', 'Tăng cỡ chữ', () => {
        fontSize = Math.min(22, fontSize + 1);
        monacoEditor?.updateOptions?.({ fontSize });
        if (fallbackTextarea?.style) fallbackTextarea.style.fontSize = `${fontSize}px`;
    });
    const fontDownBtn = mkBtn('A-', 'Giảm cỡ chữ', () => {
        fontSize = Math.max(11, fontSize - 1);
        monacoEditor?.updateOptions?.({ fontSize });
        if (fallbackTextarea?.style) fallbackTextarea.style.fontSize = `${fontSize}px`;
    });
    const restoreBtn = mkBtn('Khôi phục gốc', 'Khôi phục lại mã nguồn ban đầu từ câu trả lời', () => {
        setCurrentValue(blockState.originalCode);
        setStatusMessage('Đã khôi phục mã nguồn gốc.');
        if (mode === 'diff') mountStage();
    });
    const copyCurrentBtn = mkBtn('Sao chép', 'Sao chép mã hiện tại', async () => {
        const ok = await copyClipboardSafe(getCurrentValue());
        flashCopyFeedback(doc, copyCurrentBtn, ok, 'Sao chép', 'copy');
        setStatusMessage(ok ? 'Đã sao chép mã nguồn vào clipboard.' : 'Không thể truy cập clipboard.');
    });
    const downloadBtn = mkBtn('Tải file', 'Tải mã nguồn xuống dưới dạng tệp cục bộ', () => {
        const fname = sanitizeExportFilename(blockState.filename || '', blockState.lang, false);
        downloadCodeBlob(doc, getCurrentValue(), fname);
        setStatusMessage(`Đã tải xuống ${fname}`);
    });

    decorateButtonIcon(doc, modeEditBtn, 'edit', 'Chỉnh sửa');
    decorateButtonIcon(doc, modeDiffBtn, 'diff', 'So sánh (Diff)');
    decorateButtonIcon(doc, formatBtn, 'format', 'Định dạng');
    decorateButtonIcon(doc, validateBtn, 'checkCircle', 'Kiểm tra lỗi');
    decorateButtonIcon(doc, findToggleBtn, 'search', 'Tìm / Thay');
    decorateButtonIcon(doc, wrapToggleBtn, 'wrap', 'Wrap');
    decorateButtonIcon(doc, minimapBtn, 'minimap', 'Minimap');
    decorateButtonIcon(doc, copyCurrentBtn, 'copy', 'Sao chép');
    decorateButtonIcon(doc, downloadBtn, 'download', 'Tải file');

    bar.append(modeEditBtn, modeDiffBtn, sideBtn, formatBtn, validateBtn, findToggleBtn, undoBtn, redoBtn, wrapToggleBtn, minimapBtn, fontDownBtn, fontUpBtn, restoreBtn, copyCurrentBtn);
    dialog.append(head, bar, findBar, issuesPanel, stage, statusBar);
    modal.append(dialog);

    const opened = openManagedRichModal(doc, {
        modal,
        triggerBtn,
        initialFocusEl: closeBtn,
        shouldDeferEscape: () => Boolean(
            modal.querySelector?.('.find-widget.visible, .suggest-widget.visible, .rename-box.visible')
        ),
        onClose: () => {
            modalClosed = true;
            disposeEditorInstance();
        },
    });
    if (!opened) return false;
    mountStage();
    return true;
}

/**
 * Tier-1 Lightweight Code Block Element Renderer 2.0 (100% backward compatible with existing tests).
 */
export function createCodeBlockElement(doc, rawInfo, bodyLines, options = {}) {
    const { isStreaming = false, collapseThreshold = CODE_COLLAPSE_THRESHOLD } = options;
    const { lang: parsedLang, filename } = parseFenceMeta(rawInfo);
    const rawCode = Array.isArray(bodyLines) ? bodyLines.join('\n') : String(bodyLines ?? '');
    const resolvedLang = parsedLang || detectCodeLanguage(rawCode);
    const safeLang = (parsedLang || resolvedLang).replace(/[^a-z0-9_-]/gi, '');
    const isMermaid = safeLang.toLowerCase() === 'mermaid';
    const linesArr = rawCode.split('\n');
    const isLong = linesArr.length > collapseThreshold && !isMermaid;

    const blockState = {
        lang: safeLang.toLowerCase() || 'plaintext',
        filename,
        originalCode: rawCode,
        editedCode: rawCode,
    };

    const wrap = doc.createElement('div');
    wrap.className = 'assistant-code-block';
    if (safeLang) wrap.setAttribute('data-language', safeLang.toLowerCase());
    if (filename) wrap.setAttribute('data-filename', filename);
    if (isLong) wrap.setAttribute('data-collapsed', 'true');
    wrap.setAttribute('data-line-count', String(linesArr.length));

    const header = doc.createElement('div');
    header.className = 'assistant-code-header';

    const metaLeft = doc.createElement('div');
    metaLeft.className = 'assistant-code-meta-left';

    const langPill = doc.createElement('span');
    langPill.className = 'assistant-code-lang-pill';
    if (typeof globalThis.window !== 'undefined') {
        const langIcon = createRichIcon(doc, 'code', 14);
        if (langIcon) langPill.append(langIcon);
    }
    const langBadge = doc.createElement('span');
    langBadge.className = 'assistant-code-lang';
    langBadge.textContent = formatCodeLanguage(parsedLang || resolvedLang);
    langPill.append(langBadge);
    metaLeft.append(langPill);

    if (filename) {
        const fileChip = doc.createElement('span');
        fileChip.className = 'assistant-code-filename';
        fileChip.textContent = filename;
        metaLeft.append(fileChip);
    }

    const lineCountEl = doc.createElement('span');
    lineCountEl.className = 'assistant-code-line-count';
    lineCountEl.textContent = `${linesArr.length} dòng`;
    metaLeft.append(lineCountEl);

    header.append(metaLeft);

    const actions = doc.createElement('div');
    actions.className = 'assistant-code-actions';

    if (isLong) {
        const toggleBtn = doc.createElement('button');
        toggleBtn.type = 'button';
        toggleBtn.className = 'assistant-code-btn assistant-code-toggle';
        toggleBtn.textContent = `Mở rộng (${linesArr.length} dòng)`;
        toggleBtn.setAttribute('title', 'Mở rộng hoặc thu gọn đoạn mã');
        toggleBtn.setAttribute('aria-expanded', 'false');
        toggleBtn.addEventListener('click', () => {
            const collapsed = wrap.getAttribute('data-collapsed') === 'true';
            wrap.setAttribute('data-collapsed', collapsed ? 'false' : 'true');
            toggleBtn.setAttribute('aria-expanded', collapsed ? 'true' : 'false');
            toggleBtn.textContent = collapsed ? 'Thu gọn' : `Mở rộng (${linesArr.length} dòng)`;
        });
        actions.append(toggleBtn);
    }

    // Inline Quick Search Bar (toggled via menu)
    const inlineSearchBar = doc.createElement('div');
    inlineSearchBar.className = 'assistant-code-inline-search';
    inlineSearchBar.hidden = true;
    const inlineSearchInput = doc.createElement('input');
    inlineSearchInput.type = 'search';
    inlineSearchInput.className = 'assistant-table-search';
    inlineSearchInput.placeholder = 'Tìm trong đoạn mã…';
    inlineSearchInput.setAttribute('aria-label', 'Tìm kiếm trong đoạn mã');
    const inlineSearchMeta = doc.createElement('span');
    inlineSearchMeta.className = 'assistant-table-meta';
    bindImeSafeInput(inlineSearchInput, () => {
        const hits = searchCodeMatches(blockState.editedCode, inlineSearchInput.value);
        inlineSearchMeta.textContent = inlineSearchInput.value
            ? (hits.length ? `${hits.length} kết quả (dòng ${hits[0].line})` : 'Không tìm thấy')
            : '';
    });
    inlineSearchBar.append(inlineSearchInput, inlineSearchMeta);

    const copyBtn = doc.createElement('button');
    copyBtn.type = 'button';
    copyBtn.className = 'assistant-code-btn assistant-code-copy';
    copyBtn.textContent = 'Sao chép';
    copyBtn.setAttribute('title', 'Sao chép đoạn mã');
    copyBtn.setAttribute('aria-label', 'Sao chép đoạn mã');
    copyBtn.addEventListener('click', async () => {
        const ok = await copyClipboardSafe(blockState.editedCode);
        flashCopyFeedback(doc, copyBtn, ok, 'Sao chép', 'copy');
    });
    decorateButtonIcon(doc, copyBtn, 'copy', 'Sao chép');

    const bodyWrap = doc.createElement('div');
    bodyWrap.className = 'assistant-code-body';

    const gutter = doc.createElement('div');
    gutter.className = 'assistant-code-gutter';
    gutter.setAttribute('aria-hidden', 'true');
    const renderGutter = (src) => {
        const cnt = src.split('\n').length;
        gutter.textContent = Array.from({ length: cnt }, (_, i) => String(i + 1)).join('\n');
    };
    if (!isMermaid) renderGutter(rawCode);
    else gutter.hidden = true;

    const pre = doc.createElement('pre');
    pre.className = 'assistant-code-pre';
    pre.setAttribute('data-raw-code', rawCode);
    const code = doc.createElement('code');
    if (safeLang) code.className = 'language-' + safeLang;
    highlightCodeInto(doc, code, rawCode, safeLang);
    pre.append(code);

    const refreshDisplayedCode = (newSrc) => {
        if (typeof code.replaceChildren === 'function') code.replaceChildren();
        else if (Array.isArray(code.children)) code.children.length = 0;
        highlightCodeInto(doc, code, newSrc, safeLang);
        renderGutter(newSrc);
        lineCountEl.textContent = `${newSrc.split('\n').length} dòng${newSrc !== blockState.originalCode ? ' · Đã sửa' : ''}`;
    };

    if (!isMermaid && !isStreaming) {
        const editBtn = doc.createElement('button');
        editBtn.type = 'button';
        editBtn.className = 'assistant-code-btn assistant-code-edit';
        editBtn.textContent = 'Chỉnh sửa';
        editBtn.setAttribute('title', 'Mở trình soạn thảo Monaco / Chỉnh sửa cục bộ');
        editBtn.setAttribute('aria-label', 'Chỉnh sửa đoạn mã');
        editBtn.addEventListener('click', () => {
            openCodeWorkspaceModal(doc, blockState, {
                initialMode: 'edit',
                triggerBtn: editBtn,
                onDraftChange: refreshDisplayedCode,
            });
        });
        decorateButtonIcon(doc, editBtn, 'edit', 'Chỉnh sửa');

        const menuWrap = doc.createElement('div');
        menuWrap.className = 'assistant-table-menu-wrap';
        const moreBtn = doc.createElement('button');
        moreBtn.type = 'button';
        moreBtn.className = 'assistant-code-btn';
        moreBtn.textContent = 'Thêm ▾';
        moreBtn.setAttribute('title', 'Tùy chọn mã nguồn: tìm kiếm, định dạng, so sánh, tải xuống');
        moreBtn.setAttribute('aria-haspopup', 'menu');
        moreBtn.setAttribute('aria-expanded', 'false');

        const menuPanel = doc.createElement('div');
        menuPanel.className = 'assistant-table-menu';
        menuPanel.setAttribute('role', 'menu');
        menuPanel.hidden = true;
        moreBtn.addEventListener('click', () => {
            toggleRichDropdown(doc, menuWrap, moreBtn, menuPanel);
        });

        const addMenu = (label, tip, fn) => {
            if (/^(?:Tải|Xuất)/u.test(label)) return null;
            const it = doc.createElement('button');
            it.type = 'button';
            it.className = 'assistant-table-menu-item';
            it.setAttribute('role', 'menuitem');
            it.textContent = label;
            it.title = tip;
            it.addEventListener('click', () => {
                menuPanel.hidden = true;
                moreBtn.setAttribute('aria-expanded', 'false');
                fn();
            });
            menuPanel.append(it);
        };

        addMenu('Tìm kiếm trong mã', 'Tìm từ khóa trong đoạn mã', () => {
            inlineSearchBar.hidden = !inlineSearchBar.hidden;
            if (!inlineSearchBar.hidden) inlineSearchInput.focus?.();
        });
        addMenu('Định dạng mã (Format)', 'Chuẩn hóa định dạng cục bộ (0 API)', () => {
            const res = formatCodeLocally(blockState.editedCode, blockState.lang);
            if (res.ok && res.changed) {
                blockState.editedCode = res.formatted;
                refreshDisplayedCode(blockState.editedCode);
            }
        });
        addMenu('So sánh phiên bản (Diff)', 'So sánh mã gốc với mã đã chỉnh sửa', () => {
            openCodeWorkspaceModal(doc, blockState, {
                initialMode: 'diff',
                triggerBtn: moreBtn,
                onDraftChange: refreshDisplayedCode,
            });
        });
        addMenu('Bật / tắt số dòng', 'Ẩn hoặc hiện cột số dòng', () => {
            gutter.hidden = !gutter.hidden;
        });
        addMenu('Bật / tắt xuống dòng (Wrap)', 'Bật hoặc tắt tự động xuống dòng', () => {
            let wrappedNow;
            if (pre.classList) wrappedNow = pre.classList.toggle('is-wrapped');
            else {
                const had = pre.className.includes('is-wrapped');
                pre.className = had ? pre.className.replace(/\bis-wrapped\b/g, '').trim() : `${pre.className} is-wrapped`.trim();
                wrappedNow = !had;
            }
            // Hide flat line-number gutter while wrapped so line numbers never misalign with wrapped lines
            gutter.hidden = wrappedNow;
        });
        addMenu('Tải file mã nguồn', 'Tải tệp với phần mở rộng phù hợp', () => {
            const fname = sanitizeExportFilename(blockState.filename || '', blockState.lang, false);
            downloadCodeBlob(doc, blockState.editedCode, fname);
        });
        addMenu('Xem mã nguồn gốc', 'Khôi phục hiển thị mã gốc từ câu trả lời', () => {
            blockState.editedCode = blockState.originalCode;
            refreshDisplayedCode(blockState.originalCode);
        });

        menuWrap.append(moreBtn, menuPanel);
        actions.append(copyBtn);
    } else {
        actions.append(copyBtn);
    }

    header.append(actions);
    bodyWrap.append(gutter, pre);
    wrap.append(header, inlineSearchBar, bodyWrap);

    if (isStreaming) {
        const hint = doc.createElement('div');
        hint.className = 'assistant-table-notice';
        hint.textContent = 'Đang nhận đoạn mã… (tính năng chỉnh sửa sẽ bật sau khi hoàn tất)';
        wrap.append(hint);
    }

    return wrap;
}

/**
 * Multi-file Tabbed Code Viewer (Section XV):
 * Groups consecutive code blocks ONLY when every block has an explicit filename in fence metadata.
 * Never fabricates filenames or folder relationships.
 */
export function createMultiFileCodeViewer(doc, fileTokens) {
    const container = doc.createElement('section');
    container.className = 'assistant-multifile-viewer';
    container.setAttribute('role', 'region');
    container.setAttribute('aria-label', `Nhóm ${fileTokens.length} tệp mã nguồn`);

    const tabBar = doc.createElement('div');
    tabBar.className = 'assistant-multifile-tabs';
    tabBar.setAttribute('role', 'tablist');

    const panelsHost = doc.createElement('div');
    panelsHost.className = 'assistant-multifile-panels';

    const panels = [];
    const tabs = [];

    fileTokens.forEach((ft, idx) => {
        const tab = doc.createElement('button');
        tab.type = 'button';
        tab.className = idx === 0 ? 'assistant-multifile-tab is-active' : 'assistant-multifile-tab';
        tab.setAttribute('role', 'tab');
        tab.setAttribute('aria-selected', String(idx === 0));
        tab.textContent = ft.filename;
        tab.addEventListener('click', () => {
            tabs.forEach((t, i) => {
                t.className = i === idx ? 'assistant-multifile-tab is-active' : 'assistant-multifile-tab';
                t.setAttribute('aria-selected', String(i === idx));
            });
            panels.forEach((p, i) => { p.hidden = i !== idx; });
        });
        tabs.push(tab);
        tabBar.append(tab);

        const panel = createCodeBlockElement(doc, ft.langInfo, ft.lines);
        panel.hidden = idx !== 0;
        panels.push(panel);
        panelsHost.append(panel);
    });

    container.append(tabBar, panelsHost);
    return container;
}
