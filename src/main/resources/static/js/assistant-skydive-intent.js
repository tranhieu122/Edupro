// Only explicit interface commands go to the planner. Keep the user's original
// question intact for the conversation resolver, including short follow-ups.
import { isBrowserRequest, skydiveNavigation } from './assistant-browser-intent.js?v=16';

function normalizeCommandText(value) {
    return String(value ?? '').normalize('NFD').replace(/[\u0300-\u036f]/g, '')
        .replace(/đ/gi, 'd').toLowerCase().replace(/\s+/g, ' ').trim();
}

export function isStopVoiceCommand(value) {
    const text = normalizeCommandText(value).replace(/[.!?,;:]+$/g, '')
        .replace(/^(?:(?:skydive(?: oi)?|oi|nay|thoi|ban hay|hay|vui long|please)[, ]+)+/, '');
    if (!text) return false;
    return /^(?:dung(?: lai| di| nghe| noi| skydive| mic| micro| nhe| nha)?|ngung(?: nghe| noi| lai| skydive)?|tat(?: mic| micro| skydive| giong noi)|ngat(?: mic| micro)|ket thuc(?: nghe| skydive)?|khong nghe nua|stop(?: listening| skydive)?)$/.test(text);
}

/**
 * Recognizes explicit mode-switch phrases for the Skydive pill:
 * - 'chat': "Chế độ hỏi AI", "Chuyển sang hỏi AI", "Vào chatbot", "Chuyển sang chatbot", ...
 * - 'control': "Chế độ điều khiển", "Chuyển sang điều khiển", "Thoát chatbot", "Control mode", ...
 * Bare nouns like "Chatbot" or route commands like "Mở trang chatbot" / "Mở bảng điều khiển" return null.
 */
export function parseSkydiveModeCommand(value) {
    const raw = normalizeCommandText(value);
    if (!raw || /[?？]/u.test(raw)) return null;
    if (/\b(?:la gi|nghia la|tai sao|vi sao|the nao|lam sao|duoc khong)\b/.test(raw)) return null;
    const text = raw.replace(/[.!?,;:]+$/g, '')
        .replace(/^(?:(?:skydive(?: oi)?|oi|nay|ban hay|hay|vui long|giup (?:toi|minh)|cho (?:toi|minh)|toi muon|minh muon|please)[, ]+)+/, '');
    if (!text) return null;
    if (/^(?:(?:(?:chuyen(?:\s+(?:sang|qua|ve))?|sang|qua|ve|vao|bat|dung|doi(?:\s+sang)?)\s+)(?:che do\s+)?(?:hoi ai|hoi dap|hoi chatbot|chatbot|chat ai|chat)|che do\s+(?:hoi ai|hoi dap|hoi chatbot|chatbot|chat ai|chat)|chat mode|ask mode|ai mode|mode chat)$/.test(text)) {
        return 'chat';
    }
    if (/^(?:(?:(?:chuyen(?:\s+(?:sang|qua|ve))?|sang|qua|ve|quay lai|tro lai|bat|dung|doi(?:\s+sang)?)\s+)(?:che do\s+)?(?:dieu khien|lenh|ra lenh|thao tac|skydive)|che do\s+(?:dieu khien|lenh|ra lenh|thao tac|skydive)|(?:thoat|roi)\s+(?:che do\s+)?(?:chatbot|hoi ai|chat)|control mode|command mode|mode control)$/.test(text)) {
        return 'control';
    }
    return null;
}

/**
 * Recognizes an explicit one-shot Chatbot question spoken while in Control mode,
 * e.g. "Hỏi AI Spring Boot là gì?" or "Hỏi chatbot lộ trình học AI".
 * Returns the extracted question payload (preserving original Vietnamese diacritics) or null.
 */
export function parseOneShotAskCommand(value) {
    const original = String(value ?? '').normalize('NFC').trim().replace(/\s+/g, ' ');
    if (!original) return null;
    const match = /^(?:(?:skydive(?:\s+ơi)?|ơi|này|bạn\s+hãy|hãy|vui\s+lòng|giúp\s+(?:tôi|mình)|cho\s+(?:tôi|mình))[, ]+)*(?:hỏi\s+(?:ai|chatbot|trợ\s+lý(?:\s+ai)?)|vào\s+chatbot\s+(?:và\s+|rồi\s+)?hỏi|gửi\s+(?:vào|sang)\s+chatbot|nhờ\s+chatbot)[: ,]+(.+)$/iu.exec(original);
    if (!match?.[1]) return null;
    const payload = match[1].trim();
    return payload.length >= 2 ? payload : null;
}

