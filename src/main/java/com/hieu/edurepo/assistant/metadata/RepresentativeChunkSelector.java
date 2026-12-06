package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.ChunkSelectionResult;
import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.SampledChunk;
import com.hieu.edurepo.assistant.service.AssistantQueryRouter;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Bộ chọn chunk đại diện thông minh (Intelligent Chunk Sampling) cho phân tích metadata PDF.
 * <p>
 * Chiến lược phân bổ linh hoạt mặc định (tối đa {@code maxChunks}, mặc định 20):
 * <ul>
 *   <li>~3 chunk trang bìa / tiêu đề / tác giả / xuất bản / bản quyền.</li>
 *   <li>~3 chunk giới thiệu / mục lục / mục tiêu tài liệu.</li>
 *   <li>~10 chunk kiến thức trọng tâm phân bố xuyên suốt các chương/vùng khác nhau.</li>
 *   <li>~2 chunk ví dụ / phương pháp / ứng dụng thực tế.</li>
 *   <li>~2 chunk kết luận / tổng kết.</li>
 * </ul>
 * Tự động loại bỏ chunk rỗng, header/footer lặp lại, nội dung trùng lặp và kiểm soát ngân sách token.
 */
@Component
public class RepresentativeChunkSelector {

    private static final int MIN_MEANINGFUL_CHARS = 40;
    private static final Pattern PAGE_NUMBER_ONLY = Pattern.compile("^(?:page|trang|p\\.)?\\s*\\d+(?:\\s*/\\s*\\d+)?\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern INTRO_TOC_SIGNAL = Pattern.compile(
            "\\b(muc luc|table of contents|contents|gioi thieu|introduction|loi noi dau|preface|abstract|tom tat|muc tieu|objectives?|overview|tong quan)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern COVER_META_SIGNAL = Pattern.compile(
            "\\b(tac gia|author|bien soan|nha xuat ban|publisher|isbn|copyright|ban quyen|creative commons|cc by|license|giay phep|dai hoc|university|khoa |faculty|bo mon|department|edition|lan xuat ban|giao trinh|bai giang|luan van|do an)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EXAMPLE_METHOD_SIGNAL = Pattern.compile(
            "\\b(vi du|example|phuong phap|methodology|methods?|ung dung|application|case study|thuc nghiem|experiment|thuc hanh|implementation|algorithm|thuat toan|code|listing|figure|bai tap|exercise)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONCLUSION_SIGNAL = Pattern.compile(
            "\\b(ket luan|conclusion|tong ket|summary|tom tat chuong|key takeaways|discussion|thao luan|huong phat trien|future work|references|tai lieu tham khao)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CHAPTER_SIGNAL = Pattern.compile(
            "\\b(chuong\\s+\\d+|chapter\\s+\\d+|phan\\s+\\d+|part\\s+\\d+|section\\s+\\d+|bai\\s+\\d+|unit\\s+\\d+|module\\s+\\d+)\\b",
            Pattern.CASE_INSENSITIVE);

    private final AiMetadataProperties properties;

    public RepresentativeChunkSelector(AiMetadataProperties properties) {
        this.properties = properties;
    }

    public ChunkSelectionResult select(List<Chunk> rawChunks, int totalPages, boolean partialExtraction) {
        return select(rawChunks, totalPages, partialExtraction, properties.getMaxChunks(),
                properties.getMaxTokenBudget(), properties.getMaxChunkChars());
    }

