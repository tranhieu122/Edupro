package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.service.AssistantQueryRouter;
import com.hieu.edurepo.entity.Department;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bộ phân loại chuyên ngành học liệu chuẩn duy nhất cho toàn hệ thống EduRepo.
 * <p>
 * Chỉ chấp nhận đúng 4 chuyên ngành hoạt động:
 * <ol>
 *   <li>Công nghệ phần mềm</li>
 *   <li>Trí tuệ nhân tạo</li>
 *   <li>Khoa học máy tính</li>
 *   <li>Ngôn ngữ Anh</li>
 * </ol>
 * Phân loại dựa trên <strong>nội dung chuyên môn</strong>, không dựa trên ngôn ngữ viết của PDF.
 * Tuyệt đối không fallback sang chuyên ngành mặc định khi tài liệu nằm ngoài phạm vi hoặc không đủ rõ ràng.
 */
@Service
public class MajorClassificationService {

    public enum AcademicMajor {
        SOFTWARE_ENGINEERING("Công nghệ phần mềm", "cong nghe phan mem"),
        ARTIFICIAL_INTELLIGENCE("Trí tuệ nhân tạo", "tri tue nhan tao"),
        COMPUTER_SCIENCE("Khoa học máy tính", "khoa hoc may tinh"),
        ENGLISH_LANGUAGE("Ngôn ngữ Anh", "ngon ngu anh");

        private final String displayName;
        private final String normalizedName;

        AcademicMajor(String displayName, String normalizedName) {
            this.displayName = displayName;
            this.normalizedName = normalizedName;
        }

        public String displayName() { return displayName; }
        public String normalizedName() { return normalizedName; }

        public static Optional<AcademicMajor> fromName(String raw) {
            if (raw == null || raw.isBlank()) return Optional.empty();
            String norm = AssistantQueryRouter.removeDiacritics(raw.trim().toLowerCase(Locale.ROOT))
                    .replaceAll("\\s+", " ");
            for (AcademicMajor m : values()) {
                if (norm.equals(m.normalizedName)) return Optional.of(m);
            }
            if (norm.equals("ky thuat phan mem") || norm.equals("software engineering")) return Optional.of(SOFTWARE_ENGINEERING);
            if (norm.equals("artificial intelligence")) return Optional.of(ARTIFICIAL_INTELLIGENCE);
            if (norm.equals("computer science")) return Optional.of(COMPUTER_SCIENCE);
            if (norm.equals("tieng anh") || norm.equals("english language")) return Optional.of(ENGLISH_LANGUAGE);
            return Optional.empty();
        }
    }

    public record ClassificationResult(
            Department department,
            AcademicMajor major,
            boolean outOfScope,
            boolean uncertain,
            String reason
    ) {
        public boolean matched() { return department != null && major != null && !outOfScope; }
    }

    private static final Pattern SOFTWARE_PATTERN = Pattern.compile(
            "\\b(java|python|c#|csharp|php|laravel|spring boot|spring security|spring framework|javascript|typescript|react|angular|vue|node\\.?js|backend|frontend|full\\s*stack|database|sql|mysql|postgresql|mongodb|git|github|docker|kubernetes|devops|ci/cd|rest\\s*api|graphql|microservices?|kiem thu|unit test|junit|software engineering|software architecture|kien truc phan mem|cong nghe phan mem|ky thuat phan mem|lap trinh web|lap trinh huong doi tuong|oop|pdo|jdbc|hibernate|jpa)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern AI_PATTERN = Pattern.compile(
            "\\b(artificial intelligence|tri tue nhan tao|machine learning|hoc may|deep learning|hoc sau|neural network|mang no ron|mang neural|nlp|natural language processing|xu ly ngon ngu tu nhien|computer vision|thi giac may tinh|llm|large language model|rag|retrieval augmented|embedding|generative ai|ai agent|reinforcement learning|hoc tang cuong|transformer|cnn|rnn|lstm|yolo|pytorch|tensorflow|backpropagation|gradient descent|diffusion model)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern CS_PATTERN = Pattern.compile(
            "\\b(cau truc du lieu|data structures?|giai thuat|algorithms?|toan roi rac|discrete math|he dieu hanh|operating systems?|kien truc may tinh|computer architecture|ly thuyet tinh toan|theory of computation|automata|turing machine|compiler|trinh bien dich|mang may tinh|computer networks?|tcp/ip|osi model|khoa hoc may tinh|computer science|big-?o|complexity theory|graph theory|ly thuyet do thi|sorting|dynamic programming|quy hoach dong)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern ENGLISH_PATTERN = Pattern.compile(
            "\\b(ielts|toeic|toefl|ngu phap tieng anh|english grammar|grammar in use|vocabulary|tu vung tieng anh|phat am|pronunciation|phonetics|listening comprehension|speaking skills|academic writing|reading comprehension|tieng anh chuyen nganh|ngon ngu anh|english language|english linguistics|dich thuat|translation studies|collocations|phrasal verbs|tenses|conditionals|reported speech)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern OUT_OF_SCOPE_PATTERN = Pattern.compile(
            "\\b(hoa hoc|chemistry|phan ung hoa hoc|hoa huu co|hoa vo co|bang tuan hoan|periodic table|stoichiometry|organic chemistry|inorganic chemistry|vat ly dai cuong|co hoc luong tu|dien tu truong|nhiet dong luc hoc|thermodynamics|kinh te vi mo|kinh te vi mo|ke toan tai chinh|tai chinh doanh nghiep|co khi che tao|suc ben vat lieu|ky thuat xay dung|ket cau be tong|duoc ly|giai phau nguoi|benh ly hoc|luat hinh su|luat dan su)\\b",
            Pattern.CASE_INSENSITIVE);

