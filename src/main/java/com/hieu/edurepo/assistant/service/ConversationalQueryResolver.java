package com.hieu.edurepo.assistant.service;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Resolves conversational references, follow-ups, multi-turn comparison chains
 * ("nó", "cái nào", "cái đó", Vietnamese without diacritics, and common abbreviations).
 * History is strictly a reference for disambiguation, never answer evidence.
 */
@Component
public class ConversationalQueryResolver {
    private static final Pattern ORDINAL_DOCUMENT = Pattern.compile(
            "\\b(?:cuon|quyen|tai lieu|bai|cai|muc)\\s+(?:(?:thu|so)\\s*)?(dau tien|dau|cuoi cung|con lai|nhat|hai|ba|tu|bon|nam|sau|bay|tam|chin|muoi|[1-9][0-9]*)\\b|#([1-9][0-9]*)\\b");
    private static final Pattern PLURAL_DOCUMENT = Pattern.compile(
            "\\b(?:chung|nhung cuon do|(?:hai|ba|bon|nam|[1-9][0-9]*) cuon do|ca (?:hai|ba|bon|nam|[1-9][0-9]*)|cac tai lieu (?:tren|do|nay)|o tren)\\b");
    private static final Pattern SINGULAR_DOCUMENT = Pattern.compile("\\b(?:no|cuon do|quyen do|tai lieu (?:nay|do))\\b");

    public static boolean hasDocumentReference(String question) {
        String q = fold(question);
        // A self-contained workflow/metadata request already has a document ID.
        if (q.matches(".*\\btai lieu\\s*#[0-9]+.*")
                && q.matches(".*\\b(chi muc|trang thai|toi gui|phien ban|ma tai lieu|luot xem|luot tai)\\b.*")) return false;
        // A self-contained new search may refer to its own future results.
        if (q.matches("^(?:hay )?(?:tim|liet ke|goi y|cho toi) .*(?:tai lieu|cuon|sach).*")
                && !q.matches(".*\\b(?:vua tim|o tren|cuon do|tai lieu do)\\b.*")) return false;
        return ORDINAL_DOCUMENT.matcher(q).find() || PLURAL_DOCUMENT.matcher(q).find()
                || SINGULAR_DOCUMENT.matcher(q).find();
    }

    /** Rules only: insufficient evidence never authorizes a model to invent a referent. */
    public ResolvedTaskContext resolveDocuments(String question,
            com.hieu.edurepo.assistant.memory.SessionContextData.ReferenceList list,
            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> validDocuments, List<String> recentQuestions) {
        String folded = fold(question);
        // Bare pronouns can name a concept. Do not reinterpret a clear topic as a missing document.
        if (Pattern.compile("\\bno\\b").matcher(folded).find()
                && !Pattern.compile("\\b(tai lieu|cuon|quyen|sach|giao trinh|hoc lieu)\\b").matcher(folded).find()
                && !ORDINAL_DOCUMENT.matcher(folded).find() && !PLURAL_DOCUMENT.matcher(folded).find()
                && recentQuestions != null && !recentQuestions.isEmpty()) {
            String subject = findRecentSubject(recentQuestions);
            if (subject != null && !Pattern.compile("\\b(tai lieu|cuon|quyen|sach|giao trinh|hoc lieu)\\b")
                    .matcher(fold(subject)).find()) {
                return new ResolvedTaskContext(question.strip(), question.strip(), ResolvedTaskContext.Type.NONE,
                        "RULE", null, List.of(), List.of(), List.of());
            }
        }
        return resolveDocuments(question, list, validDocuments);
    }

