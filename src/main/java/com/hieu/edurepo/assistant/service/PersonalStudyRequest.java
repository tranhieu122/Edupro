package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.dto.AssistantData.Ask;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.enums.CareerTrack;
import java.util.*;
import java.util.regex.Pattern;

/** Resolve self-references before catalog sorting, shared cache and research routing. */
record PersonalStudyRequest(int months, boolean beginner, boolean internalOnly) {
    private static final Pattern MONTHS = Pattern.compile("\\b([1-9]|[12]\\d|3[0-6])\\s*thang\\b");

    static PersonalStudyRequest parse(Ask request) {
        if (request.documentId() != null) return null;
        String q = QueryNormalizationService.fold(request.question());
        if (!q.matches(".*\\b(nganh|chuyen nganh|dinh huong|nghe|linh vuc) (cua )?(toi|minh|em)\\b.*")
                || !q.matches(".*\\b(khoa hoc|giao trinh|tai lieu|lo trinh|ke hoach hoc)\\b.*")
                || !q.matches(".*\\b(goi y|de xuat|tu van|muon hoc|nen hoc|gioi thieu|lap lo trinh|xay dung|tao|len ke hoach)\\b.*")) return null;
        var duration = MONTHS.matcher(q);
        return new PersonalStudyRequest(duration.find() ? Integer.parseInt(duration.group(1)) : 0,
                q.matches(".*(nguoi moi|moi bat dau|mat goc|tu dau|chua biet|co ban).*"),
                q.matches(".*(trong kho|trong he thong|tren edurepo|noi bo|khong .*internet|khong .*web|chi dung kho).*"));
    }

    // Only a validated, public career label and structured constraints leave the profile boundary.
    String publicQuery(CareerTrack track) {
        return "Gợi ý khóa học và giáo trình hiện có cho " + track.getLabel()
                + (beginner ? " từ người mới bắt đầu" : "")
                + (months > 0 ? " trong " + months + " tháng" : "")
                + ". Gắn tên khóa học, giáo trình, bài thực hành và liên kết nguồn với từng chủ đề theo thứ tự "
                + String.join(", ", subjects(track)) + ". Không khẳng định đang mở đăng ký nếu chưa xác minh.";
    }

    List<String> subjects(CareerTrack track) {
        return switch (track) {
            case JAVA_ENGINEER -> List.of("Java", "OOP", "SQL", "Spring Boot");
            case BACKEND_DEVELOPER -> List.of("Java", "SQL", "REST API", "Spring Boot");
            case FRONTEND_DEVELOPER -> List.of("HTML", "CSS", "JavaScript", "React");
            case FULLSTACK_DEVELOPER -> List.of("JavaScript", "React", "SQL", "REST API");
            case AI_ENGINEER -> List.of("Python", "Machine Learning", "Học máy", "Deep Learning");
            case QA_TESTER -> List.of("Kiểm thử phần mềm", "Software Testing", "Selenium");
            case DATA_ENGINEER -> List.of("SQL", "Python", "ETL", "Spark");
            case DATA_SCIENTIST -> List.of("Thống kê", "Python", "Phân tích dữ liệu", "Học máy");
            case DEVOPS_ENGINEER -> List.of("Linux", "Docker", "CI/CD", "Kubernetes");
            case CLOUD_ENGINEER -> List.of("Linux", "Điện toán đám mây", "AWS");
            case MOBILE_DEVELOPER -> List.of("Android", "Kotlin", "Flutter");
            case UI_UX_DESIGNER -> List.of("Thiết kế giao diện", "UX", "Figma");
            case PROMPT_ENGINEER -> List.of("LLM", "Prompt Engineering", "RAG");
            case CYBERSECURITY_ENGINEER -> List.of("Mạng máy tính", "An toàn thông tin", "An ninh mạng");
            case OTHER -> List.of();
        };
    }