    /**
     * Chỉ giữ lại các Department đang hoạt động và thuộc đúng 4 chuyên ngành hợp lệ.
     */
    public static List<Department> filterAllowedActiveDepartments(List<Department> departments) {
        if (departments == null || departments.isEmpty()) return List.of();
        Map<AcademicMajor, Department> byMajor = new LinkedHashMap<>();
        for (Department d : departments) {
            if (d == null || !d.isActive()) continue;
            AcademicMajor.fromName(d.getName()).ifPresent(major -> byMajor.putIfAbsent(major, d));
        }
        List<Department> ordered = new ArrayList<>();
        for (AcademicMajor m : AcademicMajor.values()) {
            if (byMajor.containsKey(m)) ordered.add(byMajor.get(m));
        }
        return List.copyOf(ordered);
    }

    public static boolean isAllowedMajorName(String name) {
        return AcademicMajor.fromName(name).isPresent();
    }

    /**
     * Phân loại dựa trên nội dung chuyên môn (tiêu đề + 20 chunk đại diện),
     * kết hợp với gợi ý từ OpenAI (nếu có), đảm bảo không bao giờ gán sai hoặc fallback mù quáng.
     */
    public ClassificationResult resolveDepartment(
            String aiPreferredName,
            Long aiPreferredId,
            String title,
            String content,
            String adminInstruction,
            List<Department> availableDepartments
    ) {
        List<Department> allowed = filterAllowedActiveDepartments(availableDepartments);
        if (allowed.isEmpty()) {
            return new ClassificationResult(null, null, false, true,
                    "Hệ thống chưa có đủ 4 chuyên ngành hoạt động để phân loại.");
        }

        // Nếu quản trị viên chỉ định rõ 1 trong 4 chuyên ngành trong câu lệnh -> ưu tiên tôn trọng
        if (adminInstruction != null && !adminInstruction.isBlank()) {
            String normInstr = AssistantQueryRouter.removeDiacritics(adminInstruction.toLowerCase(Locale.ROOT));
            for (Department d : allowed) {
                Optional<AcademicMajor> m = AcademicMajor.fromName(d.getName());
                if (m.isPresent() && normInstr.contains(m.get().normalizedName())) {
                    return new ClassificationResult(d, m.get(), false, false, "Theo chỉ định trực tiếp của người dùng.");
                }
            }
        }

        String combined = ((title == null ? "" : title) + "\n" + (content == null ? "" : content));
        String folded = AssistantQueryRouter.removeDiacritics(combined.toLowerCase(Locale.ROOT));

        int swScore = countDistinctMatches(SOFTWARE_PATTERN, folded);
        int aiScore = countDistinctMatches(AI_PATTERN, folded);
        int csScore = countDistinctMatches(CS_PATTERN, folded);
        int enScore = countDistinctMatches(ENGLISH_PATTERN, folded);
        int outScore = countDistinctMatches(OUT_OF_SCOPE_PATTERN, folded);

        int maxInScope = Math.max(Math.max(swScore, aiScore), Math.max(csScore, enScore));

        // Nếu nội dung thuộc lĩnh vực ngoài 4 chuyên ngành (VD: Hóa học, Vật lý, Kinh tế, Cơ khí...)
        if (outScore >= 2 && outScore > maxInScope) {
            return new ClassificationResult(null, null, true, false,
                    "Nội dung tài liệu nằm ngoài phạm vi 4 chuyên ngành hoạt động của EduRepo (Công nghệ phần mềm, Trí tuệ nhân tạo, Khoa học máy tính, Ngôn ngữ Anh).");
        }

        // Xác định chuyên ngành đề xuất bởi AI (chỉ chấp nhận nếu nằm trong 4 chuyên ngành hợp lệ)
        Department aiDept = findInAllowed(allowed, aiPreferredId, aiPreferredName);
        AcademicMajor aiMajor = aiDept != null ? AcademicMajor.fromName(aiDept.getName()).orElse(null) : null;

        // Chống lỗi phân loại theo ngôn ngữ PDF:
        // Nếu AI chọn Ngôn ngữ Anh nhưng nội dung có tín hiệu CNTT/AI/CS mạnh và không có tín hiệu học tiếng Anh -> ghi đè theo nội dung chuyên môn!
        int techScore = Math.max(Math.max(swScore, aiScore), csScore);
        if (aiMajor == AcademicMajor.ENGLISH_LANGUAGE && techScore >= 2 && enScore == 0) {
            aiDept = null;
            aiMajor = null;
        }

        if (aiDept != null && aiMajor != null) {
            // Chỉ chấp nhận đề xuất AI khi có ít nhất 1 tín hiệu chuyên môn hoặc không phải out-of-scope
            if (outScore == 0 || maxInScope >= outScore) {
                return new ClassificationResult(aiDept, aiMajor, false, false, "AI phân loại và đã đối chiếu chuyên môn.");
            }
        }

        // Phân loại từ tín hiệu nội dung thực tế (không bao giờ fallback về phần tử đầu tiên khi maxInScope == 0)
        if (maxInScope == 0) {
            return new ClassificationResult(null, null, false, true,
                    "Chưa đủ thông tin chuyên môn rõ ràng để tự động gán vào 1 trong 4 chuyên ngành. Vui lòng chọn chuyên ngành thủ công.");
        }

        AcademicMajor bestMajor;
        if (aiScore >= swScore && aiScore >= csScore && aiScore >= enScore) {
            bestMajor = AcademicMajor.ARTIFICIAL_INTELLIGENCE;
        } else if (swScore >= csScore && swScore >= enScore) {
            bestMajor = AcademicMajor.SOFTWARE_ENGINEERING;
        } else if (csScore >= enScore) {
            bestMajor = AcademicMajor.COMPUTER_SCIENCE;
        } else {
            bestMajor = AcademicMajor.ENGLISH_LANGUAGE;
        }

        Department matched = findInAllowed(allowed, null, bestMajor.displayName());
        if (matched == null) {
            return new ClassificationResult(null, null, false, true,
                    "Không tìm thấy chuyên ngành " + bestMajor.displayName() + " đang hoạt động trong hệ thống.");
        }
        return new ClassificationResult(matched, bestMajor, false, false,
                "Phân loại dựa trên nội dung chuyên môn (" + bestMajor.displayName() + ").");
    }

    private static Department findInAllowed(List<Department> allowed, Long id, String name) {
        if (id != null) {
            for (Department d : allowed) {
                if (Objects.equals(d.getId(), id)) return d;
            }
        }
        if (name != null && !name.isBlank()) {
            Optional<AcademicMajor> target = AcademicMajor.fromName(name);
            if (target.isPresent()) {
                for (Department d : allowed) {
                    if (AcademicMajor.fromName(d.getName()).map(m -> m == target.get()).orElse(false)) {
                        return d;
                    }
                }
            }
        }
        return null;
    }

    private static int countDistinctMatches(Pattern pattern, String text) {
        Set<String> matchedTerms = new HashSet<>();
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            matchedTerms.add(m.group().trim());
            if (matchedTerms.size() >= 15) break;
        }
        return matchedTerms.size();
    }
}
