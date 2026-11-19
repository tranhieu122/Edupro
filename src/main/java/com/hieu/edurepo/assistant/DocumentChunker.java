package com.hieu.edurepo.assistant;

import java.text.Normalizer;
import java.util.*;
import org.springframework.stereotype.Component;
import static com.hieu.edurepo.assistant.AssistantData.*;

/**
 * Chia block văn bản thành chunk giới hạn ký tự.
 * Giữ số trang/section, ưu tiên cắt ở xuống dòng hoặc khoảng trắng.
 * Sinh cả token có dấu, không dấu và prefix để lexical retrieval chịu lỗi tốt hơn.
 */
@Component
public class DocumentChunker {
    private final AssistantProperties properties;
    public DocumentChunker(AssistantProperties properties) {this.properties=properties;}
    public List<Chunk> chunks(String indexId,DocumentTextExtractor.Extracted extracted) {
        int limit=Math.max(200,properties.getChunkChars());
        int overlap=Math.max(0,Math.min(properties.getOverlapChars(),limit/3));
        var result=new ArrayList<Chunk>();
        for(var block:extracted.blocks()) {
            String text=block.text();
            for(int start=0;start<text.length();) {
                int end=Math.min(text.length(),start+limit);
                if(end<text.length()) {
                    int boundary=text.lastIndexOf('\n',end);
                    if(boundary<start+limit/2) boundary=text.lastIndexOf(' ',end);
                    if(boundary>start+limit/2) end=boundary;
                    if(end>start && Character.isHighSurrogate(text.charAt(end-1))) end--;
                }
                String part=text.substring(start,end).strip();
                if(!part.isEmpty()) result.add(new Chunk(UUID.randomUUID().toString(),indexId,result.size(),block.page(),block.section(),part));
                if(end==text.length()) break;
                start=Math.max(start+1,end-overlap);
                if(Character.isLowSurrogate(text.charAt(start))) start++;
            }
        }
        return result;
    }
    private static final Set<String> STOP=Set.of("và","là","của","có","cho","với","trong","những","các","một","này","đó","thì","ở","được","tôi","hãy","về","the","a","an","is","of","to","and","thế","nào","gì","không","bạn");
    private static final Set<String> FOLDED_STOP=STOP.stream().map(DocumentChunker::fold).collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final Set<String> QUESTION_WORDS=Set.of("giai","thich","khai","niem","thuat","ngu","dinh","nghia","trinh","bay","concept","explain","define","definition","terms");
    public static Set<String> topicTerms(String question) {
        var result=new LinkedHashSet<>(terms(question));
        result.removeAll(QUESTION_WORDS);
        return result;
    }
    public static Set<String> terms(String text) {
        var terms=new LinkedHashSet<String>();
        // CJK text need not contain spaces. Keep bounded bigrams for literal matches.
        var runs=java.util.regex.Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]+")
            .matcher(Normalizer.normalize(text,Normalizer.Form.NFC));
        while(runs.find()) {
            int[] points=runs.group().codePoints().toArray();
            for(int i=0;i+1<points.length;i++) terms.add(new String(points,i,2));
        }
        for(String term:Normalizer.normalize(text,Normalizer.Form.NFC).toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            String folded=fold(term);
            if(folded.length()<=1 || folded.length()>64 || FOLDED_STOP.contains(folded)) continue;
            // Chỉ lưu canonical folded form. MySQL mặc định thường dùng collation
            // accent-insensitive nên lưu đồng thời "hướng" và "huong" sẽ đụng PK.
            terms.add(folded);
        }
        return terms;
    }
    public static Set<String> indexTerms(String text) {
        var result=new LinkedHashSet<String>(terms(text));
        for(String term:terms(text)) {
            if(term.length()<5) continue;
            for(int size=3;size<=Math.min(8,term.length()-1);size++) result.add("~"+term.substring(0,size));
        }
        return result;
    }
    public static Set<String> queryTerms(String text) {
        var result=new LinkedHashSet<String>(terms(text));
        for(String term:terms(text)) if(term.length()>=5) result.add("~"+term.substring(0,Math.min(8,term.length())));
        return result;
    }
    private static String fold(String value) {
        return Normalizer.normalize(value.replace('đ','d'),Normalizer.Form.NFD).replaceAll("\\p{M}+","");
    }
}
