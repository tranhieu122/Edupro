package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.python.PythonChunkingProvider;
import org.springframework.beans.factory.annotation.Autowired;
import java.text.Normalizer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/**
 * Chia block văn bản thành chunk giới hạn ký tự.
 * Giữ số trang/section, ưu tiên cắt ở xuống dòng hoặc khoảng trắng.
 * Sinh cả token có dấu, không dấu và prefix để lexical retrieval chịu lỗi tốt hơn.
 */
@Component
public class DocumentChunker {
    static final Set<String> VALID_LOCATION_TYPES = Set.of("PAGE", "PARAGRAPH", "LINE", "SECTION", "UNKNOWN");
    private static final Pattern CJK_RUNS = Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]+");
    private static final Pattern NON_ALNUM = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern TECH_SPECIAL_TOKENS = Pattern.compile("(?i)(?:@[A-Za-z_][A-Za-z0-9_]*|(?:^|(?<=\\s|\\(|\\[|,))(?:c\\+\\+|c#|\\.net)(?=$|[\\s,.;:?!)/\\]]))");
    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
    private static final JsonMapper BOX_MAPPER = JsonMapper.builder().build();
    private final AssistantProperties properties;
    private final PythonChunkingProvider pythonChunkingProvider;

    public DocumentChunker(AssistantProperties properties) {
        this(properties, null);
    }

    @Autowired
    public DocumentChunker(AssistantProperties properties,
                           @Autowired(required = false) PythonChunkingProvider pythonChunkingProvider) {
        this.properties = properties;
        this.pythonChunkingProvider = pythonChunkingProvider;
    }

    public List<Chunk> chunks(String indexId,DocumentTextExtractor.Extracted extracted) {
        if (pythonChunkingProvider != null && pythonChunkingProvider.available()) {
            var semantic = tryPythonSemanticChunks(indexId, extracted);
            if (!semantic.isEmpty()) {
                return semantic;
            }
        }
        return fixedSizeChunks(indexId, extracted);
    }

    private List<Chunk> tryPythonSemanticChunks(String indexId, DocumentTextExtractor.Extracted extracted) {
        var maybe = pythonChunkingProvider.chunk(extracted);
        if (maybe.isEmpty()) return List.of();

        var blocks = extracted.blocks();
        long[] blockOffsets = new long[blocks.size()];
        long fallbackOffset = 0;
        for (int i = 0; i < blocks.size(); i++) {
            var b = blocks.get(i);
            long off = b.startOffset() >= 0 ? b.startOffset() : fallbackOffset;
            blockOffsets[i] = off;
            fallbackOffset = off + (b.text() != null ? b.text().length() : 0) + 2;
        }

        var result = new ArrayList<Chunk>(maybe.get().chunks().size());
        var seenHashes = new HashSet<String>();
        for (var sc : maybe.get().chunks()) {
            int bIdx = sc.blockIndex();
            if (bIdx < 0 || bIdx >= blocks.size()) continue;
            var block = blocks.get(bIdx);
            String text = block.text();
            if (text == null || text.isBlank()) continue;

            int localStart = Math.max(0, Math.min(sc.startOffset(), text.length()));
            int localEnd = Math.max(localStart, Math.min(sc.endOffset(), text.length()));
            if (localEnd <= localStart) continue;

            String raw = text.substring(localStart, localEnd);
            int leading = 0, trailing = raw.length();
            while (leading < trailing && Character.isWhitespace(raw.charAt(leading))) leading++;
            while (trailing > leading && Character.isWhitespace(raw.charAt(trailing - 1))) trailing--;
            String part = raw.substring(leading, trailing);
            if (part.isEmpty()) continue;

            String contentHash = hash(part);
            if (!seenHashes.add(contentHash)) continue;

            int exactStart = localStart + leading;
            int exactEnd = localStart + trailing;
            String locationType = VALID_LOCATION_TYPES.contains(block.locationType()) ? block.locationType() : "UNKNOWN";
            Integer startLine = block.startLine() == null ? null : block.startLine() + lineBreaks(text, 0, exactStart);
            Integer endLine = startLine == null ? null : startLine + lineBreaks(text, exactStart, exactEnd);
            List<HighlightBox> boxes = extractHighlightBoxes(block, exactStart, exactEnd);
            String boxesJson = boxes.isEmpty() ? null : serializeBoxes(boxes);
            String section = (sc.section() != null && !sc.section().isBlank()) ? sc.section() : block.section();

            result.add(new Chunk(
                    UUID.randomUUID().toString(), indexId, result.size(), block.page(), section, part,
                    blockOffsets[bIdx] + exactStart, blockOffsets[bIdx] + exactEnd,
                    block.paragraphNumber(), block.tableIndex(), startLine, endLine, locationType,
                    contentHash, block.pageWidth(), block.pageHeight(), boxesJson
            ));
        }
        return result;
    }

    private List<Chunk> fixedSizeChunks(String indexId,DocumentTextExtractor.Extracted extracted) {
        int limit=Math.max(200,properties.getChunkChars());
        int overlap=Math.max(0,Math.min(properties.getOverlapChars(),limit/3));
        var result=new ArrayList<Chunk>();
        var seenHashes=new HashSet<String>();
        long fallbackBlockOffset=0;
        for(var block:extracted.blocks()) {
            String text=block.text();
            String locationType=VALID_LOCATION_TYPES.contains(block.locationType())?block.locationType():"UNKNOWN";
            long blockOffset=block.startOffset()>=0?block.startOffset():fallbackBlockOffset;
            for(int start=0;start<text.length();) {
                int end=Math.min(text.length(),start+limit);
                if(end<text.length()) {
                    end = chooseStructureAwareBoundary(text, start, end, limit);
                    if(end>start && Character.isHighSurrogate(text.charAt(end-1))) end--;
                }
                String raw=text.substring(start,end);
                int leading=0,trailing=raw.length();
                while(leading<trailing && Character.isWhitespace(raw.charAt(leading))) leading++;
                while(trailing>leading && Character.isWhitespace(raw.charAt(trailing-1))) trailing--;
                String part=raw.substring(leading,trailing);
                if(!part.isEmpty()) {
                    String contentHash=hash(part);
                    if(seenHashes.add(contentHash)) {
                        int localStart=start+leading,localEnd=start+trailing;
                        Integer startLine=block.startLine()==null?null:block.startLine()+lineBreaks(text,0,localStart);
                        Integer endLine=startLine==null?null:startLine+lineBreaks(text,localStart,localEnd);
                        List<HighlightBox> boxes=extractHighlightBoxes(block,localStart,localEnd);
                        String boxesJson=boxes.isEmpty()?null:serializeBoxes(boxes);
                        result.add(new Chunk(UUID.randomUUID().toString(),indexId,result.size(),block.page(),block.section(),part,
                            blockOffset+localStart,blockOffset+localEnd,block.paragraphNumber(),block.tableIndex(),
                            startLine,endLine,locationType,contentHash,block.pageWidth(),block.pageHeight(),boxesJson));
                    }
                }
                if(end==text.length()) break;
                start=Math.max(start+1,end-overlap);
                if(Character.isLowSurrogate(text.charAt(start))) start++;
            }
            fallbackBlockOffset=blockOffset+text.length()+2;
        }
        return result;
    }

    /**
     * Structure-aware split boundary selector for Java chunking fallback.
     * Avoids cutting inside fenced code blocks, Markdown tables, or mid-sentence while
     * preserving exact raw offsets for citation verification and PDF highlight boxes.
     */
    static int chooseStructureAwareBoundary(String text, int start, int targetEnd, int limit) {
        int minBoundary = start + Math.max(40, limit / 2);
        // 1. Protect open fenced code block (``` ... ```): if targetEnd falls inside a fence,
        // prefer cutting right before the fence opener (if past minBoundary) or right after its closer (if within +30% limit).
        String slice = text.substring(start, targetEnd);
        int fenceCount = 0;
        int lastFenceRel = -1;
        int idx = 0;
        while ((idx = slice.indexOf("```", idx)) >= 0) {
            fenceCount++;
            lastFenceRel = idx;
            idx += 3;
        }
        if ((fenceCount & 1) == 1 && lastFenceRel >= 0) {
            int fenceAbs = start + lastFenceRel;
            if (fenceAbs > minBoundary) {
                return fenceAbs;
            }
            int closingRel = text.indexOf("```", targetEnd);
            if (closingRel > targetEnd && closingRel + 3 - start <= (int) (limit * 1.35)) {
                int afterFence = text.indexOf('\n', closingRel + 3);
                return afterFence > 0 ? afterFence + 1 : Math.min(text.length(), closingRel + 3);
            }
        }
        // 2. Prefer paragraph break (\n\n)
        int para = text.lastIndexOf("\n\n", targetEnd);
        if (para >= minBoundary) {
            return para + 2;
        }
        // 3. Avoid cutting inside a Markdown table line (starts with '|'): back up to previous non-table line if possible
        int lineStart = text.lastIndexOf('\n', Math.max(start, targetEnd - 1));
        if (lineStart >= minBoundary) {
            String trailingLine = text.substring(lineStart + 1, targetEnd).stripLeading();
            if (trailingLine.startsWith("|")) {
                int tableTop = lineStart;
                while (tableTop > minBoundary) {
                    int prevNl = text.lastIndexOf('\n', tableTop - 1);
                    String prevLine = prevNl >= start ? text.substring(prevNl + 1, tableTop).stripLeading() : "";
                    if (!prevLine.startsWith("|")) break;
                    tableTop = prevNl;
                }
                if (tableTop >= minBoundary) return tableTop;
            }
        }
        // 4. Prefer sentence boundary (. / ! / ? followed by whitespace)
        for (int i = targetEnd - 1; i >= minBoundary; i--) {
            char c = text.charAt(i);
            if ((c == '.' || c == '!' || c == '?') && i + 1 < text.length() && Character.isWhitespace(text.charAt(i + 1))) {
                // Avoid splitting inside decimal/version numbers like 3.5 or 25.0
                if (c == '.' && i > start && Character.isDigit(text.charAt(i - 1)) && i + 1 < text.length() && Character.isDigit(text.charAt(i + 1))) {
                    continue;
                }
                return i + 1;
            }
        }
        // 5. Fallback to newline, then space
        int nl = text.lastIndexOf('\n', targetEnd);
        if (nl >= minBoundary) return nl;
        int sp = text.lastIndexOf(' ', targetEnd);
        if (sp >= minBoundary) return sp;
        return targetEnd;
    }
    private static final Set<String> STOP=Set.of("và","là","của","có","cho","với","trong","những","các","một","này","đó","thì","ở","được","tôi","hãy","về","the","a","an","is","of","to","and","thế","nào","gì","không","bạn");
    private static final Set<String> FOLDED_STOP=STOP.stream().map(DocumentChunker::fold).collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final Set<String> QUESTION_WORDS=Set.of("giai","thich","khai","niem","thuat","ngu","dinh","nghia","trinh","bay","concept","explain","define","definition","terms");
    private static final Set<String> TRANSLATION_META_WORDS=Set.of("dich","sang","bang","tieng","viet","anh","translate","vietnamese","english","tra","loi","tom","tat","noi","dung","tai","lieu");

    private static final Map<String, String> TOPIC_PARAPHRASES = Map.of(
            "ham tu goi lai", "de quy",
            "ham tu goi chinh no", "de quy",
            "ham goi chinh no", "de quy",
            "function calling itself", "recursion",
            "kiem tra danh tinh", "xac thuc",
            "cap quyen truy cap", "phan quyen",
            "nhieu cach trien khai cung mot giao dien", "da hinh");

    private static final Map<String, List<String>> BILINGUAL_CONCEPT_MAP = Map.ofEntries(
            Map.entry("mat khau", List.of("password", "passwords", "passphrase", "credential")),
            Map.entry("password", List.of("mat", "khau", "passwords")),
            Map.entry("passwords", List.of("mat", "khau", "password")),
            Map.entry("quet", List.of("scan", "scanning", "scanner")),
            Map.entry("scanning", List.of("quet", "do", "tim", "scan")),
            Map.entry("scan", List.of("quet", "scanning")),
            Map.entry("khong day", List.of("wireless", "wifi", "wlan", "wpa", "wpa2")),
            Map.entry("wifi", List.of("wireless", "wpa", "wpa2", "khong", "day")),
            Map.entry("wireless", List.of("khong", "day", "wifi", "wpa", "wpa2")),
            Map.entry("wpa", List.of("wpa2", "wireless", "password", "passwords", "mat", "khau")),
            Map.entry("wpa2", List.of("wpa", "wireless", "password", "passwords", "mat", "khau")),
            Map.entry("sap xep", List.of("sort", "sorting", "quicksort", "mergesort", "heapsort", "bubblesort")),
            Map.entry("sort", List.of("sap", "xep", "sorting")),
            Map.entry("sorting", List.of("sap", "xep", "sort")),
            Map.entry("tim kiem", List.of("search", "searching", "binary")),
            Map.entry("thuat toan", List.of("algorithm", "algorithms")),
            Map.entry("algorithm", List.of("thuat", "toan", "algorithms")),
            Map.entry("cau truc du lieu", List.of("data", "structure", "structures")),
            Map.entry("cay nhi phan", List.of("binary", "tree", "bst")),
            Map.entry("do thi", List.of("graph", "graphs")),
            Map.entry("mang may tinh", List.of("computer", "network", "networking", "tcp", "ip")),
            Map.entry("bao mat", List.of("security", "secure", "cybersecurity", "attack", "vulnerability")),
            Map.entry("an toan", List.of("security", "secure", "safety")),
            Map.entry("security", List.of("bao", "mat", "an", "toan")),
            Map.entry("ma hoa", List.of("encryption", "decrypt", "cryptography", "cipher")),
            Map.entry("xac thuc", List.of("authentication", "auth", "login")),
            Map.entry("phan quyen", List.of("authorization", "access", "permission", "rbac")),
            Map.entry("co so du lieu", List.of("database", "databases", "sql", "relational")),
            Map.entry("database", List.of("co", "so", "du", "lieu", "sql")),
            Map.entry("tri tue nhan tao", List.of("artificial", "intelligence")),
            Map.entry("hoc may", List.of("machine", "learning", "ml")),
            Map.entry("machine learning", List.of("hoc", "may")),
            Map.entry("hoc sau", List.of("deep", "learning", "neural", "network")),
            Map.entry("deep learning", List.of("hoc", "sau", "neural")),
            Map.entry("mang no ron", List.of("neural", "network", "cnn", "rnn", "transformer")),
            Map.entry("lap trinh", List.of("programming", "code", "coding", "developer")),
            Map.entry("programming", List.of("lap", "trinh")),
            Map.entry("huong doi tuong", List.of("object", "oriented", "oop", "class", "polymorphism", "inheritance")),
            Map.entry("kien truc", List.of("architecture", "design", "pattern", "patterns")),
            Map.entry("architecture", List.of("kien", "truc")),
            Map.entry("he dieu hanh", List.of("operating", "system", "os", "process", "thread", "memory")),
            Map.entry("kiem thu", List.of("test", "testing", "unit", "junit")),
            Map.entry("phan mem", List.of("software", "application", "engineering")),
            Map.entry("phan tan", List.of("distributed", "microservice", "microservices", "cluster")),
            Map.entry("dien toan dam may", List.of("cloud", "computing", "docker", "kubernetes"))
    );

    public static Set<String> topicTerms(String question) {
        var rawTerms=new LinkedHashSet<>(terms(question));
        rawTerms.removeAll(QUESTION_WORDS);
        var stripped=new LinkedHashSet<>(rawTerms);
        stripped.removeAll(TRANSLATION_META_WORDS);
        return stripped.isEmpty() ? rawTerms : stripped;
    }

    static String canonicalTopicQuery(String question) {
        if (question == null || question.isBlank()) return question;
        String preNormalized = new com.hieu.edurepo.assistant.service.QueryNormalizationService().normalize(question).normalizedQuery();
        String normalized = " " + NON_ALNUM.matcher(fold(preNormalized.toLowerCase(Locale.ROOT)))
                .replaceAll(" ").strip() + " ";
        String canonical = normalized;
        for (var entry : TOPIC_PARAPHRASES.entrySet()) {
            canonical = canonical.replace(" " + entry.getKey() + " ", " " + entry.getValue() + " ");
        }
        return canonical.equals(normalized) ? preNormalized : canonical.strip();
    }

    /**
     * Mở rộng song ngữ Việt <-> Anh cho các từ khóa chủ đề của câu hỏi.
     * Luôn giữ nguyên 100% các từ khóa gốc để không ảnh hưởng câu hỏi cùng ngôn ngữ,
     * đồng thời bổ sung thuật ngữ tương đương để câu hỏi tiếng Việt tìm được tài liệu tiếng Anh (và ngược lại).
     */
    public static Set<String> expandBilingualTopicTerms(String question) {
        var base = new LinkedHashSet<>(topicTerms(question));
        if (question == null || question.isBlank()) {
            return base;
        }
        String foldedQuestion = NON_ALNUM.matcher(
                fold(Normalizer.normalize(question, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)))
                .replaceAll(" ")
                .trim();
        for (var entry : BILINGUAL_CONCEPT_MAP.entrySet()) {
            String key = entry.getKey();
            if (foldedQuestion.contains(key) || base.contains(key)) {
                base.addAll(entry.getValue());
            }
        }
        return base;
    }
    public static Set<String> terms(String text) {
        var terms=new LinkedHashSet<String>();
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFC);
        // CJK text need not contain spaces. Keep bounded bigrams for literal matches.
        var runs=CJK_RUNS.matcher(normalized);
        while(runs.find()) {
            int[] points=runs.group().codePoints().toArray();
            for(int i=0;i+1<points.length;i++) terms.add(new String(points,i,2));
        }
        // Preserve exact special technical tokens (C++, C#, .NET, @Annotations) that NON_ALNUM strips.
        var special = TECH_SPECIAL_TOKENS.matcher(normalized);
        while (special.find()) {
            String tok = fold(special.group().toLowerCase(Locale.ROOT)).strip();
            if (tok.equals("c++")) { terms.add("c++"); terms.add("cpp"); }
            else if (tok.equals("c#")) { terms.add("c#"); terms.add("csharp"); }
            else if (tok.equals(".net")) { terms.add(".net"); terms.add("dotnet"); }
            else if (tok.startsWith("@") && tok.length() >= 3 && tok.length() <= 64) {
                terms.add(tok);
                terms.add(tok.substring(1));
            }
        }
        for(String term:NON_ALNUM.split(normalized.toLowerCase(Locale.ROOT))) {
            String folded=fold(term);
            if(folded.length()<=1 || folded.length()>64 || FOLDED_STOP.contains(folded)) continue;
            // Chỉ lưu canonical folded form. MySQL mặc định thường dùng collation
            // accent-insensitive nên lưu đồng thời "hướng" và "huong" sẽ đụng PK.
            terms.add(folded);
        }
        return terms;
    }
    public static Set<String> indexTerms(String text) {
        var base = terms(text);
        var result=new LinkedHashSet<String>(base);
        for(String term:base) {
            if(term.length()<5) continue;
            for(int size=3;size<=Math.min(8,term.length()-1);size++) result.add("~"+term.substring(0,size));
        }
        return result;
    }
    public static Set<String> queryTerms(String text) {
        var base = terms(text);
        var result=new LinkedHashSet<String>(base);
        for(String term:base) if(term.length()>=5) result.add("~"+term.substring(0,Math.min(8,term.length())));
        return result;
    }
    private static String fold(String value) {
        return DIACRITICS.matcher(Normalizer.normalize(value.replace('đ','d'),Normalizer.Form.NFD)).replaceAll("");
    }
    private static int lineBreaks(String value,int start,int end) {
        int count=0;for(int i=start;i<end;i++) if(value.charAt(i)=='\n') count++;return count;
    }
    static List<HighlightBox> extractHighlightBoxes(DocumentTextExtractor.Block block, int localStart, int localEnd) {
        if (block == null || block.page() == null || block.pageWidth() == null || block.pageHeight() == null
                || block.pageWidth() <= 0 || block.pageHeight() <= 0
                || block.spans() == null || block.spans().isEmpty()) {
            return List.of();
        }
        int page = block.page();
        double pageW = block.pageWidth();
        double pageH = block.pageHeight();
        int blockIdx = block.blockIndex() != null ? block.blockIndex() : 0;

        var clipped = new ArrayList<HighlightBox>();
        for (DocumentTextExtractor.TextSpan span : block.spans()) {
            if (span.end() <= localStart || span.start() >= localEnd) continue;
            int spanLen = Math.max(1, span.end() - span.start());
            int overlapStart = Math.max(localStart, span.start());
            int overlapEnd = Math.min(localEnd, span.end());
            if (overlapEnd <= overlapStart) continue;

            double x = span.x();
            double w = span.width();
            if (overlapStart > span.start() || overlapEnd < span.end()) {
                double leftRatio = (double) (overlapStart - span.start()) / spanLen;
                double widthRatio = (double) (overlapEnd - overlapStart) / spanLen;
                x = span.x() + span.width() * leftRatio;
                w = Math.max(0.5, span.width() * widthRatio);
            }
            double y = Math.max(0.0, Math.min(pageH - 1.0, span.y()));
            double h = Math.max(1.0, Math.min(pageH - y, span.height()));
            double clampedX = Math.max(0.0, Math.min(pageW - 0.5, x));
            double clampedW = Math.max(0.5, Math.min(pageW - clampedX, w));
            clipped.add(new HighlightBox(page, round2(clampedX), round2(y), round2(clampedW), round2(h),
                    round2(pageW), round2(pageH), blockIdx, span.lineIndex()));
        }
        if (clipped.isEmpty()) return List.of();

        clipped.sort(Comparator.comparingInt(HighlightBox::lineIndex).thenComparingDouble(HighlightBox::x));
        var merged = new ArrayList<HighlightBox>();
        HighlightBox cur = clipped.getFirst();
        for (int i = 1; i < clipped.size(); i++) {
            HighlightBox next = clipped.get(i);
            double curRight = cur.x() + cur.width();
            double maxGap = Math.max(24.0, cur.height() * 2.5);
            boolean sameLine = next.lineIndex() == cur.lineIndex();
            boolean verticallyAligned = Math.abs(next.y() - cur.y()) <= Math.max(4.0, cur.height() * 0.6);
            if (sameLine && verticallyAligned && next.x() - curRight <= maxGap) {
                double minX = Math.min(cur.x(), next.x());
                double minY = Math.min(cur.y(), next.y());
                double maxX = Math.max(curRight, next.x() + next.width());
                double maxY = Math.max(cur.y() + cur.height(), next.y() + next.height());
                cur = new HighlightBox(page, round2(minX), round2(minY),
                        round2(Math.max(0.5, maxX - minX)), round2(Math.max(1.0, maxY - minY)),
                        round2(pageW), round2(pageH), blockIdx, cur.lineIndex());
            } else {
                merged.add(cur);
                cur = next;
            }
        }
        merged.add(cur);
        return List.copyOf(merged);
    }

    public static String serializeBoxes(List<HighlightBox> boxes) {
        if (boxes == null || boxes.isEmpty()) return null;
        var sb = new StringBuilder(boxes.size() * 96);
        sb.append('[');
        for (int i = 0; i < boxes.size(); i++) {
            if (i > 0) sb.append(',');
            HighlightBox b = boxes.get(i);
            sb.append(String.format(Locale.ROOT,
                    "{\"page\":%d,\"x\":%.2f,\"y\":%.2f,\"width\":%.2f,\"height\":%.2f,\"pageWidth\":%.2f,\"pageHeight\":%.2f,\"blockIndex\":%d,\"lineIndex\":%d}",
                    b.page(), b.x(), b.y(), b.width(), b.height(), b.pageWidth(), b.pageHeight(), b.blockIndex(), b.lineIndex()));
        }
        sb.append(']');
        return sb.toString();
    }

    public static List<HighlightBox> parseBoxes(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            var root = BOX_MAPPER.readTree(json);
            if (!root.isArray() || root.isEmpty()) return List.of();
            var result = new ArrayList<HighlightBox>(root.size());
            for (var node : root) {
                if (!node.isObject()) return List.of();
                int page = node.path("page").asInt(-1);
                double x = node.path("x").asDouble(Double.NaN);
                double y = node.path("y").asDouble(Double.NaN);
                double width = node.path("width").asDouble(Double.NaN);
                double height = node.path("height").asDouble(Double.NaN);
                double pageWidth = node.path("pageWidth").asDouble(Double.NaN);
                double pageHeight = node.path("pageHeight").asDouble(Double.NaN);
                int blockIndex = node.path("blockIndex").asInt(-1);
                int lineIndex = node.path("lineIndex").asInt(-1);
                if (page < 1 || blockIndex < 0 || lineIndex < 0
                        || !Double.isFinite(x) || !Double.isFinite(y)
                        || !Double.isFinite(width) || !Double.isFinite(height)
                        || !Double.isFinite(pageWidth) || !Double.isFinite(pageHeight)
                        || pageWidth <= 0 || pageHeight <= 0
                        || x < 0 || y < 0 || width <= 0 || height <= 0
                        || x + width > pageWidth + 1.5 || y + height > pageHeight + 1.5) {
                    return List.of();
                }
                result.add(new HighlightBox(page, x, y, width, height, pageWidth, pageHeight, blockIndex, lineIndex));
            }
            return List.copyOf(result);
        } catch (Exception e) {
            return List.of();
        }
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    public static String hash(String value) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
