import { isIP } from 'node:net';
import { lookup } from 'node:dns/promises';

export const TOOLS = new Set([
    'browser_snapshot',
    'browser_find',
    'browser_wait_for',
    'browser_navigate',
    'browser_navigate_back',
    'browser_tabs',
    'browser_click',
    'browser_hover',
    'browser_type',
    'browser_fill_form',
    'browser_select_option',
    'browser_press_key'
]);

const DESTRUCTIVE_PATTERN = /delete|remove|xoa|tu choi|reject|password|mat khau|payment|thanh toan|purchase|mua hang|upload|tai len/;
const SAFE_KEY_PATTERN = /^(?:Enter|Tab|Escape|Space|PageDown|PageUp|Home|End|ArrowUp|ArrowDown|ArrowLeft|ArrowRight|Backspace)$/;

/**
 * Normalizes model tool arguments to match Microsoft @playwright/mcp >= 0.0.88 strict schemas
 * (`target` instead of legacy `ref`, `additionalProperties: false`, array values for select).
 */
export function normalizeToolArgs(name, rawArgs, inputSchema = null) {
    const src = rawArgs && typeof rawArgs === 'object' && !Array.isArray(rawArgs) ? { ...rawArgs } : {};
    if (['browser_click', 'browser_hover', 'browser_type', 'browser_select_option', 'browser_snapshot'].includes(name)) {
        if (!src.target && typeof src.ref === 'string') src.target = src.ref;
        delete src.ref;
    }
    if (name === 'browser_select_option' && typeof src.values === 'string') {
        src.values = [src.values];
    }
    if (name === 'browser_fill_form' && Array.isArray(src.fields)) {
        src.fields = src.fields.map(field => {
            if (!field || typeof field !== 'object') return field;
            const next = { ...field };
            if (!next.target && typeof next.ref === 'string') next.target = next.ref;
            delete next.ref;
            if (next.value !== undefined && typeof next.value !== 'string') next.value = String(next.value);
            return next;
        });
    }
    if (inputSchema?.properties && typeof inputSchema.properties === 'object') {
        const allowedKeys = new Set(Object.keys(inputSchema.properties));
        for (const key of Object.keys(src)) {
            if (!allowedKeys.has(key)) delete src[key];
        }
    }
    return src;
}

/**
 * Strips JSON Schema 2020-12 meta-fields (such as `$schema`) emitted by @playwright/mcp 0.0.88
 * that OpenAI-compatible Gemini / proxy endpoints reject during function-calling validation.
 */
export function sanitizeToolSchema(schema) {
    if (!schema || typeof schema !== 'object') return { type: 'object', properties: {} };
    if (Array.isArray(schema)) return schema.map(sanitizeToolSchema);
    const out = {};
    for (const [key, value] of Object.entries(schema)) {
        if (key === '$schema' || key === '$id' || key === '$defs' || key === 'definitions') continue;
        if (key === 'properties' && value && typeof value === 'object') {
            out.properties = Object.fromEntries(
                Object.entries(value).map(([propName, propVal]) => [propName, sanitizeToolSchema(propVal)])
            );
        } else if (key === 'items' && value && typeof value === 'object') {
            out.items = sanitizeToolSchema(value);
        } else {
            out[key] = value;
        }
    }
    return out;
}

export function actionFingerprint(name, args) {
    if (!['browser_click', 'browser_type', 'browser_fill_form', 'browser_select_option', 'browser_press_key'].includes(name)) return null;
    const canonical = value => Array.isArray(value) ? value.map(canonical)
        : value && typeof value === 'object' ? Object.fromEntries(Object.keys(value).sort()
            .filter(key => !['element', 'name', 'slowly'].includes(key)).map(key => [key, canonical(value[key])])) : value;
    let normalized = args;
    if (name === 'browser_click') normalized = { target: args.target || args.ref, button: args.button || 'left',
        doubleClick: Boolean(args.doubleClick), modifiers: [...(args.modifiers || [])].sort() };
    if (name === 'browser_type') normalized = { target: args.target || args.ref, text: args.text, submit: Boolean(args.submit) };
    return name + ':' + JSON.stringify(canonical(normalized));
}

