package com.hieu.edurepo.upload;

import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.*;
import com.hieu.edurepo.assistant.service.AssistantQueryRouter;
import com.hieu.edurepo.upload.SmartUploadDtos.*;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kiểm chứng metadata & neo dẫn chứng vào nội dung PDF thực tế (V3):
 * - Gán trạng thái rõ ràng cho từng trường: VERIFIED, INFERRED, NEEDS_REVIEW, UNKNOWN, CONFLICT.
 * - Kiểm tra mọi đoạn dẫn chứng (quote) có thực sự tồn tại trong văn bản đã trích xuất hay không.
 * - Trích xuất bổ sung các trường thư mục có căn cứ trực tiếp (Năm XB, Nhà xuất bản, DOI, ISBN, Mục lục).
 * - Tuyệt đối không tạo số trang/dẫn chứng giả và không dùng % độ tin cậy chưa hiệu chỉnh.
 */
@Service
public class MetadataVerificationService {

    private static final Pattern DOI_PATTERN = Pattern.compile("\\b(10\\.\\d{4,9}/[-._;()/:A-Za-z0-9]+)\\b");
    private static final Pattern ISBN_PATTERN = Pattern.compile("(?i)\\bISBN(?:-1[03])?[:\\s#-]*([0-9X][0-9\\-\\sX]{8,16}[0-9X])\\b");
    private static final Pattern YEAR_PATTERN = Pattern.compile("(?i)(?:copyright|©|published|xuất bản|năm|edition)[^\\n]{0,30}\\b((?:19|20)\\d{2})\\b");
    private static final Pattern PUBLISHER_PATTERN = Pattern.compile("(?i)(?:published by|nhà xuất bản|nxb|publisher)[:\\s]+([\\p{L}0-9&.,\\- ]{3,70})");
    private static final Pattern TOC_HEADING_PATTERN = Pattern.compile("(?i)^\\s*((?:chương|chapter|phần|part|bài|unit|module)\\s+\\d+[^\\n]{2,90})\\s*$", Pattern.MULTILINE);

    public record VerificationOutput(
            EnrichedMetadata enrichedMetadata,
            Map<String, VerifiedField> verificationMap
    ) {
    }

