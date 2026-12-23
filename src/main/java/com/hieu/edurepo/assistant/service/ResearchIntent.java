package com.hieu.edurepo.assistant.service;

import java.text.Normalizer;
import java.util.Locale;

/** Routes only public research requests; operational and private flows stay with the existing router. */
final class ResearchIntent {
    enum Scope { NONE, INTERNAL, WEB, HYBRID }
    enum Depth { QUICK, STANDARD, DEEP }
    record Decision(Scope scope, Depth depth) {}

    private ResearchIntent() {}

    static boolean isCourseLookup(String question) {
        String q = QueryNormalizationService.fold(question);
        return q.matches("^(?:(?:skydive(?: oi)?|hay|vui long|ban hay|ban co the)[, ]+)*"
                + "(?:tim(?: kiem)?|tra cuu|goi y|de xuat|gioi thieu|find|recommend)"
                + "(?:\\s+(?:giup (?:toi|minh|em)|cho (?:toi|minh|em)|tren (?:internet|web|mang)))?"
                + "(?:\\s+(?:cac|nhung|mot|mot so|[1-9][0-9]?))?"
                + "\\s+(?:khoa hoc|courses?)\\b.*")
                || q.matches("^(?:co|nen hoc) (?:nhung |cac )?(?:khoa hoc|courses?)\\b.*");
    }

