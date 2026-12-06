package com.hieu.edurepo.assistant.rubric;

import com.hieu.edurepo.assistant.service.AssistantQueryRouter;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.dto.AssistantData.Index;
import com.hieu.edurepo.assistant.dto.RubricReviewDtos.SampledChunk;
import com.hieu.edurepo.assistant.dto.RubricReviewDtos.SamplingCoverage;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Chọn tập chunk đại diện trải đều toàn bộ tài liệu để AI nhận xét sơ bộ theo Rubric.
 * - Loại bỏ mục lục, đoạn lặp, header/footer, trang rỗng, chunk quá ngắn.
 * - Ưu tiên mở đầu/tóm tắt, nội dung chính, ví dụ/bài tập, hướng dẫn học tập, kết luận/tham khảo.
 * - Trải đều theo vùng ordinal thay vì chỉ lấy các chunk đầu tiên.
 * - Giới hạn số chunk, ký tự mỗi chunk và tổng ngữ cảnh gửi model.
 */
@Component
public class RubricChunkSelector {

    static final String ROLE_INTRO_SUMMARY = "Mở đầu / Tóm tắt / Mục tiêu";
    static final String ROLE_MAIN_CONTENT = "Nội dung chính";
    static final String ROLE_EXAMPLE_EXERCISE = "Ví dụ / Bài tập";
    static final String ROLE_LEARNING_GUIDE = "Cấu trúc / Hướng dẫn học tập";
    static final String ROLE_CONCLUSION_REF = "Kết luận / Tài liệu tham khảo";

