package com.hieu.edurepo.assistant.skydive;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import tools.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.*;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** Durable, fail-closed reservation; shared across workers and JVMs via a file lock. */
final class SkydiveDailyBudget {
    private final SkydiveFallbackProperties config; private final ObjectMapper json; private final Clock clock;
    private final Map<String, Ticket> tickets = new java.util.concurrent.ConcurrentHashMap<>();
    record Ticket(String day, BigDecimal maximum) {}
    SkydiveDailyBudget(SkydiveFallbackProperties config, ObjectMapper json, Clock clock) { this.config=config; this.json=json; this.clock=clock; }
    BigDecimal price(long input, long output) {
        if (config.inputPrice.signum() <= 0 || config.outputPrice.signum() <= 0) throw failure("Đơn giá fallback phải lớn hơn 0.");
        return config.inputPrice.multiply(BigDecimal.valueOf(input)).add(config.outputPrice.multiply(BigDecimal.valueOf(output))).movePointLeft(6);
    }
    synchronized String reserve(long input, long output) {
        BigDecimal maximum = price(input, output);
        String day = LocalDate.now(clock.withZone(ZoneOffset.UTC)).toString();
        change(day, current -> {
            BigDecimal next = current.add(maximum);
            if (config.dailyBudget.signum() <= 0 || next.compareTo(config.dailyBudget) > 0) throw failure("Đã hết ngân sách OpenAI trong ngày; tạm dừng fallback.");
            return next;
        });
        String id=UUID.randomUUID().toString(); tickets.put(id,new Ticket(day,maximum)); return id;
    }
    synchronized BigDecimal settle(String id, long input, long output) {
        Ticket ticket=tickets.remove(id); if(ticket==null) return BigDecimal.ZERO;
        // Unknown usage and interrupted requests keep the full reservation charged.
        BigDecimal actual=input<0 || output<0 ? ticket.maximum : price(input,output);
        change(ticket.day, current -> current.subtract(ticket.maximum.subtract(actual)).max(BigDecimal.ZERO));
        return actual;
    }
    private void change(String day, Function<BigDecimal, BigDecimal> update) {
        Path file=config.budgetFile.toAbsolutePath();
        try {
            Files.createDirectories(file.getParent());
            try (var channel=FileChannel.open(Path.of(file+".lock"), StandardOpenOption.CREATE,StandardOpenOption.WRITE); var lock=channel.lock()) {
                BigDecimal spent=BigDecimal.ZERO; String today=LocalDate.now(clock.withZone(ZoneOffset.UTC)).toString();
                if(Files.exists(file)) {
                    var state=json.readTree(Files.readString(file));
                    LocalDate.parse(state.path("day").asString());
                    if(today.equals(state.path("day").asString())) spent=new BigDecimal(state.path("spent").asString());
                    if(spent.signum()<0) throw new IllegalArgumentException("invalid ledger");
                }
                if(!today.equals(day)) return; // settling a request from yesterday must not refund today's ledger
                BigDecimal next=update.apply(spent);
                Path temp=Files.createTempFile(file.getParent(),"skydive-budget-", ".tmp");
                try {
                    try(var out=FileChannel.open(temp,StandardOpenOption.WRITE)) {
                        var bytes=ByteBuffer.wrap(json.writeValueAsBytes(Map.of("day",day,"spent",next.toPlainString())));
                        while(bytes.hasRemaining()) out.write(bytes);
                        out.force(true);
                    }
                    Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
                } finally { Files.deleteIfExists(temp); }
            }
        } catch(AssistantFailure e) { throw e; } catch(Exception e) { throw failure("Không đọc/ghi được ngân sách fallback; đã dừng để tránh phát sinh chi phí."); }
    }
    private static AssistantFailure failure(String message) { return new AssistantFailure(429,"SKYDIVE_BUDGET",message); }
}
