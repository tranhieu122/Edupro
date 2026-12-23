package com.hieu.edurepo.assistant.skydive;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.provider.LimitedBodySubscriber;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.*;
import tools.jackson.databind.node.ObjectNode;
import java.io.IOException;
import javax.net.ssl.SSLException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Routes one inference turn, never a browser task. No tool execution or stream replay here. */
@Service
public class SkydiveModelRouter {
    record Reply(int status, Map<String,List<String>> headers, String body) {}
    interface Transport { Reply send(URI endpoint, String key, String body) throws Exception; }
    interface Sleeper { void sleep(long millis) throws InterruptedException; }
    private final AssistantProperties providers; private final SkydiveFallbackProperties config;
    private final ObjectMapper json; private final Clock clock; private final Transport transport; private final Sleeper sleeper;
    private final SkydiveDailyBudget budget;
    private long retryAt; private boolean probing;
    @Autowired public SkydiveModelRouter(AssistantProperties providers, SkydiveFallbackProperties config, ObjectMapper json) {
        this(providers,config,json,Clock.systemUTC(),null,Thread::sleep);
    }
    SkydiveModelRouter(AssistantProperties providers, SkydiveFallbackProperties config, ObjectMapper json, Clock clock, Transport transport, Sleeper sleeper) {
        this.providers=providers; this.config=config; this.json=json; this.clock=clock; this.sleeper=sleeper;
        var http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        this.transport=transport!=null ? transport : (url,key,body) -> {
            var request=HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(Math.clamp(config.timeoutSeconds,1,45)))
                .header("Content-Type","application/json").header("Authorization","Bearer "+key)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response=http.send(request, info -> new LimitedBodySubscriber(524288));
            return new Reply(response.statusCode(),response.headers().map(),response.body());
        };
        budget=new SkydiveDailyBudget(config,json,clock);
    }
    public JsonNode complete(JsonNode input) {
        if(!input.isObject() || !input.path("messages").isArray()) throw failure(400,"MODEL_REQUEST","Yêu cầu model không hợp lệ.");
        if(json.writeValueAsString(input).length()>100000) throw failure(400,"MODEL_REQUEST","Ngữ cảnh vượt giới hạn Skydive.");
        // Skydive uses its dedicated OpenAI token by default; Gemini remains available
        // only when explicitly selected for the whole assistant.
        if(!"gemini".equalsIgnoreCase(providers.getChatProvider())) return openAi(input);
        String geminiKey=providers.getGeminiApiKey();
        if(geminiKey.isBlank() && !providers.getGeminiKeyPool().isEmpty()) geminiKey=providers.getGeminiKeyPool().getFirst();
        if(geminiKey.isBlank()) throw failure(503,"MODEL_CONFIG","Chưa cấu hình GEMINI_API_KEY.");
        boolean tryGemini, probeOwner;
        synchronized(this) {
            tryGemini=clock.millis()>=retryAt && !probing;
            probeOwner=tryGemini && retryAt>0;
            if(probeOwner) probing=true;
        }
        if(!tryGemini) return fallback(input);
        try {
            for(int attempt=0;attempt<Math.clamp(config.attempts,1,3);attempt++) {
                try {
                    var body=payload(input,providers.getGeminiModel());
                    Reply response=transport.send(endpoint(providers.getGeminiBaseUrl()),geminiKey,json.writeValueAsString(body));
                    if(response.status==200) {
                        JsonNode result=validate(response.body);
                        synchronized(this) { retryAt=0; }
                        record("gemini",providers.getGeminiModel(),result,java.math.BigDecimal.ZERO);
                        return result;
                    }
                    if(response.status!=429 && !Set.of(408,500,502,503,504).contains(response.status)) throw permanent(response.status);
                    long delay=retryDelay(response);
                    if(response.status==429 || attempt+1>=Math.clamp(config.attempts,1,3) || delay>2000) { block(delay); break; }
                    sleeper.sleep(Math.max(1,delay));
                } catch(SSLException e) { throw failure(502,"MODEL_TLS","Lỗi chứng chỉ/TLS của provider; không chuyển model.");
                } catch(IOException e) {
                    if(e.getCause() instanceof IllegalStateException) throw failure(502,"MODEL_RESPONSE","Phản hồi provider vượt giới hạn.");
                    if(attempt+1>=Math.clamp(config.attempts,1,3)) { block(cooldown()); break; }
                    sleeper.sleep(100);
                }
            }
            return fallback(input);
        } catch(AssistantFailure e) { throw e;
        } catch(InterruptedException e) { Thread.currentThread().interrupt(); throw failure(499,"CANCELLED","Đã dừng yêu cầu AI.");
        } catch(Exception e) { throw failure(502,"MODEL_RESPONSE","Phản hồi hoặc cấu hình provider không hợp lệ; không tự chuyển model.");
        } finally { if(probeOwner) synchronized(this) { probing=false; } }
    }
    private JsonNode fallback(JsonNode input) {
        if(!config.enabled) throw failure(503,"FALLBACK_DISABLED","Gemini đang tạm giới hạn; OpenAI fallback đã tắt.");
        return openAi(input);
    }
    private JsonNode openAi(JsonNode input) {
        if(config.openAiApiKey().isBlank()) throw failure(503,"MODEL_CONFIG","Chưa có SKYDIVE_OPENAI_API_KEY riêng cho Skydive.");
        ObjectNode body=payload(input,providers.getOpenAiModel());
        String serialized=json.writeValueAsString(body);
        // UTF-8 bytes plus framing is a conservative input token upper bound.
        String ticket=budget.reserve(serialized.getBytes(StandardCharsets.UTF_8).length+4096,maxOutput());
        long in=-1,out=-1;
        JsonNode result=null;
        try {
            Reply response=transport.send(endpoint(providers.getOpenAiBaseUrl()),config.openAiApiKey(),serialized);
            if(response.status!=200) throw response.status==429 ? failure(429,"FALLBACK_QUOTA","OpenAI cũng hết hạn mức; tác vụ đã tạm dừng.")
                : Set.of(408,500,502,503,504).contains(response.status) ? failure(503,"BOTH_PROVIDERS_FAILED","Cả Gemini và OpenAI đều tạm lỗi. Hãy thử lại sau.") : permanent(response.status);
            result=validate(response.body);
            var usage=result.path("usage");
            if(usage.path("prompt_tokens").isIntegralNumber() && usage.path("completion_tokens").isIntegralNumber()) {
                in=usage.path("prompt_tokens").asLong(); out=usage.path("completion_tokens").asLong();
            }
            return result;
        } catch(AssistantFailure e) { throw e;
        } catch(InterruptedException e) { Thread.currentThread().interrupt(); throw failure(499,"CANCELLED","Đã dừng yêu cầu AI.");
        } catch(SSLException e) { throw failure(502,"MODEL_TLS","Lỗi chứng chỉ/TLS của OpenAI; cần kiểm tra cấu hình.");
        } catch(IOException e) { throw failure(503,"BOTH_PROVIDERS_FAILED","Gemini và OpenAI chưa sẵn sàng. Hãy thử lại sau; thao tác đã xong được giữ nguyên.");
        } catch(Exception e) { throw failure(502,"MODEL_RESPONSE","Cấu hình hoặc phản hồi OpenAI không hợp lệ.");
        } finally {
            var cost=budget.settle(ticket,in,out);
            record("openai",providers.getOpenAiModel(),result,cost);
        }
    }
    private ObjectNode payload(JsonNode input,String model) {
        if(model==null || !model.matches("[A-Za-z0-9._/-]{1,120}")) throw failure(503,"MODEL_CONFIG","Tên model chưa cấu hình hoặc không hợp lệ.");
        ObjectNode result=json.createObjectNode();
        for(String key:List.of("messages","tools","tool_choice")) if(input.has(key)) result.set(key,input.get(key).deepCopy());
        result.put("model",model); result.put("stream",false);
        result.put(model.startsWith("gpt-5") || model.startsWith("gpt-6") ? "max_completion_tokens" : "max_tokens",maxOutput());
        if(model.startsWith("gpt-5")) result.put("reasoning_effort","minimal");
        if(model.startsWith("gpt-6-luna")) result.put("reasoning_effort","none");
        return result;
    }
    private int maxOutput() { return Math.clamp(config.maxOutput,64,8192); }
    private JsonNode validate(String body) {
        JsonNode result;
        try { result=json.readTree(body); } catch(Exception e) { throw failure(502,"MODEL_RESPONSE","Provider trả JSON không hợp lệ."); }
        var choice=result.path("choices").path(0); var message=choice.path("message");
        if("content_filter".equals(choice.path("finish_reason").asString()) || message.hasNonNull("refusal") || result.hasNonNull("promptFeedback"))
            throw failure(422,"MODEL_SAFETY","Provider từ chối yêu cầu vì chính sách an toàn; không chuyển model.");
        if(!message.isObject() || (!message.path("content").isString() && (!message.path("tool_calls").isArray() || message.path("tool_calls").isEmpty())))
            throw failure(502,"MODEL_RESPONSE","Phản hồi model thiếu nội dung/tool calls.");
        for(var tool:message.path("tool_calls")) {
            if(!tool.path("function").isObject() || !tool.path("function").path("name").isString())
                throw failure(502,"MODEL_RESPONSE","Tool calling của provider không hợp lệ.");
            ObjectNode normalized=(ObjectNode)tool;
            if(!tool.hasNonNull("id")) normalized.put("id","call_"+UUID.randomUUID());
            normalized.put("type","function");
            var function=(ObjectNode)tool.path("function");
            if(function.path("arguments").isObject()) function.put("arguments",json.writeValueAsString(function.get("arguments")));
        }
        return result;
    }
    private long retryDelay(Reply response) {
        long delay=0;
        for(var entry:response.headers.entrySet()) if(entry.getKey().equalsIgnoreCase("Retry-After") && !entry.getValue().isEmpty()) {
            String value=entry.getValue().getFirst();
            try { delay=(long)(Double.parseDouble(value)*1000); }
            catch(Exception ignored) { try { delay=ZonedDateTime.parse(value,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()-clock.millis(); } catch(Exception skip) {} }
        }
        try {
            var root=json.readTree(response.body);
            for(var detail:root.path("error").path("details")) {
                String retry=detail.path("retryDelay").asString("");
                if(retry.endsWith("s")) delay=Math.max(delay,(long)(Double.parseDouble(retry.substring(0,retry.length()-1))*1000));
            }
        } catch(Exception ignored) {}
        String metadata=response.body.toLowerCase(Locale.ROOT);
        String quota=metadata.contains("perday") || metadata.contains("per_day") ? "day" : metadata.contains("perminute") || metadata.contains("per_minute") ? "minute" : "unknown";
        if(response.status==429 && quota.equals("day")) {
            var zone=ZoneId.of("America/Los_Angeles");
            long midnight=LocalDate.now(clock.withZone(zone)).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            delay=Math.max(delay,midnight-clock.millis());
        }
        LoggerFactory.getLogger(getClass()).info("Skydive Gemini unavailable status={} quota={} cooldownMs={}",response.status,quota,Math.max(delay,cooldown()));
        return delay>0 ? delay : response.status==429 ? cooldown() : 100;
    }
    private synchronized void block(long delay) { retryAt=Math.max(retryAt,clock.millis()+Math.max(delay,cooldown())); }
    private long cooldown() { return Math.clamp(config.cooldownSeconds,1,86400)*1000; }
    synchronized long retryAtMillis() { return retryAt; }
    private URI endpoint(String base) { return URI.create(base.replaceAll("/+$","")+"/chat/completions"); }
    private AssistantFailure permanent(int status) { return failure(502,"MODEL_HTTP_"+status,"Provider trả HTTP "+status+". Kiểm tra key, quyền truy cập hoặc tên model; không tự chuyển model."); }
    private static AssistantFailure failure(int status,String code,String text) { return new AssistantFailure(status,code,text); }
    private void record(String provider,String model,JsonNode result,java.math.BigDecimal cost) {
        LoggerFactory.getLogger(getClass()).info("Skydive usage provider={} model={} inputTokens={} outputTokens={} estimatedUsd={}",provider,model,
            result==null ? -1 : result.path("usage").path("prompt_tokens").asLong(-1), result==null ? -1 : result.path("usage").path("completion_tokens").asLong(-1),cost);
    }
}