    private static final Pattern TOC_DOTS_PATTERN = Pattern.compile("(\\.\\s*){4,}\\d+");
    private static final Pattern PAGE_NOISE_PATTERN = Pattern.compile("^(?:trang|page|p\\.)\\s*\\d+(?:\\s*/\\s*\\d+)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

    public record SelectionResult(List<SampledChunk> chunks, SamplingCoverage coverage) {}

    private record Candidate(Chunk chunk, String cleanText, String normText, String roleTag, int positionIndex) {}

    public SelectionResult select(Index index, List<Chunk> allChunks, AssistantProperties properties) {
        int maxChunks = properties.getRubricMaxChunks();
        int maxCharsPerChunk = properties.getRubricMaxCharsPerChunk();
        int maxTotalChars = properties.getRubricMaxTotalContextChars();
        int minChunkChars = properties.getRubricMinChunkChars();

        if (allChunks == null || allChunks.isEmpty()) {
            return emptyResult(0);
        }

        // 1. Sắp xếp theo ordinal tăng dần và lọc nhiễu (rỗng, quá ngắn, mục lục, header/footer lặp, trùng lặp)
        List<Chunk> ordered = allChunks.stream()
                .filter(Objects::nonNull)
                .filter(c -> index.id().equals(c.indexId()))
                .sorted(Comparator.comparingInt(Chunk::ordinal))
                .toList();

        List<Candidate> usable = filterNoiseAndDuplicates(ordered, minChunkChars);
        if (usable.isEmpty()) {
            return emptyResult(ordered.size());
        }

        // 2. Chọn trải đều theo phân vùng + ưu tiên đa dạng vai trò học thuật
        int targetCount = Math.min(maxChunks, usable.size());
        LinkedHashMap<String, Candidate> picked = new LinkedHashMap<>();

        // 2a. Ưu tiên 1 chunk Mở đầu / Tóm tắt trong 25% đầu tài liệu
        int introEnd = Math.max(1, (int) Math.ceil(usable.size() * 0.25));
        pickBestByRole(usable.subList(0, introEnd), ROLE_INTRO_SUMMARY, picked);
        if (picked.isEmpty()) {
            picked.put(usable.getFirst().chunk().id(), usable.getFirst());
        }

        // 2b. Ưu tiên 1 chunk Kết luận / Tài liệu tham khảo trong 25% cuối (nếu tài liệu có >= 2 chunk)
        if (usable.size() >= 2 && picked.size() < targetCount) {
            int tailStart = Math.max(1, (int) Math.floor(usable.size() * 0.75));
            Candidate tailBest = findBestByRole(usable.subList(tailStart, usable.size()), ROLE_CONCLUSION_REF, picked.keySet());
            if (tailBest != null) {
                picked.put(tailBest.chunk().id(), tailBest);
            } else {
                Candidate last = usable.getLast();
                if (!picked.containsKey(last.chunk().id())) {
                    picked.put(last.chunk().id(), last);
                }
            }
        }

        // 2c. Ưu tiên ít nhất 1 chunk Ví dụ / Bài tập nếu có trong tài liệu
        if (picked.size() < targetCount) {
            pickBestByRole(usable, ROLE_EXAMPLE_EXERCISE, picked);
        }

        // 2d. Ưu tiên ít nhất 1 chunk Hướng dẫn học tập / cấu trúc nếu có
        if (picked.size() < targetCount) {
            pickBestByRole(usable, ROLE_LEARNING_GUIDE, picked);
        }

        // 2e. Lấp đầy các slot còn lại bằng lấy mẫu phân tầng (stratified buckets) trải đều từ đầu đến cuối tài liệu
        int remaining = targetCount - picked.size();
        if (remaining > 0) {
            for (int slot = 0; slot < remaining; slot++) {
                double fraction = (slot + 1.0) / (remaining + 1.0);
                int idealIdx = Math.min(usable.size() - 1, Math.max(0, (int) Math.round(fraction * (usable.size() - 1))));
                Candidate chosen = findNearestUnpicked(usable, idealIdx, picked.keySet());
                if (chosen != null) {
                    picked.put(chosen.chunk().id(), chosen);
                }
            }
        }

        // 3. Sắp xếp lại các chunk đã chọn theo đúng thứ tự ordinal gốc và áp giới hạn ký tự
        List<Candidate> sortedPicked = picked.values().stream()
                .sorted(Comparator.comparingInt(c -> c.chunk().ordinal()))
                .toList();

        List<SampledChunk> sampled = new ArrayList<>();
        int totalSentChars = 0;
        LinkedHashSet<String> rolesCovered = new LinkedHashSet<>();

        for (Candidate cand : sortedPicked) {
            int budgetLeft = maxTotalChars - totalSentChars;
            if (budgetLeft < minChunkChars) {
                break;
            }
            int limit = Math.min(maxCharsPerChunk, budgetLeft);
            String excerpt = trimCleanly(cand.cleanText(), limit);
            if (excerpt.length() < Math.min(minChunkChars, 40)) {
                continue;
            }
            Chunk ch = cand.chunk();
            sampled.add(new SampledChunk(
                    ch.id(),
                    ch.indexId(),
                    index.documentId(),
                    index.versionId(),
                    ch.ordinal(),
                    ch.pageNumber(),
                    ch.section(),
                    cand.roleTag(),
                    excerpt
            ));
            totalSentChars += excerpt.length();
            rolesCovered.add(cand.roleTag());
        }

        if (sampled.isEmpty()) {
            return emptyResult(ordered.size());
        }

        double coveragePct = ordered.isEmpty() ? 0.0
                : Math.round(sampled.size() * 1000.0 / ordered.size()) / 10.0;
        String pageRange = describePageOrPositionRange(sampled, ordered);
        String summary = String.format(Locale.ROOT,
                "Đã lấy mẫu %d/%d chunk hợp lệ (%.1f%% tổng %d chunk của tài liệu; phạm vi: %s).",
                sampled.size(), usable.size(), coveragePct, ordered.size(), pageRange);

        SamplingCoverage coverage = new SamplingCoverage(
                ordered.size(),
                usable.size(),
                sampled.size(),
                totalSentChars,
                coveragePct,
                pageRange,
                List.copyOf(rolesCovered),
                summary
        );
        return new SelectionResult(List.copyOf(sampled), coverage);
    }

    private List<Candidate> filterNoiseAndDuplicates(List<Chunk> ordered, int minChunkChars) {
        // Đếm tần suất các dòng lặp lại nhiều lần (header/footer trang) để loại bỏ trước khi đánh giá độ dài
        Map<String, Integer> lineFreq = new HashMap<>();
        for (Chunk ch : ordered) {
            if (ch.content() == null) continue;
            Set<String> seenInChunk = new HashSet<>();
            for (String line : ch.content().split("\\R")) {
                String trimmed = MULTI_SPACE.matcher(line).replaceAll(" ").trim();
                if (trimmed.length() >= 4 && trimmed.length() <= 110 && seenInChunk.add(trimmed.toLowerCase(Locale.ROOT))) {
                    lineFreq.merge(trimmed.toLowerCase(Locale.ROOT), 1, Integer::sum);
                }
            }
        }
        int repeatedLineThreshold = ordered.size() >= 6 ? Math.max(3, (int) Math.ceil(ordered.size() * 0.45)) : Integer.MAX_VALUE;

        List<Candidate> usable = new ArrayList<>();
        Set<String> seenFingerprints = new HashSet<>();

        for (int i = 0; i < ordered.size(); i++) {
            Chunk ch = ordered.get(i);
            String cleaned = stripRepeatedLines(ch.content(), lineFreq, repeatedLineThreshold);
            if (cleaned.length() < minChunkChars) {
                continue;
            }
            String norm = normalize(cleaned);
            if (isTableOfContents(cleaned, norm, ch.section())) {
                continue;
            }
            if (!hasEnoughMeaningfulLetters(cleaned)) {
                continue;
            }
            String fp = shortHash(norm.length() > 360 ? norm.substring(0, 360) : norm);
            if (!seenFingerprints.add(fp)) {
                continue;
            }
            String role = classifyRole(norm, normalize(ch.section() == null ? "" : ch.section()), i, ordered.size());
            usable.add(new Candidate(ch, cleaned, norm, role, i));
        }
        return usable;
    }

    private String stripRepeatedLines(String raw, Map<String, Integer> lineFreq, int threshold) {
        if (raw == null || raw.isBlank()) return "";
        StringBuilder sb = new StringBuilder();
        for (String line : raw.split("\\R")) {
            String compact = MULTI_SPACE.matcher(line).replaceAll(" ").trim();
            if (compact.isEmpty()) continue;
            if (PAGE_NOISE_PATTERN.matcher(compact).matches()) continue;
            if (lineFreq.getOrDefault(compact.toLowerCase(Locale.ROOT), 0) >= threshold) continue;
            if (!sb.isEmpty()) sb.append('\n');
            sb.append(compact);
        }
        return sb.toString().trim();
    }

    private boolean isTableOfContents(String cleaned, String norm, String section) {
        String normSection = normalize(section == null ? "" : section);
        if (normSection.contains("muc luc") || normSection.contains("table of contents")) {
            return true;
        }
        String[] lines = cleaned.split("\\R");
        int dotLeaderLines = 0;
        for (String line : lines) {
            if (TOC_DOTS_PATTERN.matcher(line).find()) {
                dotLeaderLines++;
            }
        }
        if (dotLeaderLines >= 3 || (lines.length >= 3 && dotLeaderLines >= lines.length * 0.45)) {
            return true;
        }
        return (norm.startsWith("muc luc") || norm.startsWith("table of contents")) && dotLeaderLines >= 2;
    }

    private boolean hasEnoughMeaningfulLetters(String text) {
        int letters = 0;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetter(text.charAt(i))) letters++;
        }
        return letters >= 40 && (letters * 1.0 / text.length()) >= 0.40;
    }

    private String classifyRole(String norm, String normSection, int position, int total) {
        String combined = normSection + " " + norm;
        if (position <= Math.max(1, total / 5) && containsAny(combined,
                "gioi thieu", "mo dau", "tom tat", "muc tieu", "abstract", "introduction", "overview", "chuan dau ra", "loi noi dau")) {
            return ROLE_INTRO_SUMMARY;
        }
        if (containsAny(combined,
                "vi du", "bai tap", "thuc hanh", "tinh huong", "cau hoi on tap", "case study", "example", "exercise", "problem", "lab ")) {
            return ROLE_EXAMPLE_EXERCISE;
        }
        if (containsAny(combined,
                "huong dan hoc", "muc tieu chuong", "tom tat chuong", "luu y", "quy trinh", "cac buoc", "learning outcome", "study guide", "checklist", "bang tong hop")) {
            return ROLE_LEARNING_GUIDE;
        }
        if (position >= Math.max(1, (int) (total * 0.7)) && containsAny(combined,
                "ket luan", "tong ket", "tai lieu tham khao", "references", "bibliography", "conclusion", "summary")) {
            return ROLE_CONCLUSION_REF;
        }
        return ROLE_MAIN_CONTENT;
    }

    private boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) return true;
        }
        return false;
    }

    private void pickBestByRole(List<Candidate> candidates, String targetRole, Map<String, Candidate> picked) {
        Candidate best = findBestByRole(candidates, targetRole, picked.keySet());
        if (best != null) {
            picked.put(best.chunk().id(), best);
        }
    }

    private Candidate findBestByRole(List<Candidate> candidates, String targetRole, Set<String> excludedIds) {
        Candidate best = null;
        for (Candidate c : candidates) {
            if (excludedIds.contains(c.chunk().id())) continue;
            if (!targetRole.equals(c.roleTag())) continue;
            if (best == null || c.cleanText().length() > best.cleanText().length()) {
                best = c;
            }
        }
        return best;
    }

    private Candidate findNearestUnpicked(List<Candidate> usable, int idealIdx, Set<String> pickedIds) {
        for (int delta = 0; delta < usable.size(); delta++) {
            int right = idealIdx + delta;
            if (right < usable.size() && !pickedIds.contains(usable.get(right).chunk().id())) {
                return usable.get(right);
            }
            int left = idealIdx - delta;
            if (delta > 0 && left >= 0 && !pickedIds.contains(usable.get(left).chunk().id())) {
                return usable.get(left);
            }
        }
        return null;
    }

    private String trimCleanly(String text, int maxChars) {
        if (text.length() <= maxChars) return text;
        String cut = text.substring(0, maxChars);
        int lastSentence = Math.max(cut.lastIndexOf(". "), Math.max(cut.lastIndexOf('\n'), cut.lastIndexOf("; ")));
        if (lastSentence >= (int) (maxChars * 0.65)) {
            return cut.substring(0, lastSentence + 1).trim();
        }
        int lastSpace = cut.lastIndexOf(' ');
        if (lastSpace >= (int) (maxChars * 0.75)) {
            return cut.substring(0, lastSpace).trim() + "…";
        }
        return cut.trim() + "…";
    }

    private String describePageOrPositionRange(List<SampledChunk> sampled, List<Chunk> ordered) {
        List<Integer> pages = sampled.stream().map(SampledChunk::pageNumber).filter(Objects::nonNull).sorted().toList();
        if (!pages.isEmpty()) {
            int first = pages.getFirst();
            int last = pages.getLast();
            return first == last ? "Trang " + first : "Trang " + first + "–" + last;
        }
        int minOrd = sampled.stream().mapToInt(SampledChunk::ordinal).min().orElse(0) + 1;
        int maxOrd = sampled.stream().mapToInt(SampledChunk::ordinal).max().orElse(0) + 1;
        return "Đoạn #" + minOrd + "–#" + maxOrd + " / " + ordered.size();
    }

    private SelectionResult emptyResult(int totalChunks) {
        return new SelectionResult(
                List.of(),
                new SamplingCoverage(totalChunks, 0, 0, 0, 0.0, "Không có", List.of(),
                        "Không tìm thấy đoạn nội dung hợp lệ sau khi lọc nhiễu.")
        );
    }

    private static String normalize(String value) {
        return AssistantQueryRouter.removeDiacritics(value.toLowerCase(Locale.ROOT))
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String shortHash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 12);
        } catch (Exception e) {
            return String.valueOf(value.hashCode());
        }
    }
}