    /**
     * Adaptive Chunk Sampling (V3):
     * - Giới hạn mặc định được tập trung tại {@link AiMetadataProperties#getMaxChunks()} (mặc định 10 chunk)
     * - FAST: tối đa min(6, maxChunks) chunk
     * - STANDARD: tối đa maxChunks (mặc định 10 chunk)
     * - DEEP: tối đa maxChunks (tối ưu chi phí, không vượt trần cấu hình nộp tài liệu)
     * - SMART: tự động lựa chọn trong giới hạn maxChunks theo độ dài và cấu trúc chương
     */
    public ChunkSelectionResult selectAdaptive(List<Chunk> rawChunks,
                                               int totalPages,
                                               boolean partialExtraction,
                                               com.hieu.edurepo.upload.SmartUploadDtos.AnalysisMode mode) {
        com.hieu.edurepo.upload.SmartUploadDtos.AnalysisMode safeMode =
                mode != null ? mode : com.hieu.edurepo.upload.SmartUploadDtos.AnalysisMode.STANDARD;
        int configuredMax = Math.max(1, properties.getMaxChunks());
        int rawCount = rawChunks == null ? 0 : rawChunks.size();
        int targetChunks;
        int tokenBudget;
        switch (safeMode) {
            case FAST -> {
                targetChunks = Math.min(6, configuredMax);
                tokenBudget = Math.min(properties.getMaxTokenBudget(), 5_000);
            }
            case DEEP -> {
                targetChunks = configuredMax;
                tokenBudget = properties.getMaxTokenBudget();
            }
            case SMART -> {
                if (totalPages <= 12 && rawCount <= 18) {
                    targetChunks = Math.min(6, configuredMax);
                    tokenBudget = Math.min(properties.getMaxTokenBudget(), 5_500);
                } else {
                    targetChunks = configuredMax;
                    tokenBudget = properties.getMaxTokenBudget();
                }
            }
            default -> {
                targetChunks = configuredMax;
                tokenBudget = properties.getMaxTokenBudget();
            }
        }
        return select(rawChunks, totalPages, partialExtraction, targetChunks, tokenBudget, properties.getMaxChunkChars());
    }

    /**
     * Targeted Evidence Retrieval: khi thiếu bằng chứng cho các trường quan trọng (tác giả, giấy phép, năm XB, DOI/ISBN),
     * tìm tối đa {@code maxExtra} chunk chứa tín hiệu trực tiếp thay vì gửi toàn bộ PDF.
     */
    public List<SampledChunk> findTargetedEvidenceChunks(List<Chunk> rawChunks,
                                                         Set<Integer> excludedIndices,
                                                         int maxExtra) {
        if (rawChunks == null || rawChunks.isEmpty() || maxExtra <= 0) return List.of();
        List<SampledChunk> extra = new ArrayList<>();
        Set<Integer> excluded = excludedIndices != null ? excludedIndices : Set.of();
        for (Chunk chunk : rawChunks) {
            if (chunk == null || chunk.content() == null || chunk.content().isBlank()) continue;
            if (excluded.contains(chunk.ordinal())) continue;
            String folded = AssistantQueryRouter.removeDiacritics(chunk.content()).toLowerCase(Locale.ROOT);
            if (COVER_META_SIGNAL.matcher(folded).find()
                    || folded.contains("doi:") || folded.contains("10.")
                    || folded.contains("isbn") || folded.contains("copyright")
                    || folded.contains("creative commons") || folded.contains("published by")) {
                String trimmed = chunk.content().length() > 900
                        ? chunk.content().substring(0, 900) : chunk.content();
                extra.add(new SampledChunk(chunk.ordinal(), chunk.pageNumber(), chunk.section(),
                        "TARGETED_EVIDENCE", trimmed, 1.0));
                if (extra.size() >= maxExtra) break;
            }
        }
        return List.copyOf(extra);
    }

