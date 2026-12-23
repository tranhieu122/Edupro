package com.hieu.edurepo.assistant.voice;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Deterministic Vietnamese + Academic/IT Voice Transcript Post-Processor (Voice 3.0).
 *
 * <p>Cleans Whisper/Vosk/WebSpeech artifacts without persisting or logging transcripts:
 * <ul>
 *   <li>Strips known Whisper silence hallucinations (YouTube/subtitle boilerplate).</li>
 *   <li>Normalizes Vietnamese phonetic STT mishearings for EduRepo &amp; CS/IT terms.</li>
 *   <li>Collapses accidental word stutters and normalizes whitespace.</li>
 * </ul>
 */
@Component
public class VoiceTranscriptPostProcessor {

    private record Rule(Pattern pattern, String replacement) {}

    private static final Pattern BRACKETED_ARTIFACT = Pattern.compile("(?iu)\\[(?:blank_audio|silence|music|noise|inaudible|âm nhạc|im lặng|tiếng ồn)\\]|\\((?:music|silence|noise|âm nhạc|im lặng|tiếng ồn)\\)");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern STUTTER_WORD = Pattern.compile("(?iuU)\\b([\\p{L}]{2,16})(?:\\s+\\1){1,2}\\b");

    private static final List<Pattern> HALLUCINATION_PHRASES = List.of(
            Pattern.compile("(?iuU)^\\s*(?:cảm ơn(?: các bạn)? đã (?:xem|theo dõi|lắng nghe)[^.!?]*[.!?]?\\s*)+$"),
            Pattern.compile("(?iuU)^\\s*(?:hãy (?:like|đăng ký kênh|subscribe)(?: (?:và|để) (?:đăng ký kênh|ủng hộ kênh))?[.!?]?\\s*)+$"),
            Pattern.compile("(?iuU)^\\s*(?:thank you for watching|thanks for watching|subtitles by|amara\\.org)[^.!?]*[.!?]?\\s*$")
    );

    private static final List<Rule> DOMAIN_RULES = List.of(
            // Whisper can hear a spoken "bằng tiếng Anh" as "đi/về tiếng Anh".
            // Repair it only inside a video search phrase so genuine English-learning topics stay intact.
            new Rule(Pattern.compile("(?iuU)(\\bvideo\\b[^.!?]{0,100}\\bhọc)\\s+mày(?=\\s+(?:về|bằng|đi)\\s+tiếng\\s+anh(?:\\s+(?:ý|ấy|đấy)\\b)?)"), "$1 máy"),
            new Rule(Pattern.compile("(?iuU)(\\bvideo\\b[^.!?]{0,100}\\bhọc\\s+máy)\\s+(?:về|đi)\\s+tiếng\\s+anh(?:\\s+(?:ý|ấy|đấy)\\b)?"), "$1 bằng tiếng Anh"),
            new Rule(Pattern.compile("(?iuU)\\b(?:chát|chat)\\s*(?:mốt|bốt|bot|bót)\\s*(?:học\\s*liệu)?\\b"), "Chatbot học liệu"),
            new Rule(Pattern.compile("(?iuU)\\b(?:ê\\s*đu\\s*ri\\s*pô|e\\s*du\\s*ri\\s*pô|edu\\s*pro|edu\\s*repo)\\b"), "EduRepo"),
            new Rule(Pattern.compile("(?iuU)\\b(?:rốt\\s*máp|road\\s*map)\\s*(?:chấm|\\.)\\s*(?:sh|s\\s*h|ét\\s*hát)\\b"), "roadmap.sh"),
            new Rule(Pattern.compile("(?iuU)\\b(?:bách|bắc|back)\\s*(?:en|end|èn)\\b"), "Backend"),
            new Rule(Pattern.compile("(?iuU)\\b(?:phơ\\s*rân|front)\\s*(?:en|end|èn)\\b"), "Frontend"),
            new Rule(Pattern.compile("(?iuU)\\b(?:phun|full)\\s*(?:xờ\\s*tắc|sờ\\s*tắc|stack)\\b"), "Fullstack"),
            new Rule(Pattern.compile("(?iuU)\\b(?:xờ\\s*pring|sờ\\s*pring|spring)\\s*(?:bút|boot)\\b"), "Spring Boot"),
            new Rule(Pattern.compile("(?iuU)\\b(?:ai|a\\s*i)\\s*(?:en\\s*gi\\s*nơ|en\\s*di\\s*nơ|engenner|enginner|engineer)\\b"), "AI Engineer"),
            new Rule(Pattern.compile("(?iuU)\\b(?:mắc\\s*xin|machine)\\s*(?:lơn\\s*ning|learning)\\b"), "Machine Learning"),
            new Rule(Pattern.compile("(?iuU)\\b(?:mai|my)\\s*(?:ét\\s*quy\\s*eo|s\\s*q\\s*l|sql)\\b"), "MySQL"),
            new Rule(Pattern.compile("(?iuU)\\b(?:pốt\\s*gờ\\s*rét|postgres(?:ql)?)\\b"), "PostgreSQL"),
            new Rule(Pattern.compile("(?iuU)\\b(?:rét|rest)\\s*(?:a\\s*p\\s*i|api)\\b"), "REST API"),
            new Rule(Pattern.compile("(?iuU)\\b(?:đốc\\s*cơ|docker)\\b"), "Docker"),
            new Rule(Pattern.compile("(?iuU)\\b(?:gi\\s*u\\s*nít|j\\s*unit)\\b"), "JUnit"),
            new Rule(Pattern.compile("(?iuU)\\b(?:ô\\s*ô\\s*pê|o\\s*o\\s*p)\\b"), "OOP"),
            new Rule(Pattern.compile("(?iuU)\\b(?:si|xi)\\s*ét\\s*(?:năm|50)\\b"), "CS50"),
            new Rule(Pattern.compile("(?iuU)\\b(?:co|cô)\\s*(?:sera|sê\\s*ra)\\b"), "Coursera"),
            new Rule(Pattern.compile("(?iuU)\\b(?:pai|pây)\\s*toóc\\b"), "PyTorch"),
            new Rule(Pattern.compile("(?iuU)\\b(?:diu|du|yêu|dút|dúp|diệu)\\s*(?:túp|túc|tu|tub)\\b"), "YouTube"),
            new Rule(Pattern.compile("(?iuU)\\byou\\s*tu(?:be)?\\b"), "YouTube")
    );

    public String normalize(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String cleaned = BRACKETED_ARTIFACT.matcher(java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFC)).replaceAll(" ");
        cleaned = MULTI_SPACE.matcher(cleaned).replaceAll(" ").trim();
        if (cleaned.isEmpty()) return "";

        for (Pattern hallucination : HALLUCINATION_PHRASES) {
            if (hallucination.matcher(cleaned).matches()) {
                return "";
            }
        }

        for (Rule rule : DOMAIN_RULES) {
            cleaned = rule.pattern().matcher(cleaned).replaceAll(rule.replacement());
        }

        cleaned = STUTTER_WORD.matcher(cleaned).replaceAll("$1");
        cleaned = MULTI_SPACE.matcher(cleaned).replaceAll(" ").trim();
        return cleaned;
    }
}
