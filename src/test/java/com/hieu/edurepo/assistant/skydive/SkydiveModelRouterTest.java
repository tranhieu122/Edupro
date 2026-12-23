package com.hieu.edurepo.assistant.skydive;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.*;
import java.nio.file.Path;
import java.math.BigDecimal;
import java.net.http.HttpTimeoutException;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class SkydiveModelRouterTest {
    @TempDir Path temp;
    final ObjectMapper json=new ObjectMapper();
    final AssistantProperties providers=new AssistantProperties();
    final SkydiveFallbackProperties config=new SkydiveFallbackProperties();
    final MutableClock clock=new MutableClock();
    SkydiveModelRouter router(SkydiveModelRouter.Transport transport) {
        providers.setChatProvider("auto"); providers.setGeminiApiKey("mock-gemini"); providers.setOpenAiApiKey("mock-document-search");
        config.setOpenAiApiKey("mock-openai");
        providers.setGeminiModel("gemini-3.5-flash"); providers.setOpenAiModel("gpt-5-nano");
        config.budgetFile=temp.resolve("budget.json");
        return new SkydiveModelRouter(providers,config,json,clock,transport,ms -> {});
    }
    JsonNode input() { return json.readTree("{\"messages\":[{\"role\":\"user\",\"content\":\"session-7: document-42\"}],\"tools\":[{\"type\":\"function\",\"function\":{\"name\":\"browser_click\"}}]}"); }
    static SkydiveModelRouter.Reply reply(int status) { return new SkydiveModelRouter.Reply(status,Map.of(),"{}"); }
    static SkydiveModelRouter.Reply success() { return new SkydiveModelRouter.Reply(200,Map.of(),"{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"done\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2}}"); }
    @Test void geminiSuccessDoesNotSpendOrCallOpenAi() {
        AtomicInteger calls=new AtomicInteger();
        var router=router((u,k,b)-> { calls.incrementAndGet(); assertEquals("mock-gemini",k); return success(); });
        assertEquals("done",router.complete(input()).path("choices").path(0).path("message").path("content").asString());
        assertEquals(1,calls.get()); assertFalse(java.nio.file.Files.exists(config.budgetFile));
    }
    @Test void quotaFallsBackWithIdenticalContextAndCappedOutput() {
        List<JsonNode> bodies=new ArrayList<>();
        var router=router((u,k,b)-> { bodies.add(json.readTree(b)); return k.equals("mock-gemini") ? reply(429):success(); });
        router.complete(input());
        assertEquals(2,bodies.size());
        assertEquals(bodies.getFirst().path("messages"),bodies.getLast().path("messages"));
        assertEquals(bodies.getFirst().path("tools"),bodies.getLast().path("tools"));
        assertEquals("gpt-5-nano",bodies.getLast().path("model").asString());
        assertEquals(config.maxOutput,bodies.getLast().path("max_completion_tokens").asInt());
        assertFalse(bodies.getLast().path("stream").asBoolean());
    }
    @Test void boundedRetriesFor503AndTimeoutThenFallback() {
        for(boolean timeout:List.of(false,true)) {
            AtomicInteger gemini=new AtomicInteger(),openai=new AtomicInteger();
            var router=router((u,k,b)-> { if(k.equals("mock-gemini")) { gemini.incrementAndGet(); if(timeout)throw new HttpTimeoutException("mock"); return reply(503); } openai.incrementAndGet(); return success(); });
            router.complete(input()); assertEquals(2,gemini.get()); assertEquals(1,openai.get());
        }
    }
    @Test void cooldownBypassesGeminiAndRealProbeRestoresIt() {
        AtomicInteger gemini=new AtomicInteger(),openai=new AtomicInteger();
        var router=router((u,k,b)-> k.equals("mock-gemini") ? gemini.incrementAndGet()==1 ? reply(429):success() : openai.incrementAndGet()>0 ? success():success());
        router.complete(input()); router.complete(input());
        assertEquals(1,gemini.get()); assertEquals(2,openai.get());
        clock.advance(61000); router.complete(input()); router.complete(input());
        assertEquals(3,gemini.get()); assertEquals(2,openai.get());
    }
    @Test void onlyOneHalfOpenProbeWithConcurrentTraffic() throws Exception {
        AtomicInteger gemini=new AtomicInteger(); var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
        var router=router((u,k,b)-> { if(!k.equals("mock-gemini"))return success(); if(gemini.incrementAndGet()==1)return reply(429); entered.countDown(); release.await(); return success(); });
        router.complete(input()); clock.advance(61000);
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var probe=executor.submit(()->router.complete(input()));
            try { assertTrue(entered.await(5,TimeUnit.SECONDS)); var other=executor.submit(()->router.complete(input())); other.get(5,TimeUnit.SECONDS); assertEquals(2,gemini.get()); }
            finally { release.countDown(); }
            probe.get(5,TimeUnit.SECONDS);
        }
    }
    @Test void honorsRetryAfterRetryDelayAndDailyQuotaMetadata() {
        for(var response:List.of(new SkydiveModelRouter.Reply(429,Map.of("Retry-After",List.of("120")),"{}"),
                new SkydiveModelRouter.Reply(429,Map.of(),"{\"error\":{\"details\":[{\"retryDelay\":\"180s\"}]}}"),
                new SkydiveModelRouter.Reply(429,Map.of(),"{\"error\":{\"details\":[{\"quotaId\":\"RequestsPerDay\"}]}}"))) {
            var router=router((u,k,b)->k.equals("mock-gemini")?response:success()); router.complete(input());
            assertTrue(router.retryAtMillis()>=clock.millis()+120000);
        }
    }
    @Test void noFallbackOnAuthConfigProgrammingOrSafetyErrors() {
        for(var response:List.of(reply(400),reply(401),reply(403),reply(404),new SkydiveModelRouter.Reply(200,Map.of(),"bad-json"),
                new SkydiveModelRouter.Reply(200,Map.of(),"{\"choices\":[{\"finish_reason\":\"content_filter\",\"message\":{\"refusal\":\"no\"}}]}"))) {
            AtomicInteger openai=new AtomicInteger();
            var router=router((u,k,b)-> { if(k.equals("mock-openai"))openai.incrementAndGet(); return response; });
            assertThrows(AssistantFailure.class,()->router.complete(input())); assertEquals(0,openai.get());
        }
    }
    @Test void missingGeminiKeyIsNotHiddenByFallback() {
        var router=router((u,k,b)->{ fail("No network expected"); return success(); }); providers.setGeminiApiKey("");
        assertEquals("MODEL_CONFIG",assertThrows(AssistantFailure.class,()->router.complete(input())).code);
    }
    @Test void normalizesGeminiToolArgumentsAndMissingCallId() {
        var router=router((u,k,b)->new SkydiveModelRouter.Reply(200,Map.of(),"{\"choices\":[{\"message\":{\"tool_calls\":[{\"function\":{\"name\":\"browser_snapshot\",\"arguments\":{}}}]}}]}"));
        var tool=router.complete(input()).path("choices").path(0).path("message").path("tool_calls").path(0);
        assertEquals("function",tool.path("type").asString());
        assertEquals("{}",tool.path("function").path("arguments").asString());
        assertFalse(tool.path("id").asString().isBlank());
    }
    @Test void retryAfterOn503DefersGeminiInsteadOfRetryingTooEarly() {
        AtomicInteger gemini=new AtomicInteger();
        var router=router((u,k,b)-> { if(k.equals("mock-gemini")){gemini.incrementAndGet();return new SkydiveModelRouter.Reply(503,Map.of("Retry-After",List.of("300")),"{}");}return success(); });
        router.complete(input());assertEquals(1,gemini.get());assertTrue(router.retryAtMillis()>=clock.millis()+300000);
    }
    @Test void lunaFallbackUsesNonReasoningToolCallingAndConfiguredModel() {
        var router=router((u,k,b)-> {
            if(k.equals("mock-gemini"))return reply(429);
            var payload=json.readTree(b);
            assertEquals("gpt-6-luna",payload.path("model").asString());
            assertEquals("none",payload.path("reasoning_effort").asString());
            assertTrue(payload.path("tools").isArray());
            return success();
        });
        providers.setOpenAiModel("gpt-6-luna");router.complete(input());
    }
    @Test void fallbackDisabledMissingKeyAndBudgetExhaustionBlockOpenAi() {
        for(int mode=0;mode<3;mode++) {
            AtomicInteger openai=new AtomicInteger();
            var router=router((u,k,b)-> { if(k.equals("mock-openai"))openai.incrementAndGet();return reply(429); });
            config.enabled=mode!=0; if(mode==1)config.setOpenAiApiKey(""); if(mode==2)config.dailyBudget=BigDecimal.ZERO;
            assertThrows(AssistantFailure.class,()->router.complete(input()));assertEquals(0,openai.get());
        }
    }
    @Test void bothProvidersFailWithoutLooping() {
        AtomicInteger calls=new AtomicInteger();var router=router((u,k,b)->{calls.incrementAndGet();return reply(429);});
        assertEquals("FALLBACK_QUOTA",assertThrows(AssistantFailure.class,()->router.complete(input())).code); assertEquals(2,calls.get());
    }
    @Test void skydiveUsesOnlyItsDedicatedKeyAndLeavesSearchKeyUntouched() {
        var router=router((u,k,b)-> {
            if(k.equals("mock-gemini"))return reply(429);
            assertEquals("mock-openai",k);
            assertNotEquals(providers.getOpenAiApiKey(),k);
            return success();
        });
        router.complete(input());
        assertEquals("mock-document-search",providers.getOpenAiApiKey());
    }
    @Test void missingSkydiveKeyNeverBorrowsTheDocumentSearchKey() {
        var router=router((u,k,b)-> { assertEquals("mock-gemini",k); return reply(429); });
        config.setOpenAiApiKey("");
        assertEquals("MODEL_CONFIG",assertThrows(AssistantFailure.class,()->router.complete(input())).code);
        assertFalse(providers.getOpenAiApiKey().isBlank());
    }
    @Test void budgetReservationsAreConcurrentSafeDurableAndFailClosed() throws Exception {
        config.budgetFile=temp.resolve("ledger.json");config.dailyBudget=new BigDecimal("0.000002");config.inputPrice=BigDecimal.ONE;config.outputPrice=BigDecimal.ONE;
        var budget=new SkydiveDailyBudget(config,json,clock); var accepted=new AtomicInteger();
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures=new ArrayList<>(); for(int i=0;i<20;i++)futures.add(executor.submit(()->{try{budget.reserve(1,1);accepted.incrementAndGet();}catch(AssistantFailure ignored){}}));
            for(var future:futures)future.get();
        }
        assertEquals(1,accepted.get());
        assertThrows(AssistantFailure.class,()->new SkydiveDailyBudget(config,json,clock).reserve(1,1));
        clock.advance(86400000); assertNotNull(budget.reserve(1,1));
    }
    static class MutableClock extends Clock {
        final AtomicLong now=new AtomicLong(Instant.parse("2026-12-23T10:00:00Z").toEpochMilli());
        void advance(long ms){now.addAndGet(ms);} public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return Clock.fixed(instant(),zone);} public Instant instant(){return Instant.ofEpochMilli(now.get());}
    }
}