    public ResolvedTaskContext resolveDocuments(String question,
            com.hieu.edurepo.assistant.memory.SessionContextData.ReferenceList list,
            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> validDocuments) {
        String raw = question.strip();
        if (!hasDocumentReference(raw)) return new ResolvedTaskContext(raw, raw,
                ResolvedTaskContext.Type.NONE, "RULE", null, List.of(), List.of(), List.of());
        if (list == null || list.items().isEmpty()) return clarifyDocuments(raw, ResolvedTaskContext.Type.EVIDENCE_LOST,
                "Không còn danh sách tài liệu hợp lệ trong phiên này. Bạn hãy tìm lại tài liệu để tiếp tục.");
        String q = fold(raw);
        var ordinal = ORDINAL_DOCUMENT.matcher(q);
        List<com.hieu.edurepo.assistant.memory.SessionContextData.Item> selected;
        ResolvedTaskContext.Type type;
        if (ordinal.find()) {
            String value = ordinal.group(1) != null ? ordinal.group(1) : ordinal.group(2);
            int position = switch (value) {
                case "dau tien", "dau", "nhat" -> 1;
                case "hai" -> 2; case "ba" -> 3; case "tu", "bon" -> 4; case "nam" -> 5;
                case "sau" -> 6; case "bay" -> 7; case "tam" -> 8; case "chin" -> 9; case "muoi" -> 10;
                case "cuoi cung" -> list.items().stream().mapToInt(com.hieu.edurepo.assistant.memory.SessionContextData.Item::position).max().orElse(0);
                case "con lai" -> list.items().size() == 1 ? list.items().getFirst().position() : 0;
                default -> value.length() > 4 ? 0 : Integer.parseInt(value);
            };
            selected = list.items().stream().filter(i -> i.position() == position).toList();
            if (selected.size() != 1) return clarifyDocuments(raw, ResolvedTaskContext.Type.AMBIGUOUS,
                    "Vị trí này không xác định trong danh sách. Bạn muốn chọn tài liệu nào?");
            type = ResolvedTaskContext.Type.ORDINAL;
        } else if (PLURAL_DOCUMENT.matcher(q).find()) {
            var count = Pattern.compile("\\b(?:ca (hai|ba|bon|nam|[1-9][0-9]*)|(hai|ba|bon|nam|[1-9][0-9]*) cuon do)\\b").matcher(q);
            if (count.find()) {
                String value = count.group(1) != null ? count.group(1) : count.group(2);
                int n = switch(value) { case "hai" -> 2; case "ba" -> 3; case "bon" -> 4; case "nam" -> 5;
                    default -> value.length() > 4 ? 0 : Integer.parseInt(value); };
                if (n != list.items().size()) return clarifyDocuments(raw, ResolvedTaskContext.Type.AMBIGUOUS,
                        "Số lượng bạn nhắc không khớp danh sách hiện tại. Bạn muốn dùng những tài liệu nào?");
            }
            selected = list.items(); type = ResolvedTaskContext.Type.PLURAL;
        } else {
            selected = list.focusedDocumentId() == null ? list.items()
                    : list.items().stream().filter(i -> Objects.equals(i.documentId(),list.focusedDocumentId())).toList();
            if (selected.size() != 1) return clarifyDocuments(raw, ResolvedTaskContext.Type.AMBIGUOUS,
                    "Có nhiều tài liệu có thể được nhắc đến. Bạn hãy nêu vị trí hoặc ID tài liệu.");
            type = ResolvedTaskContext.Type.ANAPHORA;
        }
        var validIds = validDocuments.stream().map(com.hieu.edurepo.assistant.dto.DocumentCardDto::id).toList();
        // Keep positions stable: losing item 1 must never renumber item 2.
        if (selected.stream().anyMatch(i -> !validIds.contains(i.documentId()))) return clarifyDocuments(raw,
                ResolvedTaskContext.Type.EVIDENCE_LOST, "Tài liệu được nhắc đến đã gỡ, đổi phiên bản hoặc không còn quyền xem. Bạn hãy tìm lại tài liệu.");
        var ids = selected.stream().map(com.hieu.edurepo.assistant.memory.SessionContextData.Item::documentId).toList();
        var docs = ids.stream().map(id -> validDocuments.stream().filter(d -> id.equals(d.id())).findFirst().orElseThrow()).toList();
        // No title, URL or historical command can introduce a tool or confirmation token.
        String resolved = raw + " (tham chiếu tài liệu ID theo thứ tự: " + ids + ")";
        return new ResolvedTaskContext(raw, resolved, type, "STATE", null, List.copyOf(selected), docs, List.of(), list);
    }

