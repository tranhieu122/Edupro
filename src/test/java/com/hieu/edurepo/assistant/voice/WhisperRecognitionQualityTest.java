package com.hieu.edurepo.assistant.voice;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class WhisperRecognitionQualityTest {
    final ObjectMapper json=new ObjectMapper();
    @Test void weakOrNonSpeechResultsCannotBeAutoSubmitted() {
        for(String sample:new String[]{
            "{\"text\":\"Quạp bè vá. Náen ziný vá.\",\"segments\":[{\"avg_logprob\":-1.8,\"no_speech_prob\":0.1}]}",
            "{\"text\":\"random\",\"segments\":[{\"avg_logprob\":-0.2,\"no_speech_prob\":0.9}]}",
            "{\"text\":\"unknown quality\"}",
            "{\"text\":\"foreign language\",\"language\":\"english\",\"segments\":[{\"avg_logprob\":-0.1}]}"}) {
            assertFalse(WhisperLocalService.parseTranscription(json.readTree(sample),"vi").reliable());
        }
    }
    @Test void keepsTheFullRecognizedVietnameseSentenceWithoutGuessingCorrections() {
        String text="Hiện tại tôi là sinh viên năm 4, hãy soạn cho tôi một khóa học về AI Engineer.";
        var input=json.createObjectNode();input.put("text",text);input.put("language","vietnamese");
        input.putArray("segments").addObject().put("avg_logprob",-0.3).put("no_speech_prob",0.02);
        var result=WhisperLocalService.parseTranscription(input,"vi");
        assertTrue(result.reliable());assertEquals(text,result.text());
    }
    @Test void reusesTheHealthyServerAndPinsVietnameseWithConfidenceMetadata() throws Exception {
        var captured=new AtomicReference<String>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/health",exchange->{exchange.sendResponseHeaders(200,0);exchange.close();});
        server.createContext("/inference",exchange->{
            captured.set(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
            byte[] result="{\"text\":\"Tôi muốn học AI Engineer\",\"language\":\"vietnamese\",\"segments\":[{\"avg_logprob\":-0.2,\"no_speech_prob\":0.01}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,result.length);exchange.getResponseBody().write(result);exchange.close();
        });
        server.start();
        var props=new VoiceProperties();props.setWhisperPort(server.getAddress().getPort());
        var service=new WhisperLocalService(props,json);
        try {
            byte[] audio=new byte[16000];
            for(int i=0;i<audio.length/2;i++){short sample=(short)(Math.sin(i*0.1)*3000);audio[i*2]=(byte)sample;audio[i*2+1]=(byte)(sample>>8);}
            var result=service.transcribeDetailed(audio,16000,"vi-VN");
            assertTrue(result.reliable());assertTrue(service.isServerWarm());
            assertNull(org.springframework.test.util.ReflectionTestUtils.getField(service,"serverProcess"),"A healthy existing server must not be launched again");
            assertTrue(captured.get().contains("name=\"language\"\r\n\r\nvi\r\n"));
            assertTrue(captured.get().contains("verbose_json"));assertTrue(captured.get().contains("name=\"temperature_inc\"\r\n\r\n0.0"));
            assertTrue(captured.get().contains("name=\"beam_size\"\r\n\r\n1"));
            assertTrue(captured.get().contains("name=\"best_of\"\r\n\r\n1"));
            assertTrue(captured.get().contains("name=\"audio_ctx\"\r\n\r\n768"));
            assertTrue(captured.get().contains("Tìm video học máy bằng tiếng Anh."));
            byte[] longAudio = new byte[16000 * 2 * 13];
            for (int i = 0; i < longAudio.length; i++) longAudio[i] = audio[i % audio.length];
            service.transcribeDetailed(longAudio,16000,"vi-VN");
            assertTrue(captured.get().contains("name=\"audio_ctx\"\r\n\r\n0"),
                    "Long turns must keep the full encoder window");
        } finally {service.stopServer();server.stop(0);}
    }
}