    List<String> catalogSearchTerms(CareerTrack track) {
        return switch (track) {
            case JAVA_ENGINEER -> List.of("Java", "OOP", "Hướng đối tượng", "Cấu trúc dữ liệu", "Thuật toán",
                    "SQL", "Cơ sở dữ liệu", "Spring Boot", "REST API", "JPA", "Git", "Docker");
            case BACKEND_DEVELOPER -> List.of("Backend", "Java", "Spring Boot", "SQL", "Cơ sở dữ liệu",
                    "REST API", "Node.js", "Python", "Cấu trúc dữ liệu", "Thuật toán", "Docker", "Microservices");
            case FRONTEND_DEVELOPER -> List.of("HTML", "CSS", "JavaScript", "TypeScript", "React",
                    "Vue", "Angular", "Web", "Giao diện", "Frontend", "Responsive");
            case FULLSTACK_DEVELOPER -> List.of("JavaScript", "TypeScript", "React", "Node.js", "Java",
                    "Spring Boot", "SQL", "Cơ sở dữ liệu", "REST API", "HTML", "Web", "Docker");
            case AI_ENGINEER -> List.of("Python", "Trí tuệ nhân tạo", "Machine Learning", "Học máy",
                    "Deep Learning", "Học sâu", "NLP", "Computer Vision", "LLM", "Xác suất thống kê", "PyTorch");
            case QA_TESTER -> List.of("Kiểm thử phần mềm", "Software Testing", "Testing", "Selenium",
                    "Automation", "QA", "Chất lượng phần mềm", "SQL", "REST API", "JUnit");
            case DATA_ENGINEER -> List.of("SQL", "Cơ sở dữ liệu", "Python", "ETL", "Spark",
                    "Big Data", "Data Warehouse", "Kafka", "Airflow", "Linux", "Docker");
            case DATA_SCIENTIST -> List.of("Thống kê", "Xác suất", "Python", "Phân tích dữ liệu",
                    "Data Science", "Học máy", "Machine Learning", "SQL", "Pandas", "Trực quan hóa");
            case DEVOPS_ENGINEER -> List.of("Linux", "Hệ điều hành", "Docker", "CI/CD", "Kubernetes",
                    "Mạng máy tính", "Cloud", "Git", "DevOps", "Terraform", "Nginx");
            case CLOUD_ENGINEER -> List.of("Linux", "Điện toán đám mây", "Cloud", "AWS", "Azure",
                    "GCP", "Docker", "Kubernetes", "Mạng máy tính", "An toàn thông tin");
            case MOBILE_DEVELOPER -> List.of("Android", "Kotlin", "Flutter", "Dart", "iOS",
                    "Swift", "React Native", "Di động", "Mobile", "Java", "REST API");
            case UI_UX_DESIGNER -> List.of("Thiết kế giao diện", "UI", "UX", "Figma",
                    "Trải nghiệm người dùng", "Thiết kế web", "Design System", "Đồ họa", "Mỹ thuật");
            case PROMPT_ENGINEER -> List.of("LLM", "Prompt Engineering", "RAG", "Trí tuệ nhân tạo",
                    "Python", "NLP", "Machine Learning", "Transformer", "LangChain");
            case CYBERSECURITY_ENGINEER -> List.of("An toàn thông tin", "An ninh mạng", "Mạng máy tính",
                    "Bảo mật", "Mật mã", "Cryptography", "Linux", "Hệ điều hành", "OWASP");
            case OTHER -> List.of();
        };
    }

    List<DocumentCardDto> search(CareerTrack track, CatalogSearchService catalog) {
        if (catalog == null) return List.of();
        final int maxDocs = 8;
        final int maxPerTerm = 2;
        var found = new LinkedHashMap<Long, DocumentCardDto>();
        for (String term : catalogSearchTerms(track)) {
            if (found.size() >= maxDocs) break;
            var match = Pattern.compile("\\b" + Pattern.quote(QueryNormalizationService.fold(term)) + "\\b");
            var page = catalog.search(new DocumentSearchRequest(term, CatalogSortType.SEARCH, 8, null, null),
                    "PERSONAL_STUDY", null);
            if (page == null || page.documents() == null) continue;
            int addedForTerm = 0;
            for (DocumentCardDto d : page.documents()) {
                if (found.size() >= maxDocs || addedForTerm >= maxPerTerm) break;
                if (d.id() == null || found.containsKey(d.id())) continue;
                String foldedTitle = QueryNormalizationService.fold(d.title());
                if (match.matcher(foldedTitle).find()) {
                    found.put(d.id(), d);
                    addedForTerm++;
                }
            }
        }
        return List.copyOf(found.values());
    }

    String outline(CareerTrack track) {
        StringBuilder answer = new StringBuilder("### ").append(track.getLabel());
        if (months > 0) answer.append(" trong ").append(months).append(" tháng");
        if (beginner) answer.append(" cho người mới bắt đầu");
        if (track == CareerTrack.BACKEND_DEVELOPER)
            answer.append("\n\nMình dùng Java và Spring Boot làm ví dụ cho hướng Backend trong hồ sơ của bạn.");
        var topics = subjects(track);
        int stages = months == 0 ? topics.size() : Math.min(months, topics.size());
        for (int i = 0; i < stages; i++) {
            int start = i * months / stages + 1, end = (i + 1) * months / stages;
            String label = months == 0 ? "Giai đoạn " + (i+1) : "Tháng " + start + (end > start ? "–" + end : "");
            answer.append("\n\n**").append(label).append("** · ")
                    .append(String.join(" và ", topics.subList(i * topics.size() / stages, (i+1) * topics.size() / stages)));
            if (stages == 4 && (track == CareerTrack.JAVA_ENGINEER || track == CareerTrack.BACKEND_DEVELOPER)) {
                answer.append(switch (topics.get(i)) {
                    case "Java" -> " — Học biến, vòng lặp, hàm và danh sách. Viết chương trình thêm, tìm và xóa sách.";
                    case "OOP" -> " — Tách sách, độc giả và phiếu mượn thành các lớp. Kiểm tra trường hợp sách đã hết.";
                    case "SQL" -> " — Thiết kế bảng MySQL và viết truy vấn tìm sách quá hạn.";
                    case "REST API" -> " — Thiết kế đường dẫn, dữ liệu JSON và mã phản hồi cho mượn trả sách.";
                    default -> " — Kết nối Spring Boot với MySQL, viết API mượn trả và kiểm thử các tình huống lỗi.";
                });
            }
        }
        if (stages < 4 && (track == CareerTrack.JAVA_ENGINEER || track == CareerTrack.BACKEND_DEVELOPER))
            answer.append("\n\n**Dự án thực hành** Xây dựng ứng dụng quản lý thư viện. Bắt đầu bằng chức năng thêm và tìm sách, lưu dữ liệu vào MySQL, sau đó viết API và kiểm thử luồng mượn trả.");
        return answer.toString();
    }
}