    public ChunkSelectionResult select(List<Chunk> rawChunks,
                                       int totalPages,
                                       boolean partialExtraction,
                                       int configuredMaxChunks,
                                       int maxTokenBudget,
                                       int maxChunkChars) {
        if (rawChunks == null || rawChunks.isEmpty()) {
            return new ChunkSelectionResult(totalPages, 0, 0, partialExtraction, 0, List.of());
        }

        int maxChunks = Math.max(1, configuredMaxChunks);
        Set<String> repeatedLines = detectRepeatedBoilerplateLines(rawChunks);
        List<Candidate> cleaned = cleanAndDeduplicate(rawChunks, repeatedLines, maxChunkChars);
        if (cleaned.isEmpty()) {
            return new ChunkSelectionResult(totalPages, rawChunks.size(), 0, partialExtraction, 0, List.of());
        }

        List<SelectedSlot> chosen;
        if (cleaned.size() <= maxChunks) {
            chosen = new ArrayList<>(cleaned.size());
            for (int i = 0; i < cleaned.size(); i++) {
                Candidate c = cleaned.get(i);
                chosen.add(new SelectedSlot(c, inferGroupForSmallDoc(c, i, cleaned.size())));
            }
        } else {
            chosen = sampleStrategically(cleaned, maxChunks);
        }

        // Sắp xếp lại theo thứ tự xuất hiện trong tài liệu để LLM dễ nắm cấu trúc logic
        chosen.sort(Comparator.comparingInt(slot -> slot.candidate().chunkIndex()));

        // Kiểm soát ngân sách token trước khi gửi OpenAI
        List<SampledChunk> finalChunks = new ArrayList<>(chosen.size());
        int usedTokens = 0;
        for (SelectedSlot slot : chosen) {
            Candidate c = slot.candidate();
            String content = c.cleanedText();
            int chunkTokens = AssistantProperties.estimateTokens(content) + 24;
            if (!finalChunks.isEmpty() && usedTokens + chunkTokens > maxTokenBudget) {
                int remainingChars = Math.max(0, (maxTokenBudget - usedTokens - 24) * 4);
                if (remainingChars >= 240) {
                    content = truncateCleanly(content, remainingChars);
                    chunkTokens = AssistantProperties.estimateTokens(content) + 24;
                    finalChunks.add(new SampledChunk(c.chunkIndex(), c.pageNumber(), c.sectionTitle(),
                            slot.group(), content, roundScore(c.densityScore())));
                    usedTokens += chunkTokens;
                }
                break;
            }
            finalChunks.add(new SampledChunk(c.chunkIndex(), c.pageNumber(), c.sectionTitle(),
                    slot.group(), content, roundScore(c.densityScore())));
            usedTokens += chunkTokens;
        }

        return new ChunkSelectionResult(
                totalPages,
                rawChunks.size(),
                finalChunks.size(),
                partialExtraction,
                usedTokens,
                List.copyOf(finalChunks)
        );
    }

