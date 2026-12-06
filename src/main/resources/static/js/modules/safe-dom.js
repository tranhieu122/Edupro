/**
 * Tiện ích tạo DOM an toàn chống XSS cho toàn bộ frontend EduRepo.
 * Không sử dụng innerHTML cho dữ liệu không tin cậy từ API, người dùng hoặc AI.
 */

export function escapeHtml(value) {
    return String(value ?? "")
        .replaceAll("&", "&amp;")
        .replaceAll("<", "&lt;")
        .replaceAll(">", "&gt;")
        .replaceAll('"', "&quot;")
        .replaceAll("'", "&#39;");
}

/**
 * Chỉ cho phép URL tương đối an toàn (/, #) hoặc http(s)://.
 * Chặn javascript:, data:, vbscript:, protocol-relative //evil.test.
 */
export function sanitizeUrl(rawUrl, fallback = "") {
    if (typeof rawUrl !== "string") return fallback;
    const trimmed = rawUrl.trim();
    if (!trimmed) return fallback;
    if (trimmed.startsWith("#")) return trimmed;
    if (trimmed.startsWith("/") && !trimmed.startsWith("//") && !trimmed.includes("\\")) {
        return trimmed;
    }
    try {
        const parsed = new URL(trimmed);
        if (parsed.protocol === "http:" || parsed.protocol === "https:") {
            return parsed.href;
        }
    } catch {
        return fallback;
    }
    return fallback;
}

export function sanitizeCssColor(color, fallback = "#2563eb") {
    const str = String(color ?? "").trim();
    if (/^#[0-9a-f]{3,8}$/i.test(str) || /^(?:rgb|hsl)a?\([\d\s.,%/-]+\)$/i.test(str) || /^var\(--[a-z0-9-]+\)$/i.test(str)) {
        return str;
    }
    return fallback;
}

export function clearChildren(node) {
    if (!node) return;
    while (node.firstChild) {
        node.removeChild(node.firstChild);
    }
}

export function createEl(doc, tag, options = {}, children = []) {
    const node = doc.createElement(tag);
    if (options.className) node.className = options.className;
    if (options.text !== undefined) node.textContent = String(options.text);
    if (options.type !== undefined) node.type = options.type;
    if (options.disabled !== undefined) node.disabled = Boolean(options.disabled);
    if (options.attrs) {
        for (const [key, val] of Object.entries(options.attrs)) {
            if (val !== undefined && val !== null) {
                node.setAttribute(key, String(val));
            }
        }
    }
    if (options.dataset) {
        for (const [key, val] of Object.entries(options.dataset)) {
            if (val !== undefined && val !== null) {
                node.dataset[key] = String(val);
            }
        }
    }
    for (const child of children) {
        if (child === null || child === undefined || child === false) continue;
        if (typeof child === "string" || typeof child === "number") {
            node.appendChild(doc.createTextNode(String(child)));
        } else {
            node.appendChild(child);
        }
    }
    return node;
}