/**
 * Recognizes quick voice confirmation/dismissal when Skydive suggests sending a detected
 * knowledge question to Chatbot ("Câu hỏi kiến thức · Hỏi AI ngay →").
 */
export function parseConfirmAskCommand(value) {
    const text = normalizeCommandText(value).replace(/[.!?,;:]+$/g, '');
    if (!text) return null;
    if (/^(?:(?:u|uh|vang|co|ok|okay|dung roi|dong y)(?:[, ]+(?:hoi|gui)(?: (?:ai|chatbot|di|ngay|luon|vao chatbot))?)?|(?:hoi|gui)(?: (?:ai|chatbot|vao chatbot))?(?: (?:di|ngay|luon|giup (?:toi|minh)|cho (?:toi|minh)))?)$/.test(text)) {
        return 'confirm';
    }
    if (/^(?:thoi|bo qua|khong can|khong hoi|huy|khong phai|cancel)$/.test(text)) {
        return 'dismiss';
    }
    return null;
}

export function skydiveIntent(value, options = {}) {
    const mode = options?.mode || 'auto';
    const raw = normalizeCommandText(value);
    if (!raw) return 'empty';
    if (mode === 'chat') return 'ask';
    if (skydiveNavigation(value) || isBrowserRequest(value)) return 'plan';
    const text = raw
        .replace(/^(?:(?:skydive(?: oi)?|ban hay|hay|vui long|giup (?:toi|minh)|cho (?:toi|minh)|toi muon(?: ban)?|minh muon(?: ban)?|please)[, ]+)+/, '');
    if (!text) return 'empty';
    if (/[?？]/u.test(text) || /\b(?:la gi|nghia la|tai sao|vi sao|the nao|lam sao|o dau|bao nhieu|duoc khong|co gi|khac gi|giai thich|huong dan|tom tat|so sanh|how to|online|tren mang|tren web|internet|dung mo|khong mo)\b/.test(text)) return 'ask';
    const commands = [
        /^(?:mo|xem|doc|di den|chuyen (?:den|toi|sang)|sang|qua|vao|ve|open|go to) (?:trang|kho|thu vien|tai lieu|giao trinh|bai giang|sach|ket qua|bo nho|giao dien|chatbot|tro ly ai|ho so|thong bao|bang dieu khien|dashboard|hang cho duyet|nhat ky|cuoc tro chuyen|chat moi|bai dau tien|man hinh|pdf|page|quan ly|quan tri|kiem duyet|bao cao|thong ke|chi muc|ai cache|da tac nhan|khoa (?:va|&) bo mon|bo mon|anh bia|yeu cau quyen nop|audit|\/\w+)\b/,
        /^(?:(?:trang )?(?:thong ke he thong|bang dieu khien(?: admin)?|admin dashboard|dashboard|trang quan tri|tai lieu cho duyet|hang cho duyet|cho duyet|bao cao tai lieu|bao cao vi pham|khieu nai tai lieu|kiem duyet noi dung|kiem duyet(?: va)? spam|chong spam|tu khoa cam|quan ly nguoi dung|danh sach nguoi dung|yeu cau quyen nop|quyen nop tai lieu|quan ly danh muc|danh muc tai lieu|khoa(?: va| &)? bo mon|quan ly khoa|anh bia tai lieu|quan ly anh bia|thong bao he thong|quan ly thong bao|nhat ky(?: audit| he thong| kiem toan)?|audit logs?|chi muc rag(?: va ocr)?|rag va ocr|chi muc ai|quan tri ai cache|ai cache|bo nho dem ai|da tac nhan(?: ai)?|phoi hop da tac nhan|agent collaboration|kho hoc lieu|kho tai lieu|trang chu|tai lieu cua toi|thu vien cua toi|ho so ca nhan|trang ca nhan|giao dien chatbot|trang chatbot))[.!]*$/,
        /^(?:kiem tra|ra soat|quet|audit|check) (?:giao dien|trang|nut|bo cuc|thanh cuon|loi hien thi|chuc nang|ui)\b/,
        /^(?:bam|nhan (?:nut|vao|chon|chuot)|an (?:nut|vao)|nhap (?:nut|vao|chuot)|kich (?:nut|vao|chuot)|cham (?:nut|vao)|click|clik|clich|cuon (?:len|xuong)|keo (?:len|xuong)|luot (?:len|xuong)|scroll|len dau trang|xuong cuoi trang|chia se man hinh|chup man hinh|nhin man hinh|screen share|dang tai lieu|tai len tai lieu)\b/,
        /^(?:bat|doi sang|chuyen sang|mo) (?:che do toi|che do sang|dark mode|light mode|nen toi|nen sang|dark|light)\b/,
        /^(?:che do toi|che do sang|dark mode|light mode)[.!]*$/,
        /^(?:(?:tao|bat dau) )?(?:cuoc tro chuyen moi|chat moi|new chat)\b/,
        /^(?:loc (?:tai lieu|nguoi dung|tai khoan|thanh vien)|sap xep (?:danh sach|theo|tai lieu)|sort by)\b/,
        /^(?:tim(?: kiem)?|tra cuu|search) .*\b(?:va |roi |sau do )(?:sap xep|mo (?:tai lieu|ket qua) dau tien|loc theo)\b/,
        /^(?:tim(?: kiem)?|tra cuu|loc|xem) (?:(?:cho|giup) (?:toi|minh) )?(?:tai lieu|hoc lieu) .*\b(?:danh gia (?:cao|trung binh|thap)|sao (?:cao|thap)|xem nhieu|luot xem|tai nhieu|luot tai|moi nhat|cua nguoi dung|nguoi dung|cua tac gia|tac gia)\b/,
        /^(?:tim(?: kiem)?|tra cuu|loc) (?:(?:cho|giup) (?:toi|minh) )?(?:nguoi dung|tai khoan|thanh vien)\b/,
        /^\/(?:assistant|repository|documents|dashboard|library|profile|notifications|reviews|admin|moderation)\b/
    ];
    if (commands.some(pattern => pattern.test(text))) return 'plan';
    // In explicit Control mode, all repository searches and browser navigation helpers run directly on the UI.
    if (mode === 'control') {
        const controlOnlyCommands = [
            /^(?:tim(?: kiem)?|tra cuu|loc|search)\s+.+/,
            /^(?:tai lai trang|lam moi trang|reload|refresh|quay lai(?: trang truoc)?|tro lai(?: trang truoc)?|lui lai)[.!]*$/
        ];
        if (controlOnlyCommands.some(pattern => pattern.test(text))) return 'plan';
    }
    return 'ask';
}