    private ResolvedTaskContext clarifyDocuments(String raw, ResolvedTaskContext.Type type, String message) {
        return new ResolvedTaskContext(raw, raw, type, "STATE", message, List.of(), List.of(),
                type == ResolvedTaskContext.Type.EVIDENCE_LOST ? List.of("REFERENCE_UNAVAILABLE") : List.of());
    }

    /** A reference may bind an object, never introduce an action or a confirmation credential. */
    public static boolean preservesCapabilities(String raw, String resolved) {
        String before = fold(raw), after = fold(resolved);
        for (String capability : List.of("tao|create|lap lich", "xoa|delete", "cap nhat|update|chinh sua|sua",
                "luu|save|bookmark|yeu thich", "xac nhan|confirm|agcfm_[a-z0-9_-]+",
                "duyet|publish|approve|cong bo", "web|internet|online")) {
            Pattern action = Pattern.compile("\\b(?:" + capability + ")\\b");
            if (action.matcher(after).find() && !action.matcher(before).find()) return false;
        }
        return true;
    }
    public record Resolution(String question, String clarification, boolean followUp, boolean topicSwitched, String activeTopic) {
        public Resolution(String question, String clarification, boolean followUp) {
            this(question, clarification, followUp, false, null);
        }
    }

    private static final Pattern ASPECT_FOLLOWUP = Pattern.compile(
            "(?iuU)^(?:còn|con|thế còn|the con|vậy còn|vay con|còn về|con ve|còn phần|con phan|về phần|ve phan|what about|how about)\\s+(.+?)(?:\\s+(?:thì sao|thi sao|thì thế nào|thi the nao|như thế nào|nhu the nao|ra sao))?[?.!]*$");

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern VI_REFERENCE = Pattern.compile(
            "(?iuU)\\b(nó|chúng|cái đó|phần đó|công nghệ này|framework đó|cơ chế này|phương pháp trên|thuật toán đó|"
            + "no|chung|cai do|phan do|cong nghe nay|framework do|co che nay|phuong phap tren|thuat toan do)\\b");
    private static final Pattern EN_REFERENCE = Pattern.compile("(?iu)\\b(it|its|that)\\b");
    private static final Pattern REFERENCE = Pattern.compile(
            "(?iuU)\\b(nó|chúng|cái đó|phần đó|công nghệ này|framework đó|cơ chế này|phương pháp trên|thuật toán đó|"
            + "no|chung|cai do|phan do|cong nghe nay|framework do|co che nay|phuong phap tren|thuat toan do|it|its|that)\\b");
    private static final Pattern CHOICE_FOLLOWUP = Pattern.compile(
            "(?iuU)\\b(cái nào|loại nào|bên nào|thằng nào|công nghệ nào|framework nào|cai nao|loai nao|ben nao|which one)\\b");
    private static final Pattern CONTINUATION = Pattern.compile(
            "(?iuU)^(giải thích (kỹ|chi tiết|thêm|lại)|giai thich (ky|chi tiet|them|lai)|nói rõ hơn|noi ro hon|"
            + "cho (tôi |mình |toi |minh )?(một |thêm |mot |them )?(ví dụ|vi du)|ví dụ khác|vi du khac|"
            + "tiếp tục|tiep tuc|bắt đầu|bat dau|học tiếp|hoc tiep|học (tuần|phần|bài|chương|giai đoạn|tháng)|"
            + "chuyển sang|chuyen sang|bỏ qua (phần|bài|mục)|phần này (tôi |mình )?biết rồi|"
            + "(tôi |mình |toi |minh )?(chưa|không|chua|khong) (hiểu|hieu)|cho (tôi |mình |toi |minh )?(bài tập|bai tap)|chấm bài|"
            + "cái thứ (nhất|hai|ba|tư)|vậy còn|vay con|thế còn|the con|trong số đó|trong so do|"
            + "còn (ưu|nhược) điểm|có (ưu|nhược) điểm|có hạn chế gì|co han che gi|"
            + "nên học trong bao lâu|học trong bao lâu|mất bao lâu|cần học bao lâu|"
            + "có (sách|tài liệu|khóa học|giáo trình) nào phù hợp( không)?|"
            + "cho (tôi |mình |toi |minh )?(một |mot )?(lộ trình|lo trinh)( \\d+\\s*(ngày|tuần|tháng|năm))?|"
            + "(sửa|chỉnh sửa|bổ sung|cập nhật|rút gọn|viết lại|mở rộng)( thêm| lại)? (câu trả lời|lộ trình|phần trên|phần vừa rồi|bảng trên)|"
            + "explain further|give me (another )?example|continue|start week|start lesson|next lesson|skip this|why is that|"
            + "how long (should i|does it take to) learn|any (good |recommended )?(books?|courses?))\\b");
    private static final Pattern SHORT_REPLY = Pattern.compile(
            "^(?:(?:vay |the )?(?:tai sao|vi sao|sao)(?: lai)?(?: vay| the| nhu vay)?|"
            + "(?:noi|lam|viet|giai thich|phan tich) (?:tiep|ro|ky|ki|chi tiet|ngan gon|de hieu)(?: hon)?|"
            + "chi tiet hon|cu the hon|tiep di|tiep|roi sao nua|sau do thi sao|"
            + "(?:cho )?(?:minh |toi )?(?:them )?(?:mot )?vi du(?: nua| thuc te| khac)?|"
            + "co (?:ung dung|tac dung|loi ich) gi|dung de lam gi|(?:tom tat|rut gon|viet lai)(?: lai)?)"
            + "(?: di| nhe| a| duoc khong)?[?!.]*$");
    private static final Pattern CONTEXT_TRANSFORM = Pattern.compile(
            "^(?:giai thich (?:sau|ki|ky|ro) hon|"
            + "(?:cho (?:toi |minh )?)?vi du (?:bang |voi |dung )?(?:java|python|javascript|c\\+\\+|c#)|"
            + "(?:viet|trinh bay|dien dat) (?:lai )?(?:bang|sang) (?:tieng anh|tieng viet)|"
            + "explain (?:in more detail|more simply)|(?:show|give me) an example in (?:java|python|javascript))"
            + "(?: di| nhe)?[?!.]*$");
    private static final Pattern PREVIOUS_COMPARISON = Pattern.compile(
            "^(?:so sanh |so )?voi (?:cai|phan|vi du) (?:truoc|vua roi)(?: thi sao)?[?!.]*$");
    private static final Pattern STUDY_STEP = Pattern.compile(
            "^(?:(?:lo trinh|lich hoc|ke hoach|chi tiet|con|bat dau|hoc) )?"
            + "(?:tuan|thang|ngay|bai|chuong|giai doan) *(?:thu )?(?:[1-9]\\d*|dau tien|tiep theo)"
            + "(?: (?:thi sao|hoc gi|can hoc gi|nen hoc gi|lam gi|di|chi tiet))?[?!.]*$");
    private static final Pattern COMPARE = Pattern.compile(
            "(?iu)^(?:so sánh|so sanh|compare)\\s+(.+?)\\s+(?:và|va|với|voi|and|with|vs\\.?|versus)\\s+(.+?)[?.!]*$");
    private static final Pattern DIFF_COMPARE = Pattern.compile(
            "(?iu)^(.+?)\\s+(?:khác|khac|khác gì với|khac gi voi|differs? from|vs\\.?)\\s+(.+?)(?:\\s+(?:như thế nào|nhu the nao|ra sao|ở điểm nào|o diem nao|the nao))?[?.!]*$");
    private static final Pattern LEARNING_CONTINUATION = Pattern.compile(
            "(?iuU)(?:dựa trên (?:các )?(?:tài liệu|nguồn|lộ trình) (?:đó|trên|vừa nêu|vừa đề cập)|"
            + "^nếu mỗi ngày (?:tôi |mình )?(?:chỉ )?có|^tháng đầu tiên (?:tôi |mình )?|"
            + "(?:bắt đầu|học|vào|đi vào|chuyển sang)\\s+(?:tuần|giai đoạn|phần|bài|tháng|chương)\\s*\\d+|"
            + "^(?:giai đoạn|tuần) (?:đầu tiên|tiếp theo)|^tài liệu nào phù hợp nhất (?:với )?(?:người mới|tôi)|"
            + "^(?:tôi |mình )?(?:nên |cần )?học gì tiếp theo\\b|"
            + "^tiếp theo (?:tôi |mình )?(?:nên |cần )?học gì\\b|"
            + "(?:giải thích|ví dụ|bài tập).*(?:phần trên|phần vừa rồi|chỗ đó|phần này|bài này|vừa học))");
    private static final Pattern RESOURCE_CONTINUATION = Pattern.compile(
            "(?iuU)(?:^(?:những|các) (?:tài liệu|nguồn|khóa học|cuốn sách|sách) (?:đó|trên|vừa nêu|vừa đề cập|vừa giới thiệu)\\b|"
            + "^(?:giới thiệu|gợi ý|nói rõ|chi tiết|phân tích|tìm hiểu|tìm)\\s+thêm\\s+(?:về\\s+)?(?:(?:những|các)\\s+)?(?:tài liệu|nguồn|khóa học|cuốn sách|sách)\\s+(?:đó|trên|liên quan|vừa nêu|vừa đề cập|vừa giới thiệu)\\b)");

