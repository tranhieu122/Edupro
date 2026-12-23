const LEAD_IN_PREFIX = /^(?:(?:skydive(?: oi)?|dung roi|u|o|a|ok|okay|nay|roi|ban hay|hay|vui long|giup (?:toi|minh)|cho (?:toi|minh)|toi muon(?: ban)?|minh muon(?: ban)?|ban co the|(?:khong phai|dung xem|bo qua)\s+(?:cai|video|clip|bai|trang)\s+(?:nay|do)(?:\s+nua)?|di chuot ra (?:ngoai|khoi (?:edurepo|website|trang web|web))|ra (?:ngoai|khoi (?:edurepo|website|trang web|web))|thoat (?:khoi )?(?:edurepo|website|trang web|web)|ngoai edurepo|(?:khong phai|dung|khong) (?:mo |tim(?: kiem)? |vao |xem )?(?:tren |trong |o )?edurepo(?: dau)?|(?:mo|tao|them|bat|sang|chuyen sang|qua) (?:(?:mot|1) )?(?:tab|tap) moi(?: (?:va|roi|xong|sau do|de))?|(?:o|trong) (?:tab|tap) moi|(?:mo|vao|tren) trinh duyet|dung mcp|mcp|please)[, :]+)+/;

const TRAILING_EXTERNAL_CLAUSE_UNI_RE = /(?:\s*,?\s*(?:chứ\s+)?(?:không\s+phải|đừng|không)\s+(?:mở|tìm(?:\s+kiếm)?|vào|xem|chạy|ở|làm)?\s*(?:trên|trong|ở|của)?\s*edurepo(?:\s+(?:đâu|nhé|nha|nhỉ|ạ|ấy|đấy))?|\s*,?\s*(?:ở\s+)?(?:ngoài|ra\s+ngoài|ra\s+khỏi)\s+(?:edurepo|website|trang\s+web)(?:\s+(?:nhé|nha|ấy|đấy))?|\s*,?\s*(?:ở|trong)\s+(?:tab|tap|táp)\s+mới(?:\s+(?:nhé|nha|ấy|đấy))?)+[.!?]*$/iu;

const NEW_TAB_CUE_RE = /\b(?:(?:mo|tao|them|bat|sang|chuyen sang|qua|o|trong)\s+(?:(?:mot|1)\s+)?(?:tab|tap)\s+moi|(?:tab|tap)\s+moi)\b/;
const BARE_NEW_TAB_RE = /^(?:(?:mo|tao|them|bat|sang|chuyen sang|qua)\s+)?(?:(?:mot|1)\s+)?(?:tab|tap)\s+moi$/;
const CLOSE_TAB_RE = /^(?:dong|tat)\s+(?:tab|tap)(?:\s+(?:nay|hien tai))?$/;
const SWITCH_TAB_RE = /^(?:(?:chuyen(?:\s+sang|\s+qua|\s+ve)?|sang|qua|quay lai|tro lai|ve)\s+(?:tab|tap)(?:\s+(.+))?)$/;
const SWITCH_VIDEO_RE = /^(?:(?:(?:chon|trong|mo|doi|xem|phat|bat|chuyen(?:\s+(?:sang|qua))?|sang|qua|click(?:\s+vao)?|bam(?:\s+vao)?|nhan(?:\s+vao)?)\s+)?(?:(?:cho|giup)\s+(?:toi|minh)\s+)?(?:(?:mot|1|cai)\s+)?(?:video|clip|bai(?:\s+giang)?|tap)\s+(?:khac|tiep theo|sau|ke tiep|truoc|truoc do|moi|dau tien|thu\s+(?:nhat|hai|ba|tu|nam|sau|bay|tam|chin|muoi|\d+)|so\s+\d+)(?:\s+(?:o\s+ben\s+canh|ben\s+canh|ben\s+phai|trong\s+danh\s+sach(?:\s+phat)?|trong\s+playlist|tren\s+youtube|giup\s+(?:toi|minh)|cho\s+(?:toi|minh)|di|nhe|nha|nao|khac|nua|nay|kia))*|(?:doi|chuyen|qua|sang)\s+(?:(?:sang|qua)\s+)?(?:(?:cho|giup)\s+(?:toi|minh)\s+)?(?:(?:mot|1|cai)\s+)?(?:video|clip|bai(?:\s+giang)?)(?:\s+(?:khac|tiep theo|truoc|moi|ke tiep|sau|dau tien|thu\s+(?:nhat|hai|ba|tu|nam|sau|bay|tam|chin|muoi|\d+)|so\s+\d+))?(?:\s+(?:ben\s+phai|trong\s+danh\s+sach(?:\s+phat)?|trong\s+playlist|tren\s+youtube|giup\s+(?:toi|minh)|cho\s+(?:toi|minh)|di|nhe|nha|nao))*)$/;

function parseVietnameseNumber(raw) {
    const s = String(raw || '').trim();
    if (!s) return NaN;
    if (/^\d+(?:[.,]\d+)?$/.test(s)) return Number(s.replace(',', '.'));
    const words = {
        mot: 1, hai: 2, ba: 3, bon: 4, tu: 4, nam: 5, sau: 6, bay: 7, tam: 8, chin: 9,
        muoi: 10, muoi_lam: 15, hai_muoi: 20, ba_muoi: 30, bon_muoi: 40, nam_muoi: 50, nua: 0.5
    };
    const key = s.replace(/\s+/g, '_');
    return Number.isFinite(words[key]) ? words[key] : NaN;
}