    static Decision classify(String question, String requestedMode) {
        if (question == null || question.isBlank()) return new Decision(Scope.NONE, Depth.QUICK);
        String rawLower = Normalizer.normalize(question.toLowerCase(Locale.ROOT), Normalizer.Form.NFC)
                .replaceAll("\\s+", " ").strip();
        String q = Normalizer.normalize(rawLower, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("\\s+", " ").strip();
        boolean authorUploadQuery = contains(rawLower, "tôi đăng", "tôi đã đăng")
                || contains(q, "toi da dang", "tai lieu toi dang", "toi dang tai", "toi dang bai", "toi dang tai lieu");
        boolean personalStudySelfRef = contains(q, "cua toi") && contains(q,
                "nganh", "chuyen nganh", "dinh huong", "lo trinh", "khoa hoc", "giao trinh", "nghe", "linh vuc");
        boolean privateCuaToi = contains(q, "cua toi") && !personalStudySelfRef;
        if (q.matches("^(xin chao|chao|hello|hi|cam on|thanks)[!?. ]*$")
                || authorUploadQuery
                || privateCuaToi
                || contains(q, "tai khoan", "mat khau", "dang nhap", "nguoi dung",
                    "kiem duyet", "cho duyet", "gui duyet", "da duyet", "chua duyet", "bi tu choi",
                    "chua cong bo", "da cong bo", "ban nhap", "can chinh sua", "can sua", "da luu tru",
                    "hang cho", "chi muc", "submitter", "reviewer",
                    "toi da nop", "toi nop", "toi gui",
                    "dashboard", "nhat ky", "admin", "session",
                    "token", "api key", "otp", "tai lieu rieng", "file rieng", "pdf nay", "tai lieu nay"))
            return new Decision(Scope.NONE, Depth.QUICK);
        Depth depth = contains(q, "nghien cuu sau", "chuyen sau", "toan dien", "chi tiet nhat",
                "deep research", "comprehensive research") ? Depth.DEEP
                : contains(q, "lo trinh", "lich trinh", "len lich", "ke hoach", "thuc tap", "intern",
                    "tu van", "goi y", "de xuat", "gioi thieu", "hoc tot",
                    "hoc nhu the nao", "hoc nhu nao", "nen hoc", "bat dau hoc", "tu hoc",
                    "tro thanh", "de thanh", "so sanh", "danh gia",
                    "tai lieu phu hop", "tai lieu tot nhat", "tai lieu hoc tap tot nhat", "tai lieu lien quan",
                    "khoa hoc phu hop", "khoa hoc mien phi", "co khoa hoc", "sach hoc", "cuon sach",
                    "muon hoc", "chua biet gi", "mat goc", "moi ngay", "nguoi moi", "de lam ai",
                    "sinh vien nam cuoi", "di lam",
                    "dev java", "java dev", "java developer", "backend developer", "frontend developer",
                    "roadmap", "learning plan", "recommend", "research", "free course", "best resource")
                    ? Depth.STANDARD : Depth.QUICK;
        var requestedCount = java.util.regex.Pattern.compile("\\b([1-9][0-9]?)\\s+(?:tai lieu|sach|giao trinh|khoa hoc|nguon)")
                .matcher(q);
        if (requestedCount.find()) {
            int count = Integer.parseInt(requestedCount.group(1));
            if (count >= 15) depth = Depth.DEEP;
            else if (count >= 8 && depth == Depth.QUICK) depth = Depth.STANDARD;
        }
        if ("WEB".equals(requestedMode)) return new Decision(Scope.WEB, depth);
        if ("HYBRID".equals(requestedMode)) return new Decision(Scope.HYBRID, depth);
        boolean explicitBoth = contains(q,
                "trong va ngoai trang", "trong trang va ngoai trang", "trong trang lan ngoai trang",
                "ca trong trang va ngoai", "ca trong kho va ngoai", "ca trong lan ngoai",
                "trong va ngoai kho", "trong va ngoai he thong", "trong va ngoai edurepo");
        boolean external = contains(q,
                "ngoai trang", "ngoai website", "ngoai he thong", "ngoai kho", "ngoai thu vien", "ngoai edurepo",
                "ben ngoai", "nguon ngoai", "nguon ben ngoai", "tai lieu ngoai",
                "khong co trong trang", "khong co trong kho", "khong nam trong trang",
                "khong phai trong trang", "khong phai trong kho",
                "tren internet", "trong internet", "tren web", "tren mang", "ngoai mang",
                "nguon online", "web search", "online", "internet", "external", "outside",
                "coursera", "harvardx", "cs50", "udemy", "edx", "mit ocw", "youtube", "github", "wikipedia");
        // Strip negated/external "ngoai ..." phrases before checking internal site phrases so
        // "tai lieu ngoai trang nay" or "ngoai he thong edurepo" is not misclassified as internal.
        String qForInternal = q.replaceAll(
                "\\b(?:ngoai|khong\\s+(?:co|nam|phai)\\s+trong)\\s+(?:trang\\s+web\\s+nay|trang\\s+web|trang\\s+nay|trang|website\\s+nay|website|he\\s+thong\\s+nay|he\\s+thong|kho\\s+hoc\\s+lieu|kho\\s+tai\\s+lieu|kho|thu\\s+vien|edurepo)\\b",
                " ");
        boolean internal = contains(qForInternal,
                "trong trang", "tren trang", "cua trang", "trang nay", "trang web nay",
                "website nay", "tren website", "cua website", "trong website",
                "trong kho", "kho hoc lieu", "kho tai lieu", "trong thu vien",
                "trong edurepo", "tren edurepo", "cua edurepo", "tai lieu edurepo",
                "trong he thong", "tren he thong", "he thong nay", "cua he thong",
                "noi bo", "o day", "tai day",
                "in the repository", "in edurepo", "on this site", "on this website", "in this site");
        boolean siteCatalogQuery = !external && contains(qForInternal,
                "xem nhieu nhat", "duoc xem nhieu", "tai nhieu nhat", "duoc tai nhieu",
                "luot xem", "luot tai", "danh gia cao nhat", "diem danh gia",
                "moi nhat", "moi cap nhat", "moi cong bo", "noi bat nhat",
                "danh muc nao", "nhung danh muc", "cac danh muc", "thuoc khoa",
                "co nhung tai lieu nao", "trang co", "website co", "kho co");
        if (explicitBoth || (internal && external)) return new Decision(Scope.HYBRID, depth);
        if (internal) return new Decision(Scope.INTERNAL, depth);
        if (isCourseLookup(question)) return new Decision(Scope.WEB, depth);
        if (siteCatalogQuery) return new Decision(Scope.INTERNAL, depth);
        if (external) return new Decision(Scope.WEB, depth);
        if (contains(q, "bao nhieu tai lieu", "tong so tai lieu", "so luong tai lieu", "edurepo co"))
            return new Decision(Scope.NONE, Depth.QUICK);
        if (q.matches(".*(?:la gi|la cai gi|what is)\\s*[?!.]*$"))
            return new Decision(Scope.NONE, Depth.QUICK);
        if (q.matches(".*\\bco (?:san )?(?:nhung |cac )?thu vien nao\\s*[?!.]*$"))
            return new Decision(Scope.NONE, Depth.QUICK);
        // Technical mechanism/concept questions ("giúp ... như thế nào", "hoạt động như thế nào", "có vai trò gì")
        // without learning/recommendation/comparison signals belong to strict RAG over EduRepo documents.
        if (depth == Depth.QUICK
                && !contains(q, "hoc", "lo trinh", "sach", "khoa hoc", "tai lieu", "giao trinh",
                    "goi y", "gioi thieu", "de xuat", "so sanh")
                && q.matches(".*(?:giup\\b.+|hoat dong|van hanh|xu ly|co vai tro gi|co nhung quyen gi)\\s*(?:nhu the nao|ra sao)?\\s*[?!.]*$"))
            return new Decision(Scope.NONE, Depth.QUICK);
        boolean learning = contains(q, "hoc", "tai lieu", "sach", "giao trinh", "khoa hoc", "nguon tham khao",
                "lap trinh", "thuat toan", "java", "python", "sql", "an toan thong tin", "ngon ngu", "toan hoc",
                "kinh te", "computer science", "programming", "backend", "frontend", "fullstack",
                "spring boot", "spring security", "quarkus", "so sanh", "lo trinh", "lich trinh", "ke hoach",
                "thuc tap", "intern", "chua biet gi", "mat goc", "sinh vien", "roadmap", "developer", "dev ");
        return new Decision(learning ? Scope.HYBRID : Scope.NONE, depth);
    }

    private static boolean contains(String value, String... parts) {
        for (String part : parts) if (value.contains(part)) return true;
        return false;
    }
}