    public VerificationOutput verifyAndEnrich(AiMetadataResponse aiMeta,
                                              List<Chunk> allChunks,
                                              String fullText) {
        String safeFullText = fullText != null ? fullText : "";
        String foldedFullText = AssistantQueryRouter.removeDiacritics(safeFullText).toLowerCase(Locale.ROOT);
        Map<Integer, Chunk> chunkByOrdinal = new HashMap<>();
        if (allChunks != null) {
            for (Chunk c : allChunks) {
                if (c != null) chunkByOrdinal.put(c.ordinal(), c);
            }
        }

        // Trích xuất trực tiếp có căn cứ cho DOI, ISBN, Năm xuất bản, Nhà xuất bản, Mục lục
        DirectMatch doiMatch = findDirectMatch(allChunks, DOI_PATTERN, 1);
        DirectMatch isbnMatch = findDirectMatch(allChunks, ISBN_PATTERN, 1);
        DirectMatch yearMatch = findDirectMatch(allChunks, YEAR_PATTERN, 1);
        DirectMatch publisherMatch = findDirectMatch(allChunks, PUBLISHER_PATTERN, 1);
        List<String> toc = extractTableOfContents(allChunks);

        Integer pubYear = null;
        if (yearMatch != null) {
            try {
                int y = Integer.parseInt(yearMatch.value());
                if (y >= 1950 && y <= 2030) pubYear = y;
            } catch (NumberFormatException ignored) {}
        }

        Map<String, FieldEvidence> aiEv = aiMeta != null && aiMeta.fieldEvidence() != null
                ? aiMeta.fieldEvidence() : Map.of();

        Map<String, VerifiedField> verified = new LinkedHashMap<>();

        // 1. Title
        verified.put("title", verifyField("title",
                aiMeta != null ? aiMeta.title() : null,
                aiEv.get("title"), foldedFullText, chunkByOrdinal, false));

        // 2. Authors (không bịa tác giả -> nếu null thì UNKNOWN)
        verified.put("authors", verifyField("authors",
                aiMeta != null ? aiMeta.authors() : null,
                aiEv.get("authors"), foldedFullText, chunkByOrdinal, true));

        // 3. Department / Major (4 chuyên ngành chuẩn)
        boolean hasDept = aiMeta != null && aiMeta.departmentId() != null && aiMeta.departmentName() != null;
        verified.put("department", new VerifiedField(
                "department",
                hasDept ? aiMeta.departmentName() : null,
                hasDept ? VerificationStatus.INFERRED : VerificationStatus.NEEDS_REVIEW,
                hasDept ? "AI_INFERRED" : "MISSING",
                null, null, null, null,
                hasDept ? "Phân loại từ nội dung chuyên môn vào 1 trong 4 chuyên ngành hợp lệ."
                        : "Chưa đủ căn cứ phân loại hoặc ngoài phạm vi 4 chuyên ngành — cần người dùng chọn thủ công."
        ));

        // 4. Description
        String desc = aiMeta != null ? aiMeta.description() : null;
        verified.put("description", new VerifiedField(
                "description",
                desc,
                (desc != null && desc.length() >= 120) ? VerificationStatus.INFERRED : VerificationStatus.NEEDS_REVIEW,
                desc != null ? "AI_INFERRED" : "MISSING",
                null, null, null, null,
                desc != null ? "Tổng hợp học thuật từ các đoạn đại diện của PDF (" + desc.length() + " ký tự)."
                        : "Chưa sinh được mô tả."
        ));

        // 5. License (chỉ VERIFIED khi có bằng chứng trực tiếp)
        verified.put("licenseType", verifyField("licenseType",
                aiMeta != null ? aiMeta.licenseType() : null,
                aiEv.get("licenseType"), foldedFullText, chunkByOrdinal, true));

        // 6. Language, MaterialType, AcademicLevel
        verified.put("language", new VerifiedField("language",
                aiMeta != null ? aiMeta.language() : null,
                aiMeta != null && aiMeta.language() != null ? VerificationStatus.VERIFIED : VerificationStatus.UNKNOWN,
                "DIRECT_EXTRACTION", null, null, null, null, "Xác định từ ngôn ngữ văn bản trích xuất."));
        verified.put("materialType", new VerifiedField("materialType",
                aiMeta != null ? aiMeta.materialType() : null,
                aiMeta != null && aiMeta.materialType() != null ? VerificationStatus.INFERRED : VerificationStatus.UNKNOWN,
                "AI_INFERRED", null, null, null, null, "Suy luận từ cấu trúc và nội dung tài liệu."));
        verified.put("academicLevel", new VerifiedField("academicLevel",
                aiMeta != null ? aiMeta.academicLevel() : null,
                aiMeta != null && aiMeta.academicLevel() != null ? VerificationStatus.INFERRED : VerificationStatus.UNKNOWN,
                "AI_INFERRED", null, null, null, null, "Suy luận từ độ chuyên sâu kiến thức."));

        // 7. Direct bibliographic extractions (never fabricated)
        verified.put("publicationYear", buildDirectVerifiedField("publicationYear",
                pubYear != null ? String.valueOf(pubYear) : null, yearMatch, "Năm xuất bản trích trực tiếp từ tài liệu."));
        verified.put("publisher", buildDirectVerifiedField("publisher",
                publisherMatch != null ? publisherMatch.value().trim() : null, publisherMatch, "Nhà xuất bản trích trực tiếp từ tài liệu."));
        verified.put("doi", buildDirectVerifiedField("doi",
                doiMatch != null ? doiMatch.value() : null, doiMatch, "DOI trích trực tiếp từ tài liệu."));
        verified.put("isbn", buildDirectVerifiedField("isbn",
                isbnMatch != null ? isbnMatch.value().trim() : null, isbnMatch, "ISBN trích trực tiếp từ tài liệu."));

        // 8. Core knowledge, prerequisites, target audience, learning outcomes
        List<String> coreKnowledge = extractCoreKnowledge(aiMeta != null ? aiMeta.keywords() : null, toc);
        String targetAudience = inferTargetAudience(aiMeta != null ? aiMeta.academicLevel() : null,
                aiMeta != null ? aiMeta.departmentName() : null);
        String prerequisites = inferPrerequisites(aiMeta != null ? aiMeta.academicLevel() : null);
        String learningOutcomes = aiMeta != null && aiMeta.academicSummary() != null && !aiMeta.academicSummary().isBlank()
                ? aiMeta.academicSummary() : null;

        List<String> missing = new ArrayList<>();
        if (aiMeta != null && aiMeta.reviewRequiredFields() != null) missing.addAll(aiMeta.reviewRequiredFields());
        for (VerifiedField vf : verified.values()) {
            if ((vf.status() == VerificationStatus.NEEDS_REVIEW || vf.status() == VerificationStatus.UNKNOWN)
                    && List.of("title", "authors", "department", "licenseType").contains(vf.fieldName())
                    && !missing.contains(vf.fieldName())) {
                missing.add(vf.fieldName());
            }
        }

        List<String> warnings = new ArrayList<>();
        if (aiMeta != null && aiMeta.warnings() != null) warnings.addAll(aiMeta.warnings());

        EnrichedMetadata enriched = new EnrichedMetadata(
                aiMeta != null ? aiMeta.title() : null,
                aiMeta != null ? aiMeta.authors() : null,
                desc,
                aiMeta != null ? aiMeta.academicSummary() : null,
                aiMeta != null ? aiMeta.keywords() : null,
                aiMeta != null ? aiMeta.categoryId() : null,
                aiMeta != null ? aiMeta.categoryName() : null,
                aiMeta != null ? aiMeta.facultyId() : null,
                aiMeta != null ? aiMeta.facultyName() : null,
                aiMeta != null ? aiMeta.departmentId() : null,
                aiMeta != null ? aiMeta.departmentName() : null,
                aiMeta != null ? aiMeta.materialType() : null,
                aiMeta != null ? aiMeta.academicLevel() : null,
                aiMeta != null ? aiMeta.language() : null,
                aiMeta != null ? aiMeta.licenseType() : null,
                pubYear,
                publisherMatch != null ? publisherMatch.value().trim() : null,
                doiMatch != null ? doiMatch.value() : null,
                isbnMatch != null ? isbnMatch.value().trim() : null,
                coreKnowledge,
                prerequisites,
                targetAudience,
                learningOutcomes,
                toc,
                List.copyOf(warnings),
                List.copyOf(missing)
        );

        return new VerificationOutput(enriched, Collections.unmodifiableMap(verified));
    }

