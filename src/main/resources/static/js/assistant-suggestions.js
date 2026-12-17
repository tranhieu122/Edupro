/**
 * Sinh 3-4 gợi ý câu hỏi tiếp theo hoàn toàn bằng rule-based (0 lượt gọi LLM).
 * Dựa trên câu hỏi vừa hỏi, nội dung câu trả lời, nguồn trích dẫn và phạm vi hội thoại.
 */

const STOP_WORDS = new Set([
    'la', 'gi', 'nhu', 'the', 'nao', 'cua', 'cho', 'toi', 'ban', 'hay', 've', 'trong',
    'cac', 'mot', 'nhung', 'duoc', 'khong', 'co', 'tai', 'lieu', 'hoc', 'phan', 'tich',
    'giai', 'thich', 'tom', 'tat', 'so', 'sanh', 'huong', 'dan', 'vi', 'du', 'cach',
    'what', 'how', 'why', 'is', 'are', 'the', 'and', 'for', 'with', 'about', 'from',
    'that', 'this', 'can', 'you', 'please', 'explain', 'help', 'me', 'chi', 'tiet',
    'ngan', 'gon', 'them', 'nua', 'day', 'nay', 'do', 'khi', 'neu', 'thi', 'voi'
]);

const TOPIC_FOLLOWUPS = [
    {
        match: /spring\s*boot/i,
        topic: 'Spring Boot',
        prompts: [
            'Giải thích chi tiết cơ chế Auto Configuration trong Spring Boot.',
            'Cho tôi một ví dụ thực tế áp dụng Spring Boot theo tài liệu.',
            'So sánh Spring Boot với Spring Framework truyền thống dạng bảng.',
            'Tìm thêm học liệu về Spring Boot trong kho EduRepo.'
        ]
    },
    {
        match: /spring\s*security|jwt|oauth|xac\s*thuc|phan\s*quyen/i,
        topic: 'Spring Security',
        prompts: [
            'Vẽ sơ đồ luồng xác thực và phân quyền bằng Mermaid.',
            'Liệt kê các lỗi bảo mật phổ biến cần tránh và cách khắc phục.',
            'Hướng dẫn từng bước cấu hình phân quyền theo vai trò.',
            'Tìm thêm tài liệu về bảo mật ứng dụng trong kho EduRepo.'
        ]
    },
    {
        match: /\b(sql|mysql|database|co so du lieu|csdl|index|join|jpa|hibernate)\b/i,
        topic: 'Cơ sở dữ liệu',
        prompts: [
            'Cho ví dụ truy vấn SQL minh họa cụ thể cho nội dung trên.',
            'Phân tích ưu và nhược điểm khi tối ưu truy vấn hoặc đánh index.',
            'Trình bày các bước thiết kế bảng chuẩn hóa liên quan.',
            'Tìm thêm học liệu về cơ sở dữ liệu trong kho EduRepo.'
        ]
    },
    {
        match: /\b(java|oop|huong doi tuong|polymorphism|inheritance|interface|stream|collection)\b/i,
        topic: 'Java',
        prompts: [
            'Cho ví dụ mã nguồn Java ngắn gọn minh họa khái niệm trên.',
            'So sánh các khái niệm liên quan trong Java dạng bảng.',
            'Những lỗi thường gặp khi lập trình phần này là gì?',
            'Tìm thêm tài liệu lập trình Java trong kho EduRepo.'
        ]
    },
    {
        match: /\b(thuat toan|algorithm|cau truc du lieu|data structure|do phuc tap|big o|tree|graph|sort)\b/i,
        topic: 'Thuật toán',
        prompts: [
            'Phân tích độ phức tạp thời gian và không gian của thuật toán trên.',
            'Minh họa từng bước chạy thuật toán với dữ liệu mẫu nhỏ.',
            'So sánh thuật toán này với các phương pháp thay thế dạng bảng.',
            'Tìm thêm học liệu về cấu trúc dữ liệu và giải thuật trong kho.'
        ]
    },
    {
        match: /\b(mang may tinh|network|tcp|http|https|dns|osi|api|rest)\b/i,
        topic: 'Mạng & API',
        prompts: [
            'Vẽ sơ đồ trình tự (sequence diagram) mô tả luồng trao đổi gói tin.',
            'So sánh các giao thức liên quan dạng bảng tiêu chí.',
            'Những lỗi kết nối hoặc bảo mật nào hay gặp trong thực tế?',
            'Tìm thêm tài liệu về mạng máy tính trong kho EduRepo.'
        ]
    }
];