    private List<SelectedSlot> sampleStrategically(List<Candidate> candidates, int maxChunks) {
        int n = candidates.size();
        // Phân bổ linh hoạt theo tỷ lệ 3 / 3 / 10 / 2 / 2 khi maxChunks = 20
        int coverQuota = Math.max(1, (int) Math.round(maxChunks * 0.15));
        int introQuota = Math.max(1, (int) Math.round(maxChunks * 0.15));
        int exampleQuota = Math.max(1, (int) Math.round(maxChunks * 0.10));
        int conclusionQuota = Math.max(1, (int) Math.round(maxChunks * 0.10));
        int coreQuota = Math.max(1, maxChunks - coverQuota - introQuota - exampleQuota - conclusionQuota);

        Set<Integer> pickedIndexes = new HashSet<>();
        List<SelectedSlot> selected = new ArrayList<>(maxChunks);

        // 1. Trang bìa / tiêu đề / tác giả / xuất bản (ưu tiên đầu tài liệu)
        int coverEnd = Math.min(n, Math.max(coverQuota * 2, (int) Math.ceil(n * 0.10)));
        pickTopFromRange(candidates, 0, coverEnd, coverQuota, "COVER_META",
                c -> c.coverScore() + c.densityScore() * 0.6 + (c.pos() == 0 ? 1.5 : 0.0),
                pickedIndexes, selected);

        // 2. Giới thiệu / mục lục / mục tiêu (vùng 5% - 25% đầu tài liệu)
        int introEnd = Math.min(n, Math.max(coverEnd + 3, (int) Math.ceil(n * 0.25)));
        pickTopFromRange(candidates, 0, introEnd, introQuota, "INTRO_TOC",
                c -> c.introScore() + c.densityScore() * 0.7,
                pickedIndexes, selected);

        // 3. Kết luận / tổng kết (vùng 20% cuối tài liệu)
        int conclusionStart = Math.max(0, (int) Math.floor(n * 0.80));
        pickTopFromRange(candidates, conclusionStart, n, conclusionQuota, "CONCLUSION",
                c -> c.conclusionScore() + c.densityScore() * 0.6,
                pickedIndexes, selected);

        // 4. Ví dụ / phương pháp / ứng dụng thực tế (phân bố phần thân tài liệu)
        int bodyStart = Math.min(n - 1, Math.max(1, (int) Math.floor(n * 0.12)));
        int bodyEnd = Math.max(bodyStart + 1, (int) Math.ceil(n * 0.90));
        pickTopFromRange(candidates, bodyStart, bodyEnd, exampleQuota, "EXAMPLE_METHOD",
                c -> c.exampleScore() + c.densityScore() * 0.7,
                pickedIndexes, selected);

        // 5. Kiến thức trọng tâm phân bố đều qua các chương/dải (stratified sampling)
        int remainingSlots = maxChunks - selected.size();
        int targetCore = Math.max(coreQuota, remainingSlots);
        pickStratifiedCore(candidates, bodyStart, bodyEnd, targetCore, pickedIndexes, selected);

        // 6. Tái phân bổ linh hoạt nếu vẫn còn slot trống (đảm bảo tận dụng đủ maxChunks)
        if (selected.size() < maxChunks) {
            int deficit = maxChunks - selected.size();
            candidates.stream()
                    .filter(c -> !pickedIndexes.contains(c.chunkIndex()))
                    .sorted(Comparator.comparingDouble(Candidate::densityScore).reversed())
                    .limit(deficit)
                    .forEach(c -> {
                        pickedIndexes.add(c.chunkIndex());
                        selected.add(new SelectedSlot(c, "CORE_KNOWLEDGE"));
                    });
        }

        return selected;
    }

    private void pickTopFromRange(List<Candidate> candidates, int fromIdx, int toIdx, int quota,
                                  String group, java.util.function.ToDoubleFunction<Candidate> scorer,
                                  Set<Integer> pickedIndexes, List<SelectedSlot> out) {
        if (quota <= 0 || fromIdx >= toIdx) return;
        List<Candidate> pool = new ArrayList<>();
        for (int i = fromIdx; i < toIdx && i < candidates.size(); i++) {
            Candidate c = candidates.get(i);
            if (!pickedIndexes.contains(c.chunkIndex())) {
                pool.add(c);
            }
        }
        pool.sort(Comparator.comparingDouble(scorer).reversed().thenComparingInt(Candidate::pos));
        int count = 0;
        for (Candidate c : pool) {
            if (count >= quota) break;
            pickedIndexes.add(c.chunkIndex());
            out.add(new SelectedSlot(c, group));
            count++;
        }
    }

    private void pickStratifiedCore(List<Candidate> candidates, int bodyStart, int bodyEnd, int quota,
                                    Set<Integer> pickedIndexes, List<SelectedSlot> out) {
        if (quota <= 0 || bodyStart >= bodyEnd) return;
        int span = bodyEnd - bodyStart;
        int bands = Math.min(quota, span);
        if (bands <= 0) return;

        // Chọn mỗi dải (chương/phân đoạn) 1 chunk mật độ thông tin cao nhất -> tránh tập trung 1 chương
        for (int b = 0; b < bands; b++) {
            int bandStart = bodyStart + (int) Math.floor((double) b * span / bands);
            int bandEnd = bodyStart + (int) Math.floor((double) (b + 1) * span / bands);
            if (bandEnd <= bandStart) bandEnd = Math.min(bodyEnd, bandStart + 1);
            Candidate best = null;
            double bestScore = -1.0;
            for (int i = bandStart; i < bandEnd && i < candidates.size(); i++) {
                Candidate c = candidates.get(i);
                if (pickedIndexes.contains(c.chunkIndex())) continue;
                double score = c.densityScore() + (c.hasChapterHeading() ? 0.45 : 0.0);
                if (score > bestScore) {
                    bestScore = score;
                    best = c;
                }
            }
            if (best != null) {
                pickedIndexes.add(best.chunkIndex());
                out.add(new SelectedSlot(best, "CORE_KNOWLEDGE"));
            }
        }
    }