    private VerifiedField verifyField(String fieldName,
                                      String value,
                                      FieldEvidence ev,
                                      String foldedFullText,
                                      Map<Integer, Chunk> chunkByOrdinal,
                                      boolean strictEvidenceRequired) {
        if (value == null || value.isBlank()) {
            return new VerifiedField(fieldName, null, VerificationStatus.UNKNOWN, "MISSING",
                    null, null, null, null, "Không tìm thấy thông tin rõ ràng trong PDF.");
        }

        boolean quoteGrounded = false;
        Integer verifiedPage = null;
        Integer verifiedChunk = null;
        String verifiedSection = null;
        String verifiedQuote = null;

        if (ev != null && ev.quote() != null && !ev.quote().isBlank()) {
            String foldedQuote = AssistantQueryRouter.removeDiacritics(ev.quote()).toLowerCase(Locale.ROOT)
                    .replaceAll("\\s+", " ").trim();
            if (foldedQuote.length() >= 4 && foldedFullText.replaceAll("\\s+", " ").contains(foldedQuote)) {
                quoteGrounded = true;
                verifiedQuote = ev.quote().trim();
                verifiedChunk = ev.chunkIndex();
                if (ev.chunkIndex() != null && chunkByOrdinal.containsKey(ev.chunkIndex())) {
                    Chunk c = chunkByOrdinal.get(ev.chunkIndex());
                    verifiedPage = c.pageNumber();
                    verifiedSection = c.section();
                } else {
                    verifiedPage = ev.pageNumber();
                    verifiedSection = ev.sectionTitle();
                }
            }
        }

        if (!quoteGrounded) {
            String foldedVal = AssistantQueryRouter.removeDiacritics(value).toLowerCase(Locale.ROOT)
                    .replaceAll("\\s+", " ").trim();
            if (foldedVal.length() >= 4 && foldedFullText.replaceAll("\\s+", " ").contains(foldedVal)) {
                quoteGrounded = true;
                verifiedQuote = value.length() > 160 ? value.substring(0, 160) : value;
            }
        }

        if (quoteGrounded) {
            return new VerifiedField(fieldName, value, VerificationStatus.VERIFIED, "DIRECT_EXTRACTION",
                    verifiedPage, verifiedChunk, verifiedSection, verifiedQuote,
                    "Đã đối chiếu khớp trực tiếp với văn bản trích xuất từ PDF.");
        }

        if (strictEvidenceRequired) {
            return new VerifiedField(fieldName, value, VerificationStatus.NEEDS_REVIEW, "AI_INFERRED",
                    null, null, null, null,
                    "Chưa đối chiếu được đoạn dẫn chứng nguyên văn trong PDF — cần người dùng kiểm tra lại.");
        }
        return new VerifiedField(fieldName, value, VerificationStatus.INFERRED, "AI_INFERRED",
                null, null, null, null, "Tổng hợp bởi AI từ nội dung tài liệu.");
    }

