/**
 * Academic Citation Generator (APA 7, IEEE, BibTeX) & Offline SVG QR Code Encoder.
 * - Chỉ sử dụng dữ liệu thực tế của tài liệu, không bịa tác giả, năm hay DOI.
 * - Pure SVG DOM (createElementNS), không dùng innerHTML và không phụ thuộc CDN ngoài.
 */

function cleanMeta(value) {
    if (value === null || value === undefined) return "";
    const trimmed = String(value).trim();
    if (!trimmed || /^(?:chưa cập nhật|chưa rõ|null|undefined)$/i.test(trimmed)) return "";
    return trimmed;
}

function extractYear(isoOrYear) {
    const str = cleanMeta(isoOrYear);
    const match = str.match(/\b(19|20)\d{2}\b/);
    return match ? match[0] : "";
}

function buildBibKey(meta) {
    const authorPart = cleanMeta(meta.author)
        .normalize("NFKD").replace(/[\u0300-\u036f]/g, "")
        .replace(/đ/g, "d").replace(/Đ/g, "D")
        .split(/\s+/).filter(Boolean).pop() || "edurepo";
    const yearPart = extractYear(meta.publishedAt) || "nd";
    const idPart = cleanMeta(meta.id) || "doc";
    return `${authorPart.toLowerCase().replace(/[^a-z0-9]/g, "") || "edurepo"}${yearPart}_doc${idPart}`;
}

function escapeBibtex(value) {
    return String(value ?? "")
        .replaceAll("\\", "\\\\")
        .replaceAll("{", "\\{")
        .replaceAll("}", "\\}");
}

export function formatCitation(meta, style = "apa") {
    const title = cleanMeta(meta?.title) || "Tài liệu học thuật";
    const author = cleanMeta(meta?.author);
    const year = extractYear(meta?.publishedAt);
    const department = cleanMeta(meta?.department);
    const url = cleanMeta(meta?.url);

    if (style === "ieee") {
        const parts = [];
        if (author) parts.push(author);
        parts.push(`"${title}"`);
        if (department) parts.push(department);
        parts.push("EduRepo");
        if (year) parts.push(year);
        let text = parts.join(", ") + ".";
        if (url) text += ` [Trực tuyến]. Địa chỉ: ${url}`;
        return text;
    }

    if (style === "bibtex") {
        const key = buildBibKey(meta || {});
        const lines = [`@misc{${key},`];
        if (author) lines.push(`  author = {${escapeBibtex(author)}},`);
        lines.push(`  title = {${escapeBibtex(title)}},`);
        if (year) lines.push(`  year = {${year}},`);
        lines.push(`  publisher = {EduRepo}${department ? ` — ${escapeBibtex(department)}` : ""},`);
        if (url) lines.push(`  howpublished = {\\url{${escapeBibtex(url)}}}`);
        else lines[lines.length - 1] = lines[lines.length - 1].replace(/,$/, "");
        lines.push("}");
        return lines.join("\n");
    }

    // Default: APA 7th edition
    const yearSegment = year ? `(${year})` : "(n.d.)";
    const publisher = department ? `EduRepo, ${department}` : "EduRepo";
    const head = author
        ? `${author}. ${yearSegment}. ${title}. ${publisher}.`
        : `${title}. ${yearSegment}. ${publisher}.`;
    return url ? `${head} ${url}` : head;
}

// ============================================================================
// Compact ISO/IEC 18004 QR Code Matrix Generator (Byte Mode, ECC Level L, V1-V6)
// ============================================================================

const QR_VERSIONS = [
    null,
    { size: 21, totalCodewords: 26, ecCodewords: 7, dataCodewords: 19, align: [] },
    { size: 25, totalCodewords: 44, ecCodewords: 10, dataCodewords: 34, align: [6, 18] },
    { size: 29, totalCodewords: 70, ecCodewords: 15, dataCodewords: 55, align: [6, 22] },
    { size: 33, totalCodewords: 100, ecCodewords: 20, dataCodewords: 80, align: [6, 26] },
    { size: 37, totalCodewords: 134, ecCodewords: 26, dataCodewords: 108, align: [6, 30] },
    { size: 41, totalCodewords: 172, ecCodewords: 36, dataCodewords: 136, blocks: 2, align: [6, 34] }
];