    /**
     * Phát hiện các dòng header/footer lặp lại trên nhiều chunk (ví dụ tên sách, số trang, bản quyền lặp ở mỗi trang).
     */
    private Set<String> detectRepeatedBoilerplateLines(List<Chunk> chunks) {
        if (chunks.size() < 4) return Set.of();
        Map<String, Integer> lineFreq = new HashMap<>();
        for (Chunk chunk : chunks) {
            if (chunk.content() == null) continue;
            Set<String> uniqueLinesInChunk = new HashSet<>();
            String[] lines = chunk.content().split("\\R");
            for (int i = 0; i < lines.length; i++) {
                // Header/footer thường ở 2 dòng đầu hoặc 2 dòng cuối mỗi trang/chunk
                if (i >= 2 && i < lines.length - 2) continue;
                String norm = normalizeLine(lines[i]);
                if (norm.length() >= 4 && norm.length() <= 120) {
                    uniqueLinesInChunk.add(norm);
                }
            }
            for (String line : uniqueLinesInChunk) {
                lineFreq.merge(line, 1, Integer::sum);
            }
        }
        int threshold = Math.max(3, (int) Math.ceil(chunks.size() * 0.35));
        Set<String> repeated = new HashSet<>();
        for (var entry : lineFreq.entrySet()) {
            if (entry.getValue() >= threshold) {
                repeated.add(entry.getKey());
            }
        }
        return repeated;
    }

    private List<Candidate> cleanAndDeduplicate(List<Chunk> rawChunks, Set<String> repeatedLines, int maxChunkChars) {
        List<Candidate> result = new ArrayList<>();
        Set<String> seenExact = new HashSet<>();
        List<Set<String>> seenTokenSets = new ArrayList<>();

        for (Chunk chunk : rawChunks) {
            if (chunk == null || chunk.content() == null) continue;
            String stripped = stripBoilerplate(chunk.content(), repeatedLines);
            if (stripped.length() < MIN_MEANINGFUL_CHARS) continue;
            if (isMeaninglessNoise(stripped)) continue;

            String truncated = truncateCleanly(stripped, maxChunkChars);
            String folded = AssistantQueryRouter.removeDiacritics(truncated.toLowerCase(Locale.ROOT));
            String compactKey = MULTI_SPACE.matcher(folded).replaceAll(" ").trim();
            if (!seenExact.add(compactKey)) continue;

            Set<String> tokens = extractDistinctWords(folded);
            if (tokens.size() < 6) continue;
            if (isNearDuplicate(tokens, seenTokenSets)) continue;
            seenTokenSets.add(tokens);

            double density = computeInformationDensity(truncated, tokens);
            double coverScore = COVER_META_SIGNAL.matcher(folded).find() ? 1.4 : 0.0;
            double introScore = INTRO_TOC_SIGNAL.matcher(folded).find() ? 1.5 : 0.0;
            double exampleScore = EXAMPLE_METHOD_SIGNAL.matcher(folded).find() ? 1.4 : 0.0;
            double conclusionScore = CONCLUSION_SIGNAL.matcher(folded).find() ? 1.5 : 0.0;
            boolean hasChapter = CHAPTER_SIGNAL.matcher(folded).find();

            result.add(new Candidate(
                    result.size(),
                    chunk.ordinal(),
                    chunk.pageNumber(),
                    chunk.section(),
                    truncated,
                    density,
                    coverScore,
                    introScore,
                    exampleScore,
                    conclusionScore,
                    hasChapter
            ));
        }
        return result;
    }