/**
 * Parses in-place video/media playback commands on the currently open YouTube/video tab:
 * seek ("tua đến đoạn giữa", "tua tới 15 phút", "tua nhanh 30 giây", "lùi lại 10 giây", "tua đến 10:30"),
 * pause/play, mute/unmute, volume, playback speed, captions, fullscreen.
 */
export function parseMediaControlCommand(value) {
    const folded = fold(String(value ?? '').normalize('NFC').trim())
        .replace(/[.!?,;:]+$/g, '').replace(/\s+/g, ' ').trim()
        .replace(/^(?:(?:skydive(?: oi)?|dung roi|u|o|ok|okay|nay|roi|ban hay|hay|vui long|giup (?:toi|minh)|cho (?:toi|minh)|toi muon(?: ban)?|minh muon(?: ban)?|please)[, :]+)+/, '');
    if (!folded) return null;
    if (/[?？]/u.test(folded) || /\b(?:la gi|tai sao|vi sao|the nao|lam sao|duoc khong)\b/.test(folded)) return null;

    // 1. Seek to semantic position: middle, start, end, fraction, percentage
    if (/^(?:(?:tua|nhay|chuyen|di|keo|luot)(?:\s+(?:video|clip))?\s+(?:den|toi|ra|vao|ve|sang)\s+)?(?:doan\s+giua|giua\s+(?:video|clip|bai)|chinh\s+giua|nua\s+(?:video|clip|bai)|mot\s+nua(?:\s+(?:video|clip))?)(?:\s+(?:video|clip|di|nhe|nha|giup\s+(?:toi|minh)|cho\s+(?:toi|minh)))*$/.test(folded)
        || /^(?:tua|nhay|chuyen|keo)(?:\s+(?:video|clip))?\s+(?:den|toi|ra|vao)?\s*(?:doan\s+)?giua(?:\s+(?:video|clip|di|nhe|nha|giup\s+(?:toi|minh)|cho\s+(?:toi|minh)))*$/.test(folded)) {
        return { mediaAction: 'seek', ratio: 0.5, label: 'đoạn giữa' };
    }
    if (/^(?:(?:tua|quay|tro|chuyen|ve|phat|xem)(?:\s+(?:video|clip))?\s+(?:lai\s+)?(?:ve\s+|tu\s+)?dau(?:\s+(?:video|clip))?|xem\s+lai\s+tu\s+dau|phat\s+lai\s+tu\s+dau|tua\s+ve\s+0)(?:\s+(?:di|nhe|nha|giup\s+(?:toi|minh)|cho\s+(?:toi|minh)))*$/.test(folded)) {
        return { mediaAction: 'seek', ratio: 0, label: 'đầu video' };
    }
    if (/^(?:tua|nhay|chuyen|keo)(?:\s+(?:video|clip))?\s+(?:den|toi|ra|gan)\s+(?:doan\s+)?(?:gan\s+)?cuoi(?:\s+(?:video|clip|di|nhe|nha|giup\s+(?:toi|minh)|cho\s+(?:toi|minh)))*$/.test(folded)) {
        return { mediaAction: 'seek', ratio: 0.85, label: 'đoạn cuối' };
    }
    const pctMatch = /^(?:tua|nhay|chuyen|keo)(?:\s+(?:video|clip))?\s+(?:den|toi|ra|ve)?\s*(\d{1,3})\s*(?:%|phan\s+tram)(?:\s+(?:video|clip|di|nhe|nha))*$/.exec(folded);
    if (pctMatch) {
        const pct = Math.max(0, Math.min(99, Number(pctMatch[1])));
        return { mediaAction: 'seek', ratio: pct / 100, label: `${pct}%` };
    }
    const fracMatch = /^(?:tua|nhay|chuyen|keo)(?:\s+(?:video|clip))?\s+(?:den|toi|ra|ve)?\s*(\d)\s*(?:\/|phan)\s*(\d)(?:\s+(?:video|clip|di|nhe|nha))*$/.exec(folded);
    if (fracMatch) {
        const num = Number(fracMatch[1]), den = Number(fracMatch[2]);
        if (den > 0 && num >= 0 && num < den) {
            return { mediaAction: 'seek', ratio: num / den, label: `${num}/${den} video` };
        }
    }

    // 2. Seek to exact timestamp: "tua đến 1:25:00", "tua đến 12:30", "tua đến phút 10", "tua tới 1 giờ 20 phút 15 giây"
    const clockMatch = /^(?:tua|nhay|chuyen|keo)(?:\s+(?:video|clip))?\s+(?:den|toi|ra|ve)?\s*(?:doan\s+|moc\s+|phut\s+)?(\d{1,2}):(\d{2})(?::(\d{2}))?(?:\s+(?:di|nhe|nha|giup\s+(?:toi|minh)|cho\s+(?:toi|minh)))*$/.exec(folded);
    if (clockMatch) {
        const a = Number(clockMatch[1]), b = Number(clockMatch[2]), c = clockMatch[3] !== undefined ? Number(clockMatch[3]) : null;
        const seconds = c !== null ? (a * 3600 + b * 60 + c) : (a * 60 + b);
        return { mediaAction: 'seek', seconds };
    }
    const absTimeMatch = /^(?:tua|nhay|chuyen|keo)(?:\s+(?:video|clip))?\s+(?:den|toi|ra|ve)\s+(?:doan\s+|moc\s+)?(?:(?:(\d{1,2})\s*(?:gio|tieng)\s*)?(?:(\d{1,3})\s*phut\s*)?(?:(\d{1,3})\s*giay)?|phut(?:\s+thu)?\s+(\d{1,3})(?:\s+(\d{1,2})\s*giay)?|giay(?:\s+thu)?\s+(\d{1,4}))(?:\s+(?:di|nhe|nha|giup\s+(?:toi|minh)|cho\s+(?:toi|minh)))*$/.exec(folded);
    if (absTimeMatch && (absTimeMatch[1] || absTimeMatch[2] || absTimeMatch[3] || absTimeMatch[4] || absTimeMatch[6])) {
        const h = Number(absTimeMatch[1] || 0);
        const m = Number(absTimeMatch[2] || absTimeMatch[4] || 0);
        const s = Number(absTimeMatch[3] || absTimeMatch[5] || absTimeMatch[6] || 0);
        return { mediaAction: 'seek', seconds: h * 3600 + m * 60 + s };
    }

    // 3. Relative seek forward/backward: "tua nhanh 30 giây", "tua tới 1 phút", "lùi lại 15 giây", "tua lại 20 giây"
    const relBackMatch = /^(?:(?:tua\s+(?:lai|lui|nguoc)|lui(?:\s+lai)?|quay\s+lai)(?:\s+(?:video|clip))?)(?:\s+(?:them\s+)?(\d{1,3}|mot|hai|ba|bon|nam|muoi|muoi\s+lam|hai\s+muoi|ba\s+muoi)\s*(phut|giay))?(?:\s+(?:di|nhe|nha|giup\s+(?:toi|minh)|cho\s+(?:toi|minh)))*$/.exec(folded);
    if (relBackMatch && (relBackMatch[2] || /^(?:tua\s+(?:lai|lui|nguoc)|lui(?:\s+lai)?)/.test(folded))) {
        const amount = relBackMatch[1] ? parseVietnameseNumber(relBackMatch[1]) : 15;
        const mult = relBackMatch[2] === 'phut' ? 60 : 1;
        if (Number.isFinite(amount) && amount > 0) {
            return { mediaAction: 'seek', deltaSeconds: -Math.round(amount * mult) };
        }
    }
    const relFwdMatch = /^(?:(?:tua\s+(?:nhanh|toi|di|len|them|qua|bo\s+qua)|bo\s+qua)(?:\s+(?:video|clip))?)(?:\s+(?:them\s+|len\s+)?(\d{1,3}|mot|hai|ba|bon|nam|muoi|muoi\s+lam|hai\s+muoi|ba\s+muoi)\s*(phut|giay))?(?:\s+(?:mot\s+chut|ty|ti|di|nhe|nha|giup\s+(?:toi|minh)|cho\s+(?:toi|minh)))*$/.exec(folded);
    if (relFwdMatch && (relFwdMatch[2] || /^tua\s+(?:nhanh|toi|di|len|them|qua)/.test(folded))) {
        const amount = relFwdMatch[1] ? parseVietnameseNumber(relFwdMatch[1]) : 15;
        const mult = relFwdMatch[2] === 'phut' ? 60 : 1;
        if (Number.isFinite(amount) && amount > 0) {
            return { mediaAction: 'seek', deltaSeconds: Math.round(amount * mult) };
        }
    }

    // 4. Pause / Play / Mute / Volume / Speed / Captions / Fullscreen
    if (/^(?:tam\s+dung(?:\s+(?:video|clip|phat))?|dung\s+(?:video|clip|phat)|pause(?:\s+video)?)(?:\s+(?:lai|di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'pause' };
    }
    if (/^(?:phat\s+tiep(?:\s+(?:video|clip))?|tiep\s+tuc\s+(?:phat|xem)(?:\s+(?:video|clip))?|chay\s+tiep(?:\s+(?:video|clip))?|bat\s+lai\s+(?:video|clip)|play(?:\s+video)?|resume(?:\s+video)?)(?:\s+(?:di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'play' };
    }
    if (/^(?:tat\s+(?:tieng|am\s+thanh|loa)(?:\s+(?:video|clip))?|mute(?:\s+video)?)(?:\s+(?:di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'mute' };
    }
    if (/^(?:bat\s+(?:tieng|am\s+thanh|loa)(?:\s+(?:video|clip))?|mo\s+(?:tieng|am\s+thanh)(?:\s+(?:video|clip))?|unmute(?:\s+video)?)(?:\s+(?:len|di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'unmute' };
    }
    if (/^(?:tang\s+am\s+luong|mo\s+to(?:\s+(?:tieng|loa|am\s+luong))?|to\s+(?:tieng|len)(?:\s+mot\s+chut)?)(?:\s+(?:len|di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'volume', delta: 0.2 };
    }
    if (/^(?:giam\s+am\s+luong|nho\s+(?:tieng|loa|am\s+luong)(?:\s+lai)?|ha\s+am\s+luong)(?:\s+(?:xuong|lai|di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'volume', delta: -0.2 };
    }
    const speedMatch = /^(?:(?:dat|chinh|chuyen|bat|tang|giam)?\s*toc\s+do(?:\s+(?:phat|video))?(?:\s+(?:len|ve|xuong|thanh|la))?\s*(\d(?:[.,]\d{1,2})?)x?|phat\s+nhanh\s*(\d(?:[.,]\d{1,2})?)x?)(?:\s+(?:di|nhe|nha))*$/.exec(folded);
    if (speedMatch) {
        const rate = Number((speedMatch[1] || speedMatch[2]).replace(',', '.'));
        if (Number.isFinite(rate) && rate >= 0.25 && rate <= 4) {
            return { mediaAction: 'speed', rate };
        }
    }
    if (/^(?:tang\s+toc\s+do(?:\s+(?:phat|video))?|phat\s+nhanh\s+hon|chay\s+nhanh\s+hon)(?:\s+(?:di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'speed', delta: 0.25 };
    }
    if (/^(?:giam\s+toc\s+do(?:\s+(?:phat|video))?|phat\s+cham\s+lai|chay\s+cham\s+lai)(?:\s+(?:di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'speed', delta: -0.25 };
    }
    if (/^(?:bat|mo)\s+phu\s+de(?:\s+(?:video|youtube))?(?:\s+(?:len|di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'captions', enabled: true };
    }
    if (/^(?:tat|an)\s+phu\s+de(?:\s+(?:video|youtube))?(?:\s+(?:di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'captions', enabled: false };
    }
    if (/^(?:(?:mo|bat|xem)\s+toan\s+man\s+hinh|toan\s+man\s+hinh|phong\s+to\s+(?:video|man\s+hinh)|fullscreen)(?:\s+(?:di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'fullscreen', enabled: true };
    }
    if (/^(?:thoat\s+toan\s+man\s+hinh|thu\s+nho\s+(?:video|man\s+hinh)|exit\s+fullscreen)(?:\s+(?:di|nhe|nha))*$/.test(folded)) {
        return { mediaAction: 'fullscreen', enabled: false };
    }
    return null;
}

const PUBLIC_SITES = {
    youtube: ['https://www.youtube.com/', '/results', 'search_query'],
    coursera: ['https://www.coursera.org/', '/search', 'query'],
    edx: ['https://www.edx.org/', '/search', 'q'],
    udemy: ['https://www.udemy.com/', '/courses/search/', 'q'],
    google: ['https://www.google.com/', '/search', 'q'],
    bing: ['https://www.bing.com/', '/search', 'q'],
    wikipedia: ['https://vi.wikipedia.org/', '/w/index.php', 'search'],
    github: ['https://github.com/', '/search', 'q']
};
const siteNames = Object.keys(PUBLIC_SITES).join('|');
const siteMentionRe = new RegExp(`\\b(?:${siteNames})(?:\\.com|\\.org)?\\b`, 'i');
const fold = value => value.normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/đ/gi, 'd').toLowerCase();

/**
 * Checks negation using original Vietnamese diacritics first so "Đúng rồi" / "Dùng trình duyệt"
 * are NEVER misclassified as "Đừng" (don't) after accent folding!
 * Also allows contrastive phrasing like "Không phải trên EduRepo, mở YouTube..." when targeting an external site or tab.
 */
function isNegatedCommand(original) {
    const nfc = String(original ?? '').normalize('NFC').trim().toLowerCase();
    const folded = fold(nfc);
    if (/^(?:khong phai|dung|khong)\s+(?:mo\s+|tim(?:\s+kiem)?\s+|vao\s+|xem\s+)?(?:tren\s+|trong\s+|o\s+)?edurepo\b/.test(folded)
        && (siteMentionRe.test(folded) || /\b(?:tab|tap)\b/.test(folded))) {
        return false;
    }
    // Contrastive correction like "Không phải video này, mở video thứ 3 đi" or "Đừng xem cái này nữa, đổi sang video khác"
    if (/^(?:khong phai|dung xem|bo qua)\s+(?:cai|video|clip|bai|trang)\s+(?:nay|do)(?:\s+nua)?[, :]+.+/.test(folded)) {
        return false;
    }
    if (/^(?:đừng|không|chớ|do not|don't)\b/u.test(nfc)) return true;
    if (/^(?:đúng|dùng)\b/u.test(nfc)) return false;
    // Allow unaccented "dung mo / dung vao / dung len / dung bam" as negation, never "dung roi" or "dung mcp"
    return /^(?:dung (?:mo|vao|len|bam|nhan|click|tim|truy cap)|khong (?:mo|vao|len|bam|nhan|click|tim|truy cap)|cho (?:mo|vao|bam))\b/.test(folded);
}

const IN_APP_EDUREPO_CUE_RE = /\b(?:edurepo|tai lieu|hoc lieu|giao trinh|nguoi dung|tai khoan|thanh vien|khoa (?:va|&) bo mon|bo mon|cho duyet|hang cho|kiem duyet|bao cao|thong ke|chi muc|rag|ai cache|da tac nhan|anh bia|quyen nop|audit|giao dien|che do toi|che do sang|dark mode|light mode|ho so|thu vien|chatbot|tro ly|trang chu|kho hoc lieu|kho tai lieu|pdf|dang nhap|dang tai lieu|cuoi trang|dau trang)\b/;

export function isBrowserRequest(value, active = false) {
    const original = String(value || '').normalize('NFC').trim();
    if (isNegatedCommand(original)) return false;
    const cleaned = original.replace(TRAILING_EXTERNAL_CLAUSE_UNI_RE, '').trim();
    const text = fold(cleaned).replace(/\s+/g, ' ').trim();
    const command = text.replace(LEAD_IN_PREFIX, '').replace(/^(?:(?:va|roi|sau do|xong(?: sau do)?)[, :]+)+/, '');
    if ((/[?？]/u.test(command) && !/https:\/\/\S*\?\S+/.test(command))) return false;
    if (/\b(?:la gi|nghia la|tai sao|vi sao|the nao|lam sao|duoc khong|co gi|khac gi)\b/.test(command)) return false;
    const navigation = skydiveNavigation(value);
    return Boolean(navigation?.url?.startsWith('https://') || navigation?.tabAction || navigation?.videoAction || navigation?.mediaAction)
        || /^(?:mo|vao|len|qua|sang|truy cap|open|go to)\s+(?!(?:edurepo|trang|kho|thu vien|tai lieu|giao trinh|bai|sach|ket qua|bo nho|giao dien|chatbot|tro ly|ho so|thong bao|bang dieu khien|dashboard|hang cho|nhat ky|cuoc tro chuyen|chat moi|man hinh|pdf|page|che do|nen toi|nen sang|dark|light|quan ly|quan tri|kiem duyet|bao cao|thong ke|chi muc|ai cache|da tac nhan|khoa (?:va|&) bo mon|bo mon|anh bia|yeu cau quyen nop|audit|\/|video|dau trang)\b)[\p{L}\p{N}][\p{L}\p{N} ._-]*(?:\s+(?:va|roi|sau do)\s+.+)?$/u.test(command)
        || /^(?:mo|vao|len|truy cap|di (?:den|toi)|open|go to)\s+(?:(?:trang|website|web|ung dung)\s+)?(?:https?:\/\/|www\.|[a-z0-9-]+\.[a-z]{2,})/i.test(command)
        || /^(?:mo|vao|truy cap|open)\s+(?:trang web|website)\b/.test(command)
        || /^(?:\/browser\b|\/mcp\b|trinh duyet\b|skydive[, ]+trinh duyet\b|dung mcp\b|mcp\b)/.test(text)
        || (active && !IN_APP_EDUREPO_CUE_RE.test(command)
            && /^(?:mo (?:ket qua|bai|trang web|video|khoa hoc)|tim(?: kiem)?|tom tat (?:trang|noi dung trang)|doc trang|dien (?:o|bieu mau)|quay lai|tiep tuc|bam|nhan|click|cuon)\b/.test(command));
}
export function browserInstruction(value) {
    return String(value || '').replace(/^(?:\/(?:browser|mcp)\s*|(?:Skydive[, ]+)?(?:trình duyệt|dùng\s+mcp|mcp)[, :]*\s*)/iu, '').trim();
}

const openSite = new RegExp(
    `^(?:mo|vao|len|qua|sang|di (?:den|toi)|open|go to) (?:trang (?:web )?)?(${siteNames})(?:[.]com|[.]org)?(?:[,.:]? (?:(?:va|roi|sau do|xong(?: sau do)?) )?(?:chi )?(?:(?:tim(?: kiem)?|kiem|tra cuu|search|mo|xem|phat|bat|chon|click(?: vao)?|bam(?: vao)?)(?: (?:va|roi) (?:mo|xem|phat|bat|chon))?(?: (?:(?:cho|giup) (?:toi|minh) )?(.*))?|(?:(?:cho|giup) (?:toi|minh) )?((?:(?:mot|1|cac|nhung) )?(?:video|clip|bai giang|khoa hoc|tai lieu|hoc lieu|kenh|bai|du an)\\b.*)|ve (.+)))?$`
);
const siteLeading = new RegExp(
    `^(?:(?:tren|o|trong|ngoai) )?(${siteNames})(?:[.]com|[.]org)?[,.:]? (?:(?:va|roi|sau do|xong(?: sau do)?) )?(?:(?:tim(?: kiem)?|kiem|tra cuu|search|mo|xem|phat|bat|chon|click(?: vao)?|bam(?: vao)?)(?: (?:va|roi) (?:mo|xem|phat|bat|chon))? (?:(?:cho|giup) (?:toi|minh) )?(.+)|(?:(?:cho|giup) (?:toi|minh) )?((?:(?:mot|1|cac|nhung) )?(?:video|clip|bai giang|khoa hoc|tai lieu|hoc lieu|kenh|bai|du an)\\b.+)|ve (.+))$`
);
const searchSite = new RegExp(
    `^(?:tim(?: kiem)?|kiem|tra cuu|search|mo|xem|phat|bat|chon) (?:(?:cho|giup) (?:toi|minh) )?(.+) (?:tren|o|trong|on) (${siteNames})(?:[.]com|[.]org)?$`
);
const mediaOnSite = new RegExp(
    `^(?:(?:mot|1) )?(?:video|clip|bai giang|khoa hoc) (?:ve )?(.+) (?:tren|o|trong|on) (${siteNames})(?:[.]com|[.]org)?$`
);
const searchOnSite = new RegExp(
    `^(?:tim(?: kiem)?|kiem|tra cuu|search|mo|xem|phat|bat|chon) (?:(?:cho|giup) (?:toi|minh) )?(?:tren|o|trong|on) (${siteNames})(?:[.]com|[.]org)? (?:(?:cho|giup) (?:toi|minh) )?(.+)$`
);
const splitSiteSearch = new RegExp(
    `(?:tim(?: kiem)?|kiem|tra cuu|search|mo|xem|phat|bat|chon)\\s+(?:(?:cho|giup)\\s+(?:toi|minh)\\s+)?(?:(?:mot|1)\\s+)?(?:tai lieu|hoc lieu|video|bai giang|khoa hoc|clip|thong tin|bai)?\\s*(?:tren|o|trong|on)\\s+(${siteNames})(?:[.]com|[.]org)?\\s+(.+)$`
);
const homeCommand = /^(?:mo|ve|quay ve|tro ve|quay lai|vao|di (?:den|toi)|open|go to) (?:trang chu(?: edurepo)?|trang edurepo|edurepo|home(?: page)?)(?: (?:va|roi|sau do) (?:tim(?: kiem)?|tra cuu)(?: (.*))?)?$/;
const POST_NAV_ACTION_RE = /\b(?:(?:roi|xong|sau do)\s+(?:bam|nhan|click|mo|chon|phat|xem|tom tat)|(?:mo|chon|phat|bat|xem|bam vao|click vao)\s+(?:(?:mot|1)\s+)?(?:video|clip|ket qua|bai)\b|(?:va|roi)\s+(?:mot|1)\s+(?:video|clip)\b|^(?:mot|1)\s+(?:video|clip)\b|(?:video|ket qua|bai)\s+(?:dau tien|thu \d+|thu hai|thu ba|thu tu|thu nam|nay))\b/;
const NO_AUTO_OPEN_VIDEO_RE = /\b(?:chi\s+(?:tim(?: kiem)?|hien|xem)\s+(?:danh sach|ket qua)|khong\s+(?:mo|bam|click|phat)\s+video|dung\s+(?:mo|bam|click|phat)\s+video)\b/;
const POST_CLICK_AI_RE = /\b(?:tom tat|doc noi dung|ghi chu|dich|giai thich)\b/;

function extractVideoOrdinal(folded) {
    if (/\b(?:dau tien|thu nhat|thu 1|so 1)\b/.test(folded)) return 1;
    if (/\b(?:thu 2|thu hai|so 2)\b/.test(folded)) return 2;
    if (/\b(?:thu 3|thu ba|so 3)\b/.test(folded)) return 3;
    if (/\b(?:thu 4|thu tu|so 4)\b/.test(folded)) return 4;
    if (/\b(?:thu 5|thu nam|so 5)\b/.test(folded)) return 5;
    if (/\b(?:thu 6|thu sau|so 6)\b/.test(folded)) return 6;
    if (/\b(?:thu 7|thu bay|so 7)\b/.test(folded)) return 7;
    if (/\b(?:thu 8|thu tam|so 8)\b/.test(folded)) return 8;
    if (/\b(?:thu 9|thu chin|so 9)\b/.test(folded)) return 9;
    if (/\b(?:thu 10|thu muoi|so 10)\b/.test(folded)) return 10;
    const m = /\b(?:video|clip|ket qua)\s+(?:thu|so)\s+(\d+)\b/.exec(folded);
    if (m) {
        const n = Number(m[1]);
        if (n >= 1 && n <= 10) return n;
    }
    return 1;
}

function cleanSearchQuery(value, isYoutube = false) {
    let q = String(value || '').trim()
        .replace(/[.!?]\s+[\s\S]*$/u, '')
        .replace(TRAILING_EXTERNAL_CLAUSE_UNI_RE, '')
        .replace(/^[,.:;!?-]+|[,.:;!?-]+$/g, '')
        .replace(/^(?:(?:mở|xem|phát|bật|chọn|tìm(?:\s+kiếm)?|kiếm|click(?:\s+vào)?|bấm(?:\s+vào)?)\s+)+/iu, '')
        .replace(/^(?:(?:cho|giúp)\s+(?:tôi|mình)\s+)?/iu, '')
        .replace(/^(?:tài\s+liệu|học\s+liệu|bài\s+giảng|khóa\s+học)\s+(?:về\s+)?/iu, '');
    if (isYoutube) {
        q = q.replace(/^(?:danh\s+sách\s+)?(?:(?:một|1)\s+)?(?:video|clip)\s*(?:về\s+)?(?:(?:một|1)\s+)?/iu, '')
            .replace(/^danh\s+sách\s+(?:về\s+)?/iu, '')
            .replace(/^(?:về\s+)?(?:một\s+)?/iu, '');
    } else {
        q = q.replace(/^(?:về\s+)?(?:một\s+)?/iu, '');
    }
    q = q.replace(/\s+(?:rồi|xong|sau\s+đó)\s+(?:bấm|nhấn|click|mở|chọn|phát|xem|tóm\s+tắt)[\s\S]*$/iu, '')
        .replace(/\s*,?\s*(?:không|đừng)\s+(?:mở|bấm|click|phát)\s+video[\s\S]*$/iu, '')
        .replace(/\s+(?:ý|ấy|đấy|nhé|nha|nhỉ)[.!?]?$/iu, '')
        .replace(/\bhọc\s+mày(?=\s+(?:về|đi|bằng)\s+tiếng\s+anh\b)/iu, 'học máy')
        .replace(/\bhọc\s+máy\s+(?:về|đi)\s+tiếng\s+anh\b/iu, 'học máy bằng tiếng Anh')
        .replace(/^[,.:;!?-]+|[,.:;!?-]+$/g, '')
        .trim();
    return q;
}
function spokenVideoQuery(value) {
    return cleanSearchQuery(value, true);
}

function attachNavFlags(nav, { wantsNewTab = false, needsFollowUpAction = false, openVideo = false, videoIndex = 1, needsPostClickAi = false } = {}) {
    if (!nav) return null;
    if (wantsNewTab) nav.newTab = true;
    if (openVideo) {
        nav.openVideo = true;
        if (videoIndex > 1) nav.videoIndex = videoIndex;
    }
    if (needsFollowUpAction) nav.continueAgent = true;
    if (needsPostClickAi) nav.postClickAi = true;
    return nav;
}

export function skydiveNavigation(value, currentUrl) {
    const original = String(value ?? '').normalize('NFC').trim().replace(/\s+/g, ' ');
    if (isNegatedCommand(original)) return null;
    if (/[?？]/u.test(original) && !/https:\/\/\S*\?\S+/.test(original)) return null;
    const rawFolded = fold(original).replace(/[.!,;:]+$/, '').trim();
    if (/\b(?:la gi|nghia la|tai sao|vi sao|the nao|lam sao|duoc khong|co gi|khac gi)\b/.test(rawFolded)) return null;

    const wantsNewTab = NEW_TAB_CUE_RE.test(rawFolded);
    const strippedLeadForTab = rawFolded
        .replace(/^(?:(?:skydive(?: oi)?|dung roi|u|o|a|ok|okay|nay|roi|ban hay|hay|vui long|giup (?:toi|minh)|cho (?:toi|minh)|toi muon(?: ban)?|minh muon(?: ban)?|ban co the|(?:khong phai|dung xem|bo qua)\s+(?:cai|video|clip|bai|trang)\s+(?:nay|do)(?:\s+nua)?|di chuot ra (?:ngoai|khoi (?:edurepo|website|trang web|web))|ra (?:ngoai|khoi (?:edurepo|website|trang web|web))|thoat (?:khoi )?(?:edurepo|website|trang web|web)|trinh duyet|dung mcp|mcp|please)[, :]+)+/, '')
        .replace(/^(?:(?:va|roi|sau do|xong(?: sau do)?)[, :]+)+/, '');

    const media = parseMediaControlCommand(original);
    if (media) return media;

    if (SWITCH_VIDEO_RE.test(strippedLeadForTab)) {
        const hasOrdinal = /\b(?:dau tien|thu\s+(?:nhat|hai|ba|tu|nam|sau|bay|tam|chin|muoi|\d+)|so\s+\d+)\b/.test(strippedLeadForTab);
        const videoIndex = hasOrdinal ? extractVideoOrdinal(strippedLeadForTab) : undefined;
        if (videoIndex) return { videoAction: 'switch', videoIndex };
        if (/\b(?:truoc|truoc do)\b/.test(strippedLeadForTab)) return { videoAction: 'switch', direction: 'prev' };
        return { videoAction: 'switch' };
    }
    if (BARE_NEW_TAB_RE.test(strippedLeadForTab)) {
        return { tabAction: 'new', url: 'https://www.bing.com/', newTab: true };
    }
    if (CLOSE_TAB_RE.test(strippedLeadForTab)) {
        return { tabAction: 'close' };
    }
    const switchTab = SWITCH_TAB_RE.exec(strippedLeadForTab);
    if (switchTab) {
        const arg = (switchTab[1] || '').trim();
        if (!arg || /^(?:khac|ke tiep|tiep theo|sau|ben canh|moi)$/.test(arg)) {
            return { tabAction: 'switch', direction: 'next' };
        }
        if (/^(?:truoc|cu|quay lai)$/.test(arg)) {
            return { tabAction: 'switch', direction: 'prev' };
        }
        const numMatch = /^(?:so\s+|thu\s+)?(\d+)$/.exec(arg);
        if (numMatch) {
            return { tabAction: 'switch', index: Number(numMatch[1]) };
        }
        if (/^dau tien$/.test(arg)) return { tabAction: 'switch', index: 1 };
        if (/^thu hai$/.test(arg)) return { tabAction: 'switch', index: 2 };
        if (/^thu ba$/.test(arg)) return { tabAction: 'switch', index: 3 };
        return { tabAction: 'switch', match: arg };
    }

    const cleanedOriginal = original
        .replace(TRAILING_EXTERNAL_CLAUSE_UNI_RE, '')
        .replace(/[.!,;:]+$/, '')
        .trim();
    if (!cleanedOriginal) return null;
    const folded = fold(cleanedOriginal)
        .replace(LEAD_IN_PREFIX, '')
        .replace(/^(?:(?:va|roi|sau do|xong(?: sau do)?|de)[, :]+)+/, '');
    if (/\b(?:la gi|nghia la|tai sao|vi sao|the nao|lam sao|duoc khong|co gi|khac gi)\b/.test(folded)) return null;
    const originalWords = cleanedOriginal.split(' ');
    const trailingQuery = text => text ? originalWords.slice(-text.split(' ').length).join(' ') : '';
    const wantsAutoVideoOpen = !NO_AUTO_OPEN_VIDEO_RE.test(folded);
    const needsFollowUpAction = wantsAutoVideoOpen && POST_NAV_ACTION_RE.test(folded);
    const videoIndex = extractVideoOrdinal(folded);
    const needsPostClickAi = POST_CLICK_AI_RE.test(folded);

    // Speech recognition may drop the opening verb or split "tìm kiếm tài liệu trên YouTube về <topic>".
    const splitMatch = splitSiteSearch.exec(folded);
    if (splitMatch) {
        const site = splitMatch[1];
        const [base, path, parameter] = PUBLIC_SITES[site];
        const query = cleanSearchQuery(trailingQuery(splitMatch[2]), site === 'youtube');
        const url = query ? new URL(path, base) : new URL(base);
        if (query) url.searchParams.set(parameter, query);
        const openVideo = site === 'youtube' && Boolean(query) && wantsAutoVideoOpen;
        return attachNavFlags({ url: url.href }, { wantsNewTab, needsFollowUpAction, openVideo, videoIndex, needsPostClickAi });
    }

    const directUrl = /^(?:mo|vao|truy cap|open|go to)\s+(?:(?:trang web|trang|website)\s+)?((?:https:\/\/|www\.)[^\s]+|[a-z0-9-]+\.[a-z]{2,}(?:\/[^\s]*)?)$/i.exec(folded);
    if (directUrl) {
        const address = originalWords.at(-1);
        try {
            const url = new URL(address.startsWith('https://') ? address : 'https://' + address);
            if (url.protocol === 'https:' && !url.username && !url.password) {
                return attachNavFlags({ url: url.href }, { wantsNewTab });
            }
        } catch (_) { return null; }
    }
    if (currentUrl && !wantsNewTab && !openSite.test(folded) && !siteLeading.test(folded) && !searchSite.test(folded) && !searchOnSite.test(folded)) {
        const followUp = /^(?:tim(?: kiem)?|tra cuu|search) (?:them |lai )?(.+)$/.exec(folded);
        try {
            const current = new URL(currentUrl);
            const site = Object.values(PUBLIC_SITES).find(([base]) => new URL(base).hostname === current.hostname);
            if (followUp && site) {
                const url = new URL(site[1], site[0]);
                url.searchParams.set(site[2], trailingQuery(followUp[1]));
                const openVideo = current.hostname.includes('youtube.com') && wantsAutoVideoOpen;
                return attachNavFlags({ url: url.href }, { openVideo, videoIndex, needsPostClickAi });
            }
        } catch (_) { /* A blank initial page has no search destination. */ }
    }

    const open = openSite.exec(folded);
    const leading = !open ? siteLeading.exec(folded) : null;
    const on = !open && !leading ? searchOnSite.exec(folded) : null;
    const search = !open && !leading && !on ? (searchSite.exec(folded) || mediaOnSite.exec(folded)) : null;
    if (open || leading || on || search) {
        const site = open?.[1] ?? leading?.[1] ?? on?.[1] ?? search[2];
        const [base, path, parameter] = PUBLIC_SITES[site];
        let query = search
            ? originalWords.slice(-search[1].split(' ').length - 2, -2).join(' ')
            : trailingQuery(open?.[2] ?? open?.[3] ?? open?.[4] ?? leading?.[2] ?? leading?.[3] ?? leading?.[4] ?? on?.[2]);
        query = cleanSearchQuery(query, site === 'youtube');
        if (!query) return attachNavFlags({ url: base }, { wantsNewTab, needsFollowUpAction });
        const url = new URL(path, base);
        url.searchParams.set(parameter, query);
        const openVideo = site === 'youtube' && wantsAutoVideoOpen;
        return attachNavFlags({ url: url.href }, { wantsNewTab, needsFollowUpAction, openVideo, videoIndex, needsPostClickAi });
    }
    if (/\byoutube(?:\.com)?\b/.test(folded)) {
        const spokenVideo = /\b(?:tìm(?:\s+kiếm)?|kiếm|mở|xem|phát|bật|chọn|và)\b[\s\S]*?\b(?:video|clip)\b(?:\s+(?:về|ve))?\s+(.+?)(?=[.!?]|$)/iu.exec(cleanedOriginal);
        if (spokenVideo?.[1]) {
            const query = spokenVideoQuery(spokenVideo[1]);
            if (query) {
                const url = new URL('/results', PUBLIC_SITES.youtube[0]);
                url.searchParams.set('search_query', query);
                return attachNavFlags({ url: url.href }, { wantsNewTab, needsFollowUpAction, openVideo: wantsAutoVideoOpen, videoIndex, needsPostClickAi });
            }
        }
    }
    // Even if STT drops or mishears "YouTube" (e.g. "Diệp Quốc và tìm video về trí tuệ nhân tạo"),
    // an explicit request to find/open/watch/play a video still routes straight to YouTube MCP.
    const anySpokenVideo = /\b(?:tìm(?:\s+kiếm)?|kiếm|mở|xem|phát|bật|chọn)\s+(?:(?:cho|giúp)\s+(?:tôi|mình)\s+)?(?:(?:một|1|các|những)\s+)?(?:video|clip)\s+(?:về\s+)?(.+?)(?=[.!?]|$)/iu.exec(cleanedOriginal);
    if (anySpokenVideo?.[1]) {
        const query = spokenVideoQuery(anySpokenVideo[1]);
        if (query) {
            const url = new URL('/results', PUBLIC_SITES.youtube[0]);
            url.searchParams.set('search_query', query);
            return attachNavFlags({ url: url.href }, { wantsNewTab, needsFollowUpAction, openVideo: wantsAutoVideoOpen, videoIndex, needsPostClickAi });
        }
    }
    // New tab + general search without naming a specific site: e.g. "mở tab mới xong tìm thuật toán"
    if (wantsNewTab) {
        const tabSearch = /^(?:tim(?: kiem)?|kiem|tra cuu|search)(?: (?:(?:cho|giup) (?:toi|minh) )?(.+))?$/.exec(folded);
        if (tabSearch?.[1]) {
            const query = cleanSearchQuery(trailingQuery(tabSearch[1]), false);
            if (query) {
                const url = new URL('/search', PUBLIC_SITES.bing[0]);
                url.searchParams.set('q', query);
                return attachNavFlags({ url: url.href }, { wantsNewTab: true, needsFollowUpAction });
            }
        }
        return { tabAction: 'new', url: 'https://www.bing.com/', newTab: true };
    }
    const home = homeCommand.exec(folded);
    if (!home) return null;
    if (!home[1]) return { url: '/' };
    const query = trailingQuery(home[1]).replace(/^(?:tài liệu|tai lieu|học liệu|hoc lieu)(?:\s+(?:về|ve))?(?:\s+|$)/iu, '');
    const repository = new URLSearchParams();
    if (query && !/^(?:moi(?: nhat)?|gan day)$/i.test(fold(query))) repository.set('keyword', query);
    repository.set('sort', 'newest');
    return { url: '/', then: '/repository?' + repository.toString() };
}