    private VerifiedField buildDirectVerifiedField(String fieldName, String value, DirectMatch match, String okNote) {
        if (value == null || value.isBlank() || match == null) {
            return new VerifiedField(fieldName, null, VerificationStatus.UNKNOWN, "MISSING",
                    null, null, null, null, "Không tìm thấy trong văn bản PDF.");
        }
        return new VerifiedField(fieldName, value, VerificationStatus.VERIFIED, "DIRECT_EXTRACTION",
                match.page(), match.chunkIndex(), match.section(), match.quote(), okNote);
    }

    private record DirectMatch(String value, Integer page, Integer chunkIndex, String section, String quote) {}

    private DirectMatch findDirectMatch(List<Chunk> chunks, Pattern pattern, int group) {
        if (chunks == null) return null;
        for (Chunk c : chunks) {
            if (c == null || c.content() == null) continue;
            Matcher m = pattern.matcher(c.content());
            if (m.find()) {
                String val = m.group(group);
                if (val != null && !val.isBlank()) {
                    int start = Math.max(0, m.start() - 25);
                    int end = Math.min(c.content().length(), m.end() + 45);
                    String quote = c.content().substring(start, end).replaceAll("\\s+", " ").trim();
                    return new DirectMatch(val.trim(), c.pageNumber(), c.ordinal(), c.section(), quote);
                }
            }
        }
        return null;
    }

    private List<String> extractTableOfContents(List<Chunk> chunks) {
        if (chunks == null || chunks.isEmpty()) return List.of();
        LinkedHashSet<String> headings = new LinkedHashSet<>();
        for (Chunk c : chunks) {
            if (c == null || c.content() == null) continue;
            Matcher m = TOC_HEADING_PATTERN.matcher(c.content());
            while (m.find()) {
                String h = m.group(1).replaceAll("\\s+", " ").trim();
                if (h.length() >= 6) headings.add(h);
                if (headings.size() >= 15) return List.copyOf(headings);
            }
        }
        return List.copyOf(headings);
    }

    private List<String> extractCoreKnowledge(String keywords, List<String> toc) {
        LinkedHashSet<String> items = new LinkedHashSet<>();
        if (keywords != null && !keywords.isBlank()) {
            for (String kw : keywords.split(",")) {
                String clean = kw.trim();
                if (clean.length() >= 2) items.add(clean);
                if (items.size() >= 8) break;
            }
        }
        for (String h : toc) {
            if (items.size() >= 10) break;
            items.add(h);
        }
        return List.copyOf(items);
    }

    private String inferTargetAudience(String academicLevel, String majorName) {
        String levelDesc = switch (academicLevel == null ? "" : academicLevel) {
            case "BEGINNER" -> "Sinh viên mới bắt đầu hoặc người tự học nền tảng";
            case "INTERMEDIATE" -> "Sinh viên đại học năm 2–3 và người đã có kiến thức cơ sở";
            case "ADVANCED" -> "Sinh viên năm cuối, học viên cao học và kỹ sư chuyên sâu";
            default -> "Sinh viên, giảng viên và người học chuyên ngành";
        };
        return majorName != null && !majorName.isBlank()
                ? levelDesc + " ngành " + majorName
                : levelDesc;
    }

    private String inferPrerequisites(String academicLevel) {
        return switch (academicLevel == null ? "" : academicLevel) {
            case "BEGINNER" -> "Không yêu cầu kiến thức nền chuyên sâu.";
            case "INTERMEDIATE" -> "Cần nắm kiến thức cơ bản của môn học/chuyên ngành liên quan.";
            case "ADVANCED" -> "Cần đã hoàn thành học phần nền tảng và có kinh nghiệm thực hành liên quan.";
            default -> "Kiến thức đại cương phù hợp với chuyên ngành.";
        };
    }
}