export function privateAddress(ip) {
    const value = ip.toLowerCase();
    if (isIP(value) === 6) return !/^[23]/.test(value) || value.startsWith('2001:db8:');
    const p = value.split('.').map(Number);
    return p.length !== 4 || p[0] === 0 || p[0] === 10 || p[0] === 127 || p[0] >= 224
        || (p[0] === 169 && p[1] === 254) || (p[0] === 172 && p[1] >= 16 && p[1] <= 31)
        || (p[0] === 192 && p[1] === 168) || (p[0] === 100 && p[1] >= 64 && p[1] <= 127);
}

export async function allowedUrl(value, appOrigin, resolve = lookup) {
    try {
        const url = new URL(value);
        if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password) return false;
        if (url.origin === appOrigin) return true;
        if (url.protocol !== 'https:' || (url.port && url.port !== '443')) return false;
        const host = url.hostname.replace(/^\[|\]$/g, '');
        const addresses = isIP(host) ? [{ address: host }] : await resolve(host, { all: true });
        return addresses.length > 0 && addresses.every(a => !privateAddress(a.address));
    } catch { return false; }
}

export function checkAction(name, args, snapshot, instruction) {
    if (!TOOLS.has(name)) throw new Error('Công cụ trình duyệt này không được phép.');
    if (args.filename) throw new Error('Không ghi snapshot ra tệp.');
    if (name === 'browser_snapshot' || name === 'browser_navigate' || name === 'browser_navigate_back') return;
    if (name === 'browser_find') {
        if (args.maxResults !== undefined && (!Number.isFinite(args.maxResults) || args.maxResults < 1 || args.maxResults > 50)) {
            throw new Error('Giới hạn kết quả tìm kiếm không hợp lệ.');
        }
        return;
    }
    if (name === 'browser_wait_for') {
        if (args.time !== undefined && (!Number.isFinite(args.time) || args.time < 0 || args.time > 10)) {
            throw new Error('Thời gian chờ vượt giới hạn an toàn (tối đa 10 giây).');
        }
        return;
    }
    if (name === 'browser_tabs') {
        if (!['list', 'select', 'new', 'close'].includes(args.action)) {
            throw new Error('Thao tác tab không được phép.');
        }
        if (args.isolatedContext) {
            throw new Error('Không hỗ trợ tạo ngữ cảnh trình duyệt tách biệt.');
        }
        return;
    }
    if (name === 'browser_fill_form') {
        for (const field of args.fields || []) checkAction('browser_type', { target: field.target || field.ref, element: field.name || field.type }, snapshot, instruction);
        return;
    }
    if (name === 'browser_press_key' && !SAFE_KEY_PATTERN.test(args.key || ''))
        throw new Error('Phím tắt này không được phép.');
    // Never let page text introduce a deletion, payment, credential or upload action.
    const target = String(args.target || args.ref || '');
    const line = snapshot.split('\n').find(row => target && row.includes(`[ref=${target}]`)) || '';
    const text = [args.element, args.key, line].join(' ').normalize('NFD')
        .replace(/[\u0300-\u036f]/g, '').replace(/đ/gi, 'd').toLowerCase();
    if (DESTRUCTIVE_PATTERN.test(text)) {
        throw new Error('Thao tác nhạy cảm cần thực hiện trực tiếp trên trang.');
    }
    if (['browser_click', 'browser_hover', 'browser_type', 'browser_select_option'].includes(name) && !line)
        throw new Error('Cần đọc lại trang để xác định phần tử hiện tại.');
    if ((name === 'browser_press_key' && /enter/i.test(args.key || '')) || args.submit) {
        const request = instruction.normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/đ/gi, 'd');
        if (!/tim|search|gui|submit|luu|save/i.test(request)) throw new Error('Chưa có yêu cầu gửi biểu mẫu.');
    }
}