const GF_EXP = new Uint8Array(512);
const GF_LOG = new Uint8Array(256);
(() => {
    let x = 1;
    for (let i = 0; i < 255; i++) {
        GF_EXP[i] = x;
        GF_LOG[x] = i;
        x <<= 1;
        if (x & 0x100) x ^= 0x11d;
    }
    for (let i = 255; i < 512; i++) GF_EXP[i] = GF_EXP[i - 255];
})();

function gfMul(a, b) {
    return a === 0 || b === 0 ? 0 : GF_EXP[GF_LOG[a] + GF_LOG[b]];
}

function rsGeneratorPoly(degree) {
    let poly = [1];
    for (let i = 0; i < degree; i++) {
        const next = new Array(poly.length + 1).fill(0);
        for (let j = 0; j < poly.length; j++) {
            next[j] ^= poly[j];
            next[j + 1] ^= gfMul(poly[j], GF_EXP[i]);
        }
        poly = next;
    }
    return poly;
}

function rsComputeEc(data, ecCount) {
    const gen = rsGeneratorPoly(ecCount);
    const buf = new Array(data.length + ecCount).fill(0);
    for (let i = 0; i < data.length; i++) buf[i] = data[i];
    for (let i = 0; i < data.length; i++) {
        const coef = buf[i];
        if (coef !== 0) {
            for (let j = 0; j < gen.length; j++) {
                buf[i + j] ^= gfMul(gen[j], coef);
            }
        }
    }
    return buf.slice(data.length);
}