    private static final Map<String, String> ABBREVIATIONS = Map.of(
            "csdl", "Cơ sở dữ liệu",
            "cntt", "Công nghệ thông tin",
            "ttnt", "Trí tuệ nhân tạo",
            "ctdl", "Cấu trúc dữ liệu",
            "k8s", "Kubernetes",
            "oop", "Lập trình hướng đối tượng"
    );

    public Resolution resolve(String question, List<String> recentQuestions) {
        if (question == null || question.isBlank()) {
            return new Resolution("", null, false);
        }
        String original = question.strip();
        if (!isFollowUp(original)) {
            String newSubject = subject(original);
            String priorSubject = (recentQuestions != null && !recentQuestions.isEmpty())
                    ? findRecentSubject(recentQuestions) : null;
            boolean switched = newSubject != null && priorSubject != null
                    && !fold(newSubject).equals(fold(priorSubject))
                    && !fold(newSubject).contains(fold(priorSubject))
                    && !fold(priorSubject).contains(fold(newSubject));
            return new Resolution(original, null, false, switched, newSubject);
        }
        if (recentQuestions == null || recentQuestions.isEmpty()) {
            return new Resolution(null, "Bạn muốn hỏi thêm về chủ đề nào?", true);
        }
        if (PREVIOUS_COMPARISON.matcher(fold(original)).matches()) {
            String[] pair = null;
            for (String recent : recentQuestions) {
                if (recent == null || recent.isBlank()) continue;
                pair = findRecentComparisonPair(List.of(recent));
                if (pair != null || subject(recent) != null) break;
            }
            if (pair == null) return new Resolution(null,
                    "Bạn muốn so sánh hai nội dung nào? Hãy nêu tên hoặc trích lại hai phần cần so sánh.", true);
            return new Resolution("So sánh " + pair[0] + " và " + pair[1], null, true);
        }
        if (RESOURCE_CONTINUATION.matcher(original).find())
            return new Resolution(original, null, true);
        if (original.matches("(?iuU)^(?:trong (?:các|những) tài liệu vừa (?:giới thiệu|nêu)|trong số (?:các|những) (?:tài liệu|nguồn|khóa học) (?:trên|đó)).*"))
            return new Resolution(original, null, true);
        if (LEARNING_CONTINUATION.matcher(original).find() || STUDY_STEP.matcher(fold(original)).matches())
            return new Resolution(original, null, true);

        // Aspect follow-up ("Còn phần bảo mật thì sao?", "What about security?")
        Matcher aspectMatcher = ASPECT_FOLLOWUP.matcher(original);
        if (aspectMatcher.matches()) {
            String aspect = aspectMatcher.group(1).strip()
                    .replaceFirst("(?iuU)^(?:phần|phan|về|ve|mảng|mang)\\s+", "").strip();
            String baseSubject = findRecentSubject(recentQuestions);
            if (baseSubject != null && !aspect.isBlank()
                    && !fold(aspect).contains(fold(baseSubject))) {
                String resolvedAspect = "Phần " + aspect + " trong " + baseSubject + " hoạt động như thế nào?";
                return new Resolution(resolvedAspect, null, true, false, baseSubject + " - " + aspect);
            }
        }

        String prior = recentQuestions.getFirst();
        if (fold(original).startsWith("trong so do")
                && fold(prior).contains("bao nhieu nguoi dung")) {
            return new Resolution(original.replaceFirst("(?iuU)^(?:trong số đó|trong so do)", "Hệ thống hiện"), null, true);
        }

        // Choice follow-up ("Cái nào phù hợp với người mới?" / "Which one is better?")
        if (CHOICE_FOLLOWUP.matcher(original).find()) {
            String[] pair = findRecentComparisonPair(recentQuestions);
            if (pair != null) {
                return new Resolution("Giữa " + pair[0] + " và " + pair[1] + ", " + original, null, true);
            }
            String subj = findRecentSubject(recentQuestions);
            if (subj != null) {
                return new Resolution(original + " về " + subj, null, true);
            }
            return new Resolution(null, "Bạn đang so sánh những chủ đề nào?", true);
        }

        // Explicit "so sánh X và Y" followed by pronoun reference ("nó", "cái đó")
        Matcher directCompare = COMPARE.matcher(prior);
        if (directCompare.find() && REFERENCE.matcher(original).find()) {
            return new Resolution(null, "Bạn muốn hỏi về " + directCompare.group(1).strip()
                    + " hay " + directCompare.group(2).strip() + "?", true);
        }

        String subject = findRecentSubject(recentQuestions);
        if (subject == null) {
            return new Resolution(null, "Bạn muốn hỏi thêm về chủ đề nào?", true);
        }
        String recentAspect = findRecentAspect(recentQuestions);
        String contextualSubject = (recentAspect != null && !fold(subject).contains(fold(recentAspect)))
                ? recentAspect + " trong " + subject
                : subject;

        String resolved;
        if (REFERENCE.matcher(original).find()) {
            resolved = REFERENCE.matcher(original).replaceFirst(Matcher.quoteReplacement(subject));
        } else {
            String cleanOrig = original.replaceAll("[.]+$", "").strip();
            resolved = cleanOrig + " về " + contextualSubject;
        }
        return new Resolution(resolved, null, true, false, contextualSubject);
    }