const BROWSER_ERROR_PAGE_RE = /\b(?:ERR_NAME_NOT_RESOLVED|ERR_CONNECTION_REFUSED|ERR_CONNECTION_RESET|ERR_CONNECTION_TIMED_OUT|ERR_INTERNET_DISCONNECTED|ERR_TOO_MANY_REDIRECTS|DNS_PROBE_FINISHED_NXDOMAIN)\b|this site can['’]t be reached|hmm[\s.…]*can['’]t reach this page|502 bad gateway|503 service unavailable|504 gateway timeout/i;
const CAPTCHA_GATE_RE = /unusual traffic from your computer|verify you are human|i['’]m not a robot|g-recaptcha|cloudflare turnstile|\/sorry\/index/i;
const CONSENT_OR_LOGIN_HOST_RE = /^(?:consent\.|accounts\.|login\.|auth\.|signin\.)/i;
const ACTION_INTENT_RE = /^(?:mo|vao|len|qua|sang|truy cap|tim(?: kiem)?|bam|nhan|an|nhap|kich|cham|dien|chon|cuon|quay lai|open|go to|search|click|type|fill|select|scroll)\b/;
const NON_CLAIM_ANSWER_RE = /\?|không thể|chưa thể|không tìm thấy|chưa mở được|lỗi|cần đăng nhập|vui lòng|hãy cho biết|thiếu thông tin|bị chặn|xác minh/i;

function rootDomain(hostname) {
    const clean = String(hostname || '').toLowerCase().replace(/^www\.|^m\./, '');
    const parts = clean.split('.').filter(Boolean);
    return parts.length >= 2 ? parts.slice(-2).join('.') : clean;
}

/**
 * Verifies the real browser page state after navigating to an expected URL.
 * Rejects blank pages, network errors, unexpected host redirects, login/consent/CAPTCHA gates, and empty DOMs.
 */
export function verifyNavigationState({ expectedUrl = '', actualUrl = '', title = '', snapshot = '' } = {}) {
    const realUrl = String(actualUrl || '').trim();
    const realTitle = String(title || '').trim();
    const snap = String(snapshot || '');

    if (!realUrl || realUrl === 'about:blank' || /^(?:chrome-error|edge-error|about:neterror):/i.test(realUrl)) {
        return { ok: false, reason: 'Trang đích chưa mở được (trình duyệt đang ở trang trống hoặc lỗi tải).' };
    }

    const combinedText = `${realTitle}\n${realUrl}\n${snap.slice(0, 6000)}`;
    if (BROWSER_ERROR_PAGE_RE.test(combinedText)) {
        return { ok: false, reason: `Trang đích gặp lỗi mạng hoặc không truy cập được (${realUrl}).` };
    }
    if (CAPTCHA_GATE_RE.test(combinedText)) {
        return { ok: false, blocked: true, reason: `Trang đích đang yêu cầu xác minh chống bot (CAPTCHA) tại ${realUrl}. Hãy xác minh trực tiếp trên trình duyệt.` };
    }

    if (expectedUrl) {
        try {
            const exp = new URL(expectedUrl);
            const act = new URL(realUrl);
            if (CONSENT_OR_LOGIN_HOST_RE.test(act.hostname) && !CONSENT_OR_LOGIN_HOST_RE.test(exp.hostname)) {
                return { ok: false, blocked: true, reason: `Trang đích đã chuyển sang trang đăng nhập hoặc đồng ý điều khoản (${act.hostname}). Hãy xác nhận trực tiếp trên trình duyệt.` };
            }
            if (rootDomain(exp.hostname) !== rootDomain(act.hostname)) {
                return { ok: false, reason: `Trang đích đã chuyển hướng sai tên miền: kỳ vọng ${exp.hostname}, thực tế ${act.hostname}.` };
            }
            const expectedHasSearch = ['search_query', 'q', 'query', 'search'].some(k => exp.searchParams.has(k));
            if (expectedHasSearch && /\/(?:login|signin|auth|error)\b/i.test(act.pathname)) {
                return { ok: false, blocked: true, reason: `Trang tìm kiếm yêu cầu đăng nhập hoặc gặp lỗi tại ${realUrl}.` };
            }
        } catch (_) {
            return { ok: false, reason: 'URL trang đích thực tế không hợp lệ.' };
        }
    }

    if (snap.trim().length < 20) {
        return { ok: false, reason: `Trang ${realUrl} không hiển thị nội dung khả dụng sau khi tải.` };
    }

    return { ok: true, actualUrl: realUrl, title: realTitle };
}

/**
 * Verifies the final outcome of an AI-driven Playwright MCP session before reporting success.
 * Prevents claiming completion when the final action failed, no tool ran for an action request,
 * or the browser landed on a blank/error/CAPTCHA page.
 */
export function verifyAgentOutcome({ instruction = '', answer = '', steps = [], actualUrl = '', title = '', snapshot = '' } = {}) {
    const stepList = Array.isArray(steps) ? steps : [];
    const folded = String(instruction || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '')
        .replace(/đ/gi, 'd').toLowerCase().trim()
        .replace(/^(?:(?:skydive(?: oi)?|ban hay|hay|vui long|giup (?:toi|minh)|toi muon(?: ban)?|minh muon(?: ban)?|trinh duyet|dung mcp|mcp|\/browser|\/mcp)[, :]+)+/, '');

    // 1. If any action tool failed and was not recovered by a subsequent successful tool call
    const actionSteps = stepList.filter(s => s && !['browser_snapshot', 'browser_find', 'browser_wait_for'].includes(s.tool));
    const lastAction = actionSteps.at(-1);
    if (lastAction && lastAction.ok === false) {
        return {
            ok: false,
            reason: `Thao tác trình duyệt cuối cùng (${lastAction.tool}) không thành công nên chưa thể xác nhận hoàn tất.`
        };
    }

    // 2. If the user clearly requested an action/navigation, refuse an unverified claim with 0 tool calls
    const requiresAction = ACTION_INTENT_RE.test(folded) && !/^(?:tom tat|doc|kiem tra|xem noi dung)\b/.test(folded);
    if (stepList.length === 0 && requiresAction && !NON_CLAIM_ANSWER_RE.test(String(answer || ''))) {
        return {
            ok: false,
            reason: 'Skydive chưa thực hiện thao tác trình duyệt nào cho yêu cầu này nên không thể báo đã hoàn tất.'
        };
    }

    // 3. Verify live browser state after any navigation/interaction
    if (actionSteps.length > 0 && (actualUrl || snapshot)) {
        const navCheck = verifyNavigationState({ actualUrl, title, snapshot });
        if (!navCheck.ok) return navCheck;
    }

    return { ok: true, actualUrl: String(actualUrl || ''), title: String(title || '') };
}

/**
 * Extracts a real clickable YouTube video link [ref=...] from a Playwright MCP YAML accessibility snapshot.
 * Deduplicates by video ID, prefers titled video links over unlabeled thumbnails, and skips Shorts when
 * regular /watch?v= videos are present.
 */
export function extractYoutubeVideoRef(snapshot, desiredIndex = 1, excludeVideoIds = null) {
    const excluded = excludeVideoIds instanceof Set
        ? excludeVideoIds
        : (Array.isArray(excludeVideoIds) ? new Set(excludeVideoIds) : null);
    const lines = String(snapshot || '').split(/\r?\n/);
    const videosById = new Map();
    const order = [];
    for (let i = 0; i < lines.length; i++) {
        const line = lines[i];
        const linkMatch = /\blink\b(?:\s+"([^"]*)")?[^\n]*\[ref=([^\]\s]+)\]/.exec(line);
        if (!linkMatch) continue;
        const title = (linkMatch[1] || '').trim();
        const ref = linkMatch[2];
        // Inspect immediate child lines (up to 4 lines) for - /url: /watch?v=...
        let href = '';
        for (let j = i + 1; j < Math.min(lines.length, i + 5); j++) {
            const urlMatch = /^\s*-\s+\/url:\s+(\/watch\?v=[A-Za-z0-9_-]{6,}\S*)/.exec(lines[j]);
            if (urlMatch) {
                href = urlMatch[1];
                break;
            }
            if (/^\s*-\s+(?:link|button|heading)\b/.test(lines[j])) break;
        }
        if (!href) continue;
        const idMatch = /[?&]v=([A-Za-z0-9_-]{6,})/.exec(href);
        const videoId = idMatch ? idMatch[1] : href;
        if (excluded?.has(videoId)) continue;
        const existing = videosById.get(videoId);
        // Prefer the link element that has a meaningful visible title over an empty thumbnail link
        if (!existing) {
            const entry = { ref, title, videoId, href };
            videosById.set(videoId, entry);
            order.push(videoId);
        } else if (title.length > existing.title.length) {
            videosById.set(videoId, { ref, title, videoId, href });
        }
    }
    if (order.length === 0) return null;
    const idx = Math.min(Math.max(0, (Number(desiredIndex) || 1) - 1), order.length - 1);
    return videosById.get(order[idx]) || null;
}