export function generateQrMatrix(text) {
    const bytes = Array.from(new TextEncoder().encode(String(text || "")));
    let version = 1;
    while (version < QR_VERSIONS.length && (bytes.length + 3) > QR_VERSIONS[version].dataCodewords) {
        version++;
    }
    if (version >= QR_VERSIONS.length) {
        // Fallback: truncate overly long query string so QR remains compact and scannable
        version = QR_VERSIONS.length - 1;
        bytes.length = Math.min(bytes.length, QR_VERSIONS[version].dataCodewords - 3);
    }

    const spec = QR_VERSIONS[version];
    const bits = [];
    const pushBits = (val, len) => {
        for (let i = len - 1; i >= 0; i--) bits.push((val >>> i) & 1);
    };
    pushBits(0b0100, 4); // Byte mode
    pushBits(bytes.length, 8);
    for (const b of bytes) pushBits(b, 8);
    const maxDataBits = spec.dataCodewords * 8;
    for (let i = 0; i < 4 && bits.length < maxDataBits; i++) bits.push(0);
    while (bits.length % 8 !== 0) bits.push(0);

    const dataCodewords = [];
    for (let i = 0; i < bits.length; i += 8) {
        let byteVal = 0;
        for (let j = 0; j < 8; j++) byteVal = (byteVal << 1) | bits[i + j];
        dataCodewords.push(byteVal);
    }
    const padBytes = [0xec, 0x11];
    let padIdx = 0;
    while (dataCodewords.length < spec.dataCodewords) {
        dataCodewords.push(padBytes[padIdx++ % 2]);
    }

    let finalCodewords;
    if (spec.blocks === 2) {
        const halfData = spec.dataCodewords / 2;
        const halfEc = spec.ecCodewords / 2;
        const d1 = dataCodewords.slice(0, halfData);
        const d2 = dataCodewords.slice(halfData);
        const e1 = rsComputeEc(d1, halfEc);
        const e2 = rsComputeEc(d2, halfEc);
        finalCodewords = [];
        for (let i = 0; i < halfData; i++) { finalCodewords.push(d1[i], d2[i]); }
        for (let i = 0; i < halfEc; i++) { finalCodewords.push(e1[i], e2[i]); }
    } else {
        const ec = rsComputeEc(dataCodewords, spec.ecCodewords);
        finalCodewords = dataCodewords.concat(ec);
    }

    const n = spec.size;
    const matrix = Array.from({ length: n }, () => new Array(n).fill(false));
    const reserved = Array.from({ length: n }, () => new Array(n).fill(false));

    const setMod = (r, c, dark) => {
        if (r >= 0 && r < n && c >= 0 && c < n) {
            matrix[r][c] = dark;
            reserved[r][c] = true;
        }
    };

    const drawFinder = (top, left) => {
        for (let r = -1; r <= 7; r++) {
            for (let c = -1; c <= 7; c++) {
                const dark = r >= 0 && r <= 6 && c >= 0 && c <= 6 && (
                    r === 0 || r === 6 || c === 0 || c === 6 || (r >= 2 && r <= 4 && c >= 2 && c <= 4)
                );
                setMod(top + r, left + c, dark);
            }
        }
    };
    drawFinder(0, 0);
    drawFinder(0, n - 7);
    drawFinder(n - 7, 0);

    for (let i = 8; i < n - 8; i++) {
        setMod(6, i, i % 2 === 0);
        setMod(i, 6, i % 2 === 0);
    }
    if (spec.align.length >= 2) {
        const center = spec.align[1];
        for (let dr = -2; dr <= 2; dr++) {
            for (let dc = -2; dc <= 2; dc++) {
                const dark = Math.max(Math.abs(dr), Math.abs(dc)) !== 1;
                setMod(center + dr, center + dc, dark);
            }
        }
    }
    setMod(n - 8, 8, true);

    // Reserve format info strips
    for (let i = 0; i <= 8; i++) {
        reserved[8][i] = true;
        reserved[i][8] = true;
    }
    for (let i = n - 8; i < n; i++) {
        reserved[8][i] = true;
        reserved[i][8] = true;
    }

    // Place data bits with mask pattern 0: (r + c) % 2 === 0
    const allBits = [];
    for (const cw of finalCodewords) {
        for (let i = 7; i >= 0; i--) allBits.push((cw >>> i) & 1);
    }
    let bitIdx = 0;
    let upward = true;
    for (let col = n - 1; col > 0; col -= 2) {
        if (col === 6) col--;
        for (let step = 0; step < n; step++) {
            const row = upward ? n - 1 - step : step;
            for (let dx = 0; dx < 2; dx++) {
                const c = col - dx;
                if (reserved[row][c]) continue;
                const bit = bitIdx < allBits.length ? allBits[bitIdx++] : 0;
                matrix[row][c] = Boolean(bit ^ (((row + c) % 2) === 0 ? 1 : 0));
            }
        }
        upward = !upward;
    }

    // Format info for ECC Level L (01) + Mask 0 (000) -> 15-bit BCH + XOR 0x5412 = 0x77c4
    const fmt = 0x77c4;
    const fmtBit = (i) => ((fmt >>> i) & 1) === 1;
    const rowCoords = [0, 1, 2, 3, 4, 5, 7, 8, n - 7, n - 6, n - 5, n - 4, n - 3, n - 2, n - 1];
    const colCoords = [n - 1, n - 2, n - 3, n - 4, n - 5, n - 6, n - 7, n - 8, 7, 5, 4, 3, 2, 1, 0];
    for (let i = 0; i < 15; i++) {
        const dark = fmtBit(i);
        matrix[8][colCoords[i]] = dark;
        matrix[rowCoords[i]][8] = dark;
    }
    return matrix;
}

export function renderQrSvg(doc, text, pixelSize = 176) {
    const matrix = generateQrMatrix(text);
    const n = matrix.length;
    const quiet = 4;
    const total = n + quiet * 2;
    const svgNs = "http://www.w3.org/2000/svg";
    const svg = doc.createElementNS(svgNs, "svg");
    svg.setAttribute("viewBox", `0 0 ${total} ${total}`);
    svg.setAttribute("width", String(pixelSize));
    svg.setAttribute("height", String(pixelSize));
    svg.setAttribute("role", "img");
    svg.setAttribute("aria-label", "Mã QR chia sẻ liên kết tài liệu");
    svg.setAttribute("class", "qr-code-svg");

    const bg = doc.createElementNS(svgNs, "rect");
    bg.setAttribute("width", String(total));
    bg.setAttribute("height", String(total));
    bg.setAttribute("fill", "#ffffff");
    svg.appendChild(bg);

    for (let r = 0; r < n; r++) {
        for (let c = 0; c < n; c++) {
            if (!matrix[r][c]) continue;
            const rect = doc.createElementNS(svgNs, "rect");
            rect.setAttribute("x", String(c + quiet));
            rect.setAttribute("y", String(r + quiet));
            rect.setAttribute("width", "1");
            rect.setAttribute("height", "1");
            rect.setAttribute("fill", "#0f172a");
            svg.appendChild(rect);
        }
    }
    return svg;
}