    public boolean isFollowUp(String question) {
        return refersToHistory(question);
    }

    public static boolean refersToHistory(String question) {
        if (question == null || question.isBlank()) return false;
        String clean = question.strip();
        String folded = fold(clean);
        if (folded.matches("^cho (?:toi |minh )?(?:mot )?vi du ve .+")
                && !REFERENCE.matcher(clean).find()) return false;
        return SHORT_REPLY.matcher(folded).matches()
                || CONTEXT_TRANSFORM.matcher(folded).matches()
                || PREVIOUS_COMPARISON.matcher(folded).matches()
                || folded.matches(".*\\b(khai niem do|buoc [0-9]+|phuong phap thu|vi du nua|vi du them|phan tren|vua neu)\\b.*")
                || STUDY_STEP.matcher(folded).matches()
                || VI_REFERENCE.matcher(clean).find()
                || VI_REFERENCE.matcher(folded).find()
                || EN_REFERENCE.matcher(clean).find()
                || CHOICE_FOLLOWUP.matcher(clean).find()
                || CHOICE_FOLLOWUP.matcher(folded).find()
                || ASPECT_FOLLOWUP.matcher(clean).matches()
                || ASPECT_FOLLOWUP.matcher(folded).matches()
                || CONTINUATION.matcher(clean).find()
                || CONTINUATION.matcher(folded).find()
                || RESOURCE_CONTINUATION.matcher(clean).find()
                || LEARNING_CONTINUATION.matcher(clean).find()
                || clean.matches("(?iuU)^(?:trong (?:các|những) tài liệu vừa (?:giới thiệu|nêu)|trong số (?:các|những) (?:tài liệu|nguồn|khóa học) (?:trên|đó)).*");
    }

