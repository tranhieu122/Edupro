package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Knowledge Demand Analysis Service (§9).
 *
 * <p>Measures authentic learning demand across searches, RAG queries, unanswered queries,
 * unique users, document views/downloads, and time-window growth (Day / Week / Month / Quarter / Year).
 * Protects metrics from spam/bot manipulation via per-user-per-topic hourly rate capping.</p>
 */
@Service
public class KnowledgeDemandAnalysisService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final int MAX_DEMAND_EVENTS = 5000;

    public record DemandEvent(
            String topicId,
            String domainName,
            long userId,
            boolean unanswered,
            String timestampUtc
    ) {}

    private final KnowledgeAgentPolicy policy;
    private final Deque<DemandEvent> events = new ConcurrentLinkedDeque<>();
    private final ConcurrentHashMap<String, Integer> hourlyUserTopicHits = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> spamFilteredByTopic = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Double> viewDownloadWeightByTopic = new ConcurrentHashMap<>();

    @Autowired
    public KnowledgeDemandAnalysisService(KnowledgeAgentPolicy policy) {
        this.policy = policy;
    }

    /**
     * Records one demand signal with strict anti-spam capping (§9):
     * a single user repeating the same topic more than {@code maxCountedQueriesPerUserPerTopicPerHour} times
     * within an hour is filtered out and NEVER inflates demand score or unique-user count.
     */
    public boolean recordDemand(String topicId, String domainName, long userId, boolean unanswered, String timestampUtc) {
        if (topicId == null || topicId.isBlank()) return false;
        Instant ts = parseOrNow(timestampUtc);
        String hourBucket = DateTimeFormatter.ofPattern("yyyyMMddHH").withZone(VN_ZONE).format(ts);
        String rateKey = userId + "|" + topicId + "|" + hourBucket;
        int hits = hourlyUserTopicHits.merge(rateKey, 1, Integer::sum);
        if (hits > policy.getMaxCountedQueriesPerUserPerTopicPerHour()) {
            spamFilteredByTopic.merge(topicId, 1, Integer::sum);
            return false; // Spam / repeated manipulation filtered!
        }
        events.addFirst(new DemandEvent(topicId, domainName == null ? "Khác" : domainName, userId, unanswered, ts.toString()));
        while (events.size() > MAX_DEMAND_EVENTS) events.pollLast();
        return true;
    }

    public void recordViewDownloadWeight(String topicId, long views, long downloads) {
        if (topicId == null || topicId.isBlank()) return;
        double weight = Math.min(30.0, Math.log1p(Math.max(0L, views) + Math.max(0L, downloads) * 3.0) * 3.5);
        viewDownloadWeightByTopic.put(topicId, Math.round(weight * 10.0) / 10.0);
    }

    public TopicDemandStats computeTopicDemand(TopicCluster topic, Instant now) {
        Instant ref = now == null ? Instant.now() : now;
        Instant last7d = ref.minus(7, ChronoUnit.DAYS);
        Instant prev7d = ref.minus(14, ChronoUnit.DAYS);

        int total = 0;
        int unanswered = 0;
        int recent7 = 0;
        int prior7 = 0;
        Set<Long> users = new HashSet<>();

        for (DemandEvent e : events) {
            if (!topic.topicId().equals(e.topicId())) continue;
            total++;
            if (e.unanswered()) unanswered++;
            if (e.userId() > 0) users.add(e.userId());
            Instant ts = parseOrNow(e.timestampUtc());
            if (!ts.isBefore(last7d)) recent7++;
            else if (!ts.isBefore(prev7d)) prior7++;
        }

        double growthPct;
        if (prior7 == 0) {
            growthPct = recent7 >= 3 ? 100.0 : (recent7 * 25.0);
        } else {
            growthPct = Math.round(((recent7 - prior7) * 1000.0) / prior7) / 10.0;
        }
        double viewWt = viewDownloadWeightByTopic.getOrDefault(topic.topicId(), 0.0);
        // Normalized 0..100 demand score (bounded, non-manipulable)
        double raw = Math.min(40.0, total * 4.0)
                + Math.min(25.0, users.size() * 5.0)
                + Math.min(20.0, unanswered * 4.0)
                + Math.min(15.0, viewWt * 0.5);
        double normalized = Math.max(0.0, Math.min(100.0, Math.round(raw * 10.0) / 10.0));
        boolean fastGrowing = growthPct >= policy.getFastGrowthThresholdPercent() && recent7 >= 3;

        return new TopicDemandStats(
                topic.topicId(), topic.topicName(), topic.domainName(),
                total, unanswered, users.size(),
                spamFilteredByTopic.getOrDefault(topic.topicId(), 0),
                viewWt, growthPct, normalized, fastGrowing);
    }

    /** Time-series demand statistics supporting Day / Week / Month / Quarter / Year (§9). */
    public Map<String, Object> buildDemandTimeSeries(String range, Instant now) {
        String r = range == null ? "week" : range.strip().toLowerCase(Locale.ROOT);
        Instant ref = now == null ? Instant.now() : now;
        Instant cutoff;
        DateTimeFormatter fmt;
        switch (r) {
            case "day" -> { cutoff = ref.minus(24, ChronoUnit.HOURS); fmt = DateTimeFormatter.ofPattern("HH:00").withZone(VN_ZONE); }
            case "month" -> { cutoff = ref.minus(30, ChronoUnit.DAYS); fmt = DateTimeFormatter.ofPattern("dd/MM").withZone(VN_ZONE); }
            case "quarter" -> { cutoff = ref.minus(90, ChronoUnit.DAYS); fmt = DateTimeFormatter.ofPattern("MM/yyyy").withZone(VN_ZONE); }
            case "year" -> { cutoff = ref.minus(365, ChronoUnit.DAYS); fmt = DateTimeFormatter.ofPattern("MM/yyyy").withZone(VN_ZONE); }
            default -> { r = "week"; cutoff = ref.minus(7, ChronoUnit.DAYS); fmt = DateTimeFormatter.ofPattern("dd/MM").withZone(VN_ZONE); }
        }
        Map<String, int[]> buckets = new LinkedHashMap<>(); // [total, unanswered]
        List<DemandEvent> chrono = new ArrayList<>(events);
        Collections.reverse(chrono);
        for (DemandEvent e : chrono) {
            Instant ts = parseOrNow(e.timestampUtc());
            if (ts.isBefore(cutoff)) continue;
            int[] c = buckets.computeIfAbsent(fmt.format(ts), k -> new int[2]);
            c[0]++;
            if (e.unanswered()) c[1]++;
        }
        List<String> labels = new ArrayList<>(buckets.keySet());
        List<Integer> totals = new ArrayList<>();
        List<Integer> unans = new ArrayList<>();
        for (int[] c : buckets.values()) {
            totals.add(c[0]);
            unans.add(c[1]);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("range", r);
        out.put("labels", labels);
        out.put("totalDemand", totals);
        out.put("unansweredDemand", unans);
        return out;
    }

    public int countRecentWindowEvents(int days, Instant now) {
        Instant cutoff = (now == null ? Instant.now() : now).minus(days, ChronoUnit.DAYS);
        return (int) events.stream().filter(e -> !parseOrNow(e.timestampUtc()).isBefore(cutoff)).count();
    }

    public int totalSpamFiltered() {
        return spamFilteredByTopic.values().stream().mapToInt(Integer::intValue).sum();
    }

    private static Instant parseOrNow(String iso) {
        if (iso == null || iso.isBlank()) return Instant.now();
        try { return Instant.parse(iso); } catch (Exception ex) { return Instant.now(); }
    }
}