function stripDiacritics(value) {
    return String(value || '')
        .normalize('NFKD')
        .replace(/[\u0300-\u036f]/g, '')
        .replace(/đ/g, 'd')
        .replace(/Đ/g, 'D');
}

function normalizeForCompare(value) {
    return stripDiacritics(String(value || '').toLowerCase())
        .replace(/[^a-z0-9\s]/g, ' ')
        .replace(/\s+/g, ' ')
        .trim();
}

function extractFocusPhrase(question, answer) {
    const cleanQ = String(question || '')
        .replace(/[?!.…]+$/g, '')
        .replace(/^(hãy|giúp tôi|cho tôi hỏi|vui lòng|giải thích|tóm tắt|phân tích|so sánh|tìm|liệt kê|nêu|trình bày|cho biết)\s+/i, '')
        .replace(/\s+(là gì|như thế nào|ra sao|gồm những gì|có những gì)$/i, '')
        .trim();
    if (cleanQ.length >= 4 && cleanQ.length <= 55) {
        return cleanQ;
    }

    const headingMatch = String(answer || '').match(/^#{1,4}\s+([^\n]{4,55})/m);
    if (headingMatch) {
        return headingMatch[1].replace(/[*`[\]]/g, '').trim();
    }

    const boldMatch = String(answer || '').match(/\*\*([^*]{4,45})\*\*/);
    if (boldMatch) {
        return boldMatch[1].trim();
    }

    const tokens = stripDiacritics(String(question || ''))
        .toLowerCase()
        .split(/[^a-z0-9+#-]+/)
        .filter(w => w.length >= 3 && !STOP_WORDS.has(w));
    return tokens.slice(0, 3).join(' ').trim();
}

/**
 * Tạo tối đa 4 gợi ý câu hỏi tiếp theo dựa trên ngữ cảnh thực tế.
 * @param {object} ctx
 * @param {string} ctx.question
 * @param {string} ctx.answer
 * @param {string} [ctx.intent]
 * @param {Array} [ctx.sources]
 * @param {string} [ctx.scope]
 * @param {string} [ctx.status]
 * @returns {string[]}
 */
const UNSAFE_FOLLOWUP_PATTERN = /\b(dm|dmm|dcm|dcmm|vcl|vl|vkl|cc|cl|clm|clmm|lon|cac|buoi|dit|du ma|du me|deo|con cho|oc cho|oc lon|oc bo|suc vat|cho de|do ngu|ngu the|ngu vai|ngu qua|ngu nhu|ngu ngoc|dan don|bot ngu|ai ngu|may ngu|phe vat|mat day|vo hoc|vo van hoa|bo lao|khon nan|ban thiu|rac ruoi|cut di|bien di|di chet|chet quach|chet di|tu tu|fuck|shit|bitch|asshole|bastard|stupid|idiot|moron|retard|kill yourself)\b/i;

const MODERATION_ANSWER_PATTERN = /(canh bao \(lan|tam khoa su dung chatbot|dang trong thoi gian bi tam khoa|khong su dung loi le xuc pham|chua phu hop voi quy dinh)/i;

function normalizeObfuscatedForGuard(value) {
    return stripDiacritics(String(value || '').toLowerCase())
        .replace(/[@4]/g, 'a')
        .replace(/[3]/g, 'e')
        .replace(/[!1]/g, 'i')
        .replace(/[0]/g, 'o')
        .replace(/[$5]/g, 's')
        .replace(/([a-z])(?:[._*-]+)(?=[a-z])/g, '$1')
        .replace(/([a-z])\1{2,}/g, '$1')
        .replace(/[^a-z0-9\s]/g, ' ')
        .replace(/\s+/g, ' ')
        .trim();
}

export function buildFollowUpSuggestions(ctx = {}) {
    const question = String(ctx.question || '').trim();
    const answer = String(ctx.answer || '').trim();
    const status = String(ctx.status || 'ANSWER').toUpperCase();
    const scope = String(ctx.scope || 'GLOBAL').toUpperCase();
    const sources = Array.isArray(ctx.sources) ? ctx.sources : [];

    if (!answer || answer.length < 25 || status === 'ERROR' || status === 'ACCESS_DENIED') {
        return [];
    }

    const questionNorm = normalizeForCompare(question);
    const questionDeobf = normalizeObfuscatedForGuard(question);
    const questionCollapsed = questionDeobf.replace(/\b([a-z])\s+(?=[a-z]\b)/g, '$1');
    const answerNorm = normalizeForCompare(answer);
    if (UNSAFE_FOLLOWUP_PATTERN.test(questionNorm)
            || UNSAFE_FOLLOWUP_PATTERN.test(questionDeobf)
            || UNSAFE_FOLLOWUP_PATTERN.test(questionCollapsed)
            || MODERATION_ANSWER_PATTERN.test(answerNorm)) {
        return [];
    }

    if (/agcfm_[a-f0-9]+/i.test(question + ' ' + answer) || /^(?:AGENT_CONFIRMED|CONFIRMATION_)/.test(ctx.intent || '')) return [];

    const isMemoryTurn = /^(?:PERSONAL_MEMORY_RECALL|MEMORY_|USER_PROFILE_RECALL)/.test(ctx.intent || '')
            || /^(?:hãy nhớ (?:rằng|giúp tôi|cho tôi|hộ tôi)|ghi nhớ|bạn (?:còn |có |đã )?nhớ|nhớ gì về tôi|nhắc lại.*(?:của tôi|của mình)|tôi đã (?:lưu|nói).*bộ nhớ)/i.test(question)
            || /^(?:mình (?:vẫn nhớ|đang nhớ|đã lưu thông tin này|chưa tìm thấy thông tin này trong những gì bạn đã chia sẻ)|hiện tính năng ghi nhớ cá nhân đang tắt|bộ nhớ cá nhân đang tắt)/i.test(answer);
    if (isMemoryTurn) {
        const justSaved = /^MEMORY_SAVED$/i.test(ctx.intent || '')
                || /^mình đã lưu thông tin này/i.test(answer)
                || /^hãy nhớ/i.test(question);
        const memoryHints = justSaved
            ? [
                'Bạn đang nhớ những thông tin gì về tôi?',
                'Áp dụng thông tin vừa nhớ để gợi ý kế hoạch học cho tôi.',
                'Bạn còn nhớ mục tiêu nghề nghiệp của tôi không?'
            ]
            : [
                'Bạn nhớ gì về tôi?',
                'Dựa trên những gì bạn đang nhớ, gợi ý kế hoạch học tuần này.',
                'Bạn có nhớ mục tiêu nghề nghiệp của tôi không?',
                'Bạn còn nhớ sở thích học tập của tôi không?'
            ];
        return memoryHints.filter(text => normalizeForCompare(text) !== questionNorm).slice(0, 3);
    }

    // Ưu tiên chủ đề người dùng vừa hỏi: một tài liệu phụ trong câu trả lời
    // không được kéo toàn bộ gợi ý sang chủ đề khác.
    const questionTopic = stripDiacritics(question);
    const answerTopic = stripDiacritics(answer.slice(0, 700));
    const candidates = [];

    const pushUnique = (text) => {
        const clean = String(text || '').replace(/\s+/g, ' ').trim();
        if (!clean || clean.length < 10) return;
        const norm = normalizeForCompare(clean);
        if (!norm || norm === questionNorm) return;
        if (candidates.some(existing => normalizeForCompare(existing) === norm)) return;
        candidates.push(clean);
    };

    if (status === 'NO_EVIDENCE' || status === 'CLARIFY') {
        const focus = extractFocusPhrase(question, '');
        if (focus) {
            pushUnique(`Tìm tài liệu liên quan đến "${focus}" trong kho EduRepo.`);
            pushUnique(`Liệt kê các chủ đề chính có sẵn liên quan tới ${focus}.`);
        }
        pushUnique('Gợi ý từ khóa tìm kiếm phù hợp hơn trong kho học liệu.');
        return candidates.slice(0, 3);
    }

    const hasCode = /```|~~~/.test(answer);
    const hasTable = /\|.+\|\n\|[\s:-]+\|/.test(answer);
    const matchedQuestionTopic = TOPIC_FOLLOWUPS.find(rule => rule.match.test(questionTopic));
    const matchedTopic = matchedQuestionTopic || TOPIC_FOLLOWUPS.find(rule => rule.match.test(answerTopic));

    // 0. Nếu vừa so sánh nhiều tài liệu (hoặc vừa xuất bảng so sánh), bám chính các tài liệu đó
    // và không lặp lại gợi ý "so sánh bằng bảng".
    const isComparisonTurn = /\b(so\s*sanh|compare)\b/i.test(questionTopic)
            || (hasTable && /\b(so\s*sanh|uu nhược|uu nhuoc|tai lieu|giao trinh)\b/i.test(answerTopic));
    const docCountMatch = questionTopic.match(/\b([2-9])\s*(?:tai lieu|hoc lieu|giao trinh|sach|khoa hoc)\b/i);
    const tableRowCount = hasTable
            ? answer.split(/\r?\n/).filter(line => /^\s*\|.+\|\s*$/.test(line) && !/^\s*\|[\s:-]+\|\s*$/.test(line)).length - 1
            : 0;
    const comparedMultipleDocs = isComparisonTurn
            && (Boolean(docCountMatch) || /\b(tai lieu|hoc lieu|giao trinh|sach)\b/i.test(questionTopic) || sources.length >= 2 || tableRowCount >= 2);
    if (comparedMultipleDocs) {
        const topicName = matchedTopic ? matchedTopic.topic : '';
        const countLabel = docCountMatch ? `${docCountMatch[1]} tài liệu` : (tableRowCount >= 2 && tableRowCount <= 6 ? `${tableRowCount} tài liệu` : 'các tài liệu');
        const docRef = topicName ? `${countLabel} ${topicName} này` : `${countLabel} trên`;
        pushUnique(`Nên học ${docRef} theo thứ tự nào cho người mới bắt đầu?`);
        pushUnique(`Gợi ý bài tập thực hành cho người mới dựa trên ${docRef}.`);
        pushUnique(`Cách kết hợp ${docRef} thành lộ trình học hiệu quả nhất là gì?`);
        pushUnique(`Tài liệu nào trong ${docRef} nên đọc đầu tiên và vì sao?`);
        return candidates.slice(0, 4);
    }

    // 1. Khớp chủ đề chuyên môn cụ thể (tránh lặp lại yêu cầu so sánh dạng bảng nếu câu trả lời đã có bảng)
    if (matchedTopic) {
        for (const p of matchedTopic.prompts) {
            if (scope === 'DOCUMENT' && /trong kho/i.test(p)) continue;
            if ((hasTable || isComparisonTurn) && /dang bang|dạng bảng|so sanh|so sánh/i.test(p)) continue;
            pushUnique(p);
        }
    }

    // 2. Dựa trên tiêu đề tài liệu đã truy xuất (chỉ dùng nếu khớp chủ đề câu hỏi để tránh kéo lệch chủ đề)
    const primarySource = sources.find(s => s && s.documentTitle && (
        !matchedQuestionTopic || matchedQuestionTopic.match.test(stripDiacritics(s.documentTitle))
    ));
    const focus = extractFocusPhrase(question, answer);

    if (primarySource && scope !== 'PRIVATE_FILE') {
        const shortTitle = primarySource.documentTitle.length > 52
            ? primarySource.documentTitle.slice(0, 49).trim() + '…'
            : primarySource.documentTitle;
        pushUnique(`Tóm tắt các ý trọng tâm của tài liệu "${shortTitle}".`);
    }

    // 3. Dựa trên đặc trưng nội dung câu trả lời (có code, có bảng, có danh sách)
    if (hasCode) {
        pushUnique('Giải thích từng bước hoạt động của đoạn mã trên.');
        pushUnique('Có lưu ý hoặc lỗi thường gặp nào khi áp dụng đoạn mã này không?');
    } else if (focus) {
        pushUnique(`Cho tôi một ví dụ thực tế minh họa về ${focus}.`);
        if (!hasTable && !isComparisonTurn) {
            pushUnique(`Trình bày so sánh hoặc tóm tắt ${focus} dạng bảng.`);
        }
        pushUnique(`Hướng dẫn từng bước áp dụng ${focus} cho người mới bắt đầu.`);
    }

    if (scope === 'GLOBAL' && focus) {
        pushUnique(`Tìm thêm học liệu về ${focus} trong kho EduRepo.`);
    } else if (scope === 'DOCUMENT' || scope === 'PRIVATE_FILE') {
        pushUnique('Tạo 3 câu hỏi ôn tập nhanh dựa trên phần nội dung vừa nêu.');
    }

    return candidates.slice(0, 4);
}