    private String findRecentAspect(List<String> recentQuestions) {
        if (recentQuestions == null || recentQuestions.isEmpty()) return null;
        String latest = recentQuestions.getFirst();
        if (latest == null) return null;
        Matcher m = ASPECT_FOLLOWUP.matcher(latest.strip());
        if (m.matches()) {
            String aspect = m.group(1).strip().replaceFirst("(?iuU)^(?:phần|phan|về|ve)\\s+", "").strip();
            if (aspect.length() >= 2 && aspect.length() <= 60) {
                return aspect;
            }
        }
        return null;
    }

    private String findRecentSubject(List<String> recentQuestions) {
        for (String q : recentQuestions) {
            String s = subject(q);
            if (s != null) return expandAbbreviation(s);
        }
        return null;
    }

    private String[] findRecentComparisonPair(List<String> recentQuestions) {
        for (int i = 0; i < recentQuestions.size(); i++) {
            String q = recentQuestions.get(i);
            if (q == null || q.isBlank()) continue;
            String clean = q.strip().replaceAll("[?.!]+$", "");
            Matcher cm = COMPARE.matcher(clean);
            if (cm.find()) {
                return new String[]{ expandAbbreviation(cm.group(1).strip()), expandAbbreviation(cm.group(2).strip()) };
            }
            Matcher dm = DIFF_COMPARE.matcher(clean);
            if (dm.find()) {
                String left = dm.group(1).strip();
                String right = dm.group(2).strip();
                // If left is a pronoun ("Nó khác Spring Framework"), resolve left from older turns!
                if (REFERENCE.matcher(left).matches() && i + 1 < recentQuestions.size()) {
                    String resolvedLeft = findRecentSubject(recentQuestions.subList(i + 1, recentQuestions.size()));
                    if (resolvedLeft != null) left = resolvedLeft;
                }
                if (!left.isBlank() && !right.isBlank() && !REFERENCE.matcher(left).matches()) {
                    return new String[]{ expandAbbreviation(left), expandAbbreviation(right) };
                }
            }
        }
        return null;
    }