    private static String stripBoilerplate(String content, Set<String> repeatedLines) {
        StringBuilder sb = new StringBuilder(content.length());
        String[] lines = content.split("\\R");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (PAGE_NUMBER_ONLY.matcher(trimmed).matches()) continue;
            if (!repeatedLines.isEmpty() && repeatedLines.contains(normalizeLine(trimmed))) continue;
            if (!sb.isEmpty()) sb.append('\n');
            sb.append(trimmed);
        }
        return sb.toString().trim();
    }

    private static boolean isMeaninglessNoise(String text) {
        int letters = 0;
        int totalNonSpace = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (!Character.isWhitespace(ch)) {
                totalNonSpace++;
                if (Character.isLetter(ch)) letters++;
            }
        }
        if (totalNonSpace == 0) return true;
        double letterRatio = (double) letters / totalNonSpace;
        return letterRatio < 0.35;
    }

    private static Set<String> extractDistinctWords(String foldedLower) {
        Set<String> set = new HashSet<>();
        for (String token : foldedLower.split("[^a-z0-9]+")) {
            if (token.length() >= 3) {
                set.add(token);
            }
        }
        return set;
    }

    private static boolean isNearDuplicate(Set<String> tokens, List<Set<String>> seenTokenSets) {
        // Chỉ so sánh với tối đa 40 chunk gần nhất để giữ O(n) nhanh cho PDF hàng trăm chunk
        int start = Math.max(0, seenTokenSets.size() - 40);
        for (int i = start; i < seenTokenSets.size(); i++) {
            Set<String> other = seenTokenSets.get(i);
            int minSize = Math.min(tokens.size(), other.size());
            int maxSize = Math.max(tokens.size(), other.size());
            if (minSize == 0 || (double) minSize / maxSize < 0.75) continue;
            int overlap = 0;
            for (String t : tokens) {
                if (other.contains(t)) overlap++;
            }
            double jaccard = (double) overlap / (tokens.size() + other.size() - overlap);
            if (jaccard >= 0.92) return true;
        }
        return false;
    }

    private static double computeInformationDensity(String text, Set<String> distinctWords) {
        int totalWords = Math.max(1, text.split("\\s+").length);
        double lexicalRichness = Math.min(1.0, (double) distinctWords.size() / Math.max(10, totalWords));
        double lengthFactor = Math.min(1.0, text.length() / 900.0);
        long sentenceBreaks = text.chars().filter(c -> c == '.' || c == ':' || c == ';').count();
        double structureFactor = Math.min(0.4, sentenceBreaks * 0.04);
        return lexicalRichness * 1.2 + lengthFactor * 0.8 + structureFactor;
    }

    private static String inferGroupForSmallDoc(Candidate c, int idx, int total) {
        if (idx == 0 || c.coverScore() > 0 && idx < 2) return "COVER_META";
        if (c.introScore() > 0 && idx < Math.max(3, total / 3)) return "INTRO_TOC";
        if (c.conclusionScore() > 0 && idx >= Math.max(1, total - 2)) return "CONCLUSION";
        if (c.exampleScore() > 0) return "EXAMPLE_METHOD";
        return "CORE_KNOWLEDGE";
    }

    private static String normalizeLine(String line) {
        return MULTI_SPACE.matcher(line == null ? "" : line.trim().toLowerCase(Locale.ROOT)).replaceAll(" ");
    }

    private static String truncateCleanly(String text, int maxChars) {
        if (text.length() <= maxChars) return text;
        int cut = text.lastIndexOf('\n', maxChars);
        if (cut < maxChars / 2) cut = text.lastIndexOf(' ', maxChars);
        if (cut < maxChars / 2) cut = maxChars;
        return text.substring(0, cut).trim();
    }

    private static double roundScore(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private record Candidate(
            int pos,
            int chunkIndex,
            Integer pageNumber,
            String sectionTitle,
            String cleanedText,
            double densityScore,
            double coverScore,
            double introScore,
            double exampleScore,
            double conclusionScore,
            boolean hasChapterHeading
    ) {
    }

    private record SelectedSlot(Candidate candidate, String group) {
    }
}