// Both surfaces use their existing submit handler, session, scope and permissions.
// Typed questions preserve drafts. Starting voice explicitly replaces the draft.
export function skydiveChatHooks({ form, textarea, blocked, showChat, getVoice }) {
    function unavailable({ replaceDraft = false, allowActiveVoice = false } = {}) {
        if (!form || !textarea) return 'Chưa mở được cuộc trò chuyện.';
        if (globalThis.navigator?.onLine === false) return 'Bạn đang ngoại tuyến. Hãy kết nối lại rồi thử lại.';
        const reason = blocked?.();
        if (reason) return reason;
        if (!replaceDraft && textarea.value.trim()) return 'Bạn có tin nhắn nháp. Hãy gửi hoặc xóa bản nháp trước.';
        if (!allowActiveVoice && getVoice()?.isVisible()) return 'Hãy kết thúc phiên giọng nói đang mở trước.';
        return '';
    }
    return {
        onAsk(question) {
            const reason = unavailable();
            if (reason) return reason;
            if (textarea.maxLength > 0 && question.length > textarea.maxLength) return 'Câu hỏi quá dài. Hãy rút gọn rồi gửi lại.';
            showChat?.();
            textarea.value = question;
            textarea.dispatchEvent(new Event('input', { bubbles: true }));
            if (!form.checkValidity()) {
                textarea.value = '';
                textarea.dispatchEvent(new Event('input', { bubbles: true }));
                return 'Chưa gửi được câu hỏi. Hãy kiểm tra khung chat.';
            }
            form.requestSubmit();
            return '';
        },
        onVoice(onCommand, inline) {
            const reason = unavailable({ replaceDraft: true, allowActiveVoice: true });
            if (reason) return reason;
            const voice = getVoice();
            if (!voice) return 'Không mở được micro. Bạn có thể nhập câu hỏi.';
            const openingError = voice.openSkydive(onCommand, inline);
            if (!openingError) {
                textarea.value = '';
                textarea.dispatchEvent(new Event('input', { bubbles: true }));
            }
            return openingError;
        },
        onVoiceStop() { getVoice()?.end(); },
        onVoiceResume() { return Boolean(getVoice()?.resumeSkydive?.()); }
    };
}