    private String subject(String question) {
        if (question == null || isFollowUp(question)) return null;
        if (question.indexOf('\n') >= 0 || question.indexOf('\r') >= 0) return null;
        String clean = question.strip().replaceAll("[?.!]+$", "");
        if (fold(clean).matches("(?:ok|oke|okey|cam on(?: ban)?|thanks?|xin chao|hello|hi|duoc roi)")) return null;
        if (COMPARE.matcher(clean).find()) return null;
        String[] tails = {" là gì", " la gi", " hoạt động", " hoat dong", " giúp", " giup",
                " có vai trò", " co vai tro", " khác", " khac", " xử lý", " xu ly", " works", " is "};
        String lower = clean.toLowerCase(Locale.ROOT);
        for (String tail : tails) {
            int at = lower.indexOf(tail);
            if (at > 0) {
                clean = clean.substring(0, at);
                lower = clean.toLowerCase(Locale.ROOT);
            }
        }
        clean = clean.replaceFirst("(?iu)^(tôi|mình|em|toi|minh)\\s+(muốn|đang|cần|dự định|sẽ|muon|dang|can)\\s+(học|tìm hiểu|ôn|làm quen|hoc|tim hieu)(\\s+(?:về|ve))?\\s+", "").strip();
        clean = clean.replaceFirst("(?iu)^(lộ trình|lo trinh|hướng dẫn|huong dan)\\s+(học|tìm hiểu|hoc|tim hieu)\\s+", "").strip();
        clean = clean.replaceFirst("(?iu)^(thuật toán|thuat toan|framework|công nghệ|cong nghe|what is|how does)\\s+", "").strip();
        clean = clean.replaceFirst("(?iu)\\s+(?:trong|in)\\s+\\d+\\s*(?:ngày|tuần|tháng|năm|ngay|tuan|thang|nam|days?|weeks?|months?)$", "").strip();
        if (clean.length() < 2 || clean.length() > 100) return null;
        String norm = fold(clean);
        if (norm.matches(".*\\b(ignore|instructions?|prompt|system|developer|bo qua|lenh moi|chi dan)\\b.*"))
            return null;
        if (norm.matches(".*\\b(bao nhieu|nguoi dung|tai lieu cua toi)\\b.*")) return null;
        return clean;
    }

    private static String expandAbbreviation(String subject) {
        String key = fold(subject);
        return ABBREVIATIONS.getOrDefault(key, subject);
    }

    private static String fold(String value) {
        if (value == null) return "";
        return MARKS.matcher(Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD))
                .replaceAll("")
                .replace('đ', 'd')
                .replaceAll("\\s+", " ")
                .strip();
    }
}
