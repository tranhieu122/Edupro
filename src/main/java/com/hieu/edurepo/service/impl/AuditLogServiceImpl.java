package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.dto.AdminRecentAuditRow;
import com.hieu.edurepo.dto.AuditLogFilter;
import com.hieu.edurepo.dto.AuditActionCount;
import com.hieu.edurepo.dto.AuditOutcomeSummary;
import com.hieu.edurepo.dto.AuditActionMetric;
import com.hieu.edurepo.dto.AuditDashboardSnapshot;
import com.hieu.edurepo.dto.AuditGroupMetric;
import com.hieu.edurepo.dto.AuditTimelinePoint;
import com.hieu.edurepo.dto.AuditHeatmapCell;
import com.hieu.edurepo.entity.AuditLog;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditActionGroup;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.AuditLogRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.AuditLogService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Tuple;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class AuditLogServiceImpl implements AuditLogService {
    private static final Logger LOGGER = LoggerFactory.getLogger(AuditLogServiceImpl.class);
    private static final Pattern SENSITIVE_VALUE = Pattern.compile(
            "(?i)(password|passwd|pwd|mật\\s*khẩu|passphrase|secret|client_secret|access[_-]?token|refresh[_-]?token|id[_-]?token|api[_-]?key|apikey|token|jwt|otp|session[_-]?id|jsessionid|csrf)\\s*[:=]\\s*[^,;\\s]+"
    );
    private static final Pattern QUERY_SENSITIVE_PARAM = Pattern.compile(
            "(?i)([?&](?:password|passwd|pwd|secret|token|access_token|refresh_token|api_key|apikey|key|otp|jwt)=)[^&\\s]+"
    );
    private static final Pattern BEARER_TOKEN = Pattern.compile(
            "(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{6,}"
    );
    private static final Pattern JWT_TOKEN = Pattern.compile(
            "\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\b"
    );
    private static final Pattern API_KEY_TOKEN = Pattern.compile(
            "\\bsk-[A-Za-z0-9_-]{12,}\\b"
    );
    private static final Pattern INTERNAL_PATH = Pattern.compile(
            "(?i)(?:\\b[A-Z]:\\\\[^\\s\"'<>|]+|\\\\\\\\[^\\s\"'<>|]+|file:///[^\\s\"'<>|]+|(?:\\.\\.[/\\\\])+[^\\s\"'<>|]*|(?<![A-Za-z0-9])/(?:var|etc|home|usr|opt|tmp|root|srv|mnt|app|uploads|Users|Windows|Program\\s+Files)(?:/[^\\s\"'<>|]*)?|\\b(?:uploads|backups|target)[/\\\\][^\\s\"'<>|]+|(?:^|[\\s/\\\\])(?:\\.env|application-(?:prod|dev|local)\\.properties)\\b)"
    );
    private static final Pattern PRIVATE_CONTENT = Pattern.compile(
            "(?i)(?:nội\\s*dung\\s*riêng\\s*tư|tin\\s*nhắn\\s*riêng|private\\s*(?:note|content|message|key|file)|confidential\\s*[:=]\\s*[^,;\\s]+)"
    );

    private final AuditLogRepository repository;
    @PersistenceContext
    private EntityManager entityManager;
    private final ObjectProvider<HttpServletRequest> requestProvider;
    private final TransactionTemplate requiresNew;

    public AuditLogServiceImpl(AuditLogRepository repository,
                               ObjectProvider<HttpServletRequest> requestProvider,
                               PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.requestProvider = requestProvider;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public void record(AuditAction action, AuditTargetType targetType, Long targetId,
                       String description, AuditResult result) {
        record(SecurityContextHolder.getContext().getAuthentication(), action, targetType, targetId, description, result);
    }

    @Override
    public void record(AuditAction action, AuditTargetType targetType, Long targetId, String targetName,
                       String description, AuditResult result) {
        AuditLog log = baseLog(action, targetType, targetId, targetName, description, result);
        applyAuthentication(log, SecurityContextHolder.getContext().getAuthentication());
        persistSafely(log);
    }

    @Override
    public void record(Authentication authentication, AuditAction action, AuditTargetType targetType, Long targetId,
                       String description, AuditResult result) {
        AuditLog log = baseLog(action, targetType, targetId, null, description, result);
        applyAuthentication(log, authentication);
        persistSafely(log);
    }

    private void applyAuthentication(AuditLog log, Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken)) {
            if (authentication.getPrincipal() instanceof CustomUserPrincipal principal) {
                log.setActorId(principal.getId());
                log.setActorName(normalize(principal.getFullName(), 255));
                log.setActorIdentifier(normalize(principal.getUsername(), 255));
            } else {
                log.setActorIdentifier(normalize(authentication.getName(), 255));
            }
            log.setActorRoles(authentication.getAuthorities().stream()
                    .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                    .sorted().collect(Collectors.joining(", ")));
        } else {
            log.setActorName("Khách");
            log.setActorRoles("GUEST");
        }
    }

    @Override
    public void recordAsUser(User actor, AuditAction action, AuditTargetType targetType, Long targetId,
                             String description, AuditResult result) {
        AuditLog log = baseLog(action, targetType, targetId, null, description, result);
        applyActor(log, actor);
        persistSafely(log);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordTransactionalAsUser(User actor, AuditAction action, AuditTargetType targetType, Long targetId,
                                          String targetName, String description, AuditResult result) {
        AuditLog log = baseLog(action, targetType, targetId, targetName, description, result);
        applyActor(log, actor);
        // Không dùng REQUIRES_NEW ở đây: workflow, lịch sử duyệt và audit phải commit/rollback cùng nhau.
        repository.save(log);
    }

    @Override
    public void recordAnonymous(String identifier, AuditAction action, AuditTargetType targetType, Long targetId,
                                String description, AuditResult result) {
        AuditLog log = baseLog(action, targetType, targetId, null, description, result);
        log.setActorIdentifier(normalize(identifier, 255));
        log.setActorName("Khách");
        log.setActorRoles("GUEST");
        persistSafely(log);
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public Page<AuditLog> search(AuditLogFilter filter, Pageable pageable) {
        return repository.findAll(buildSearchSpecification(filter), pageable);
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<AuditActionCount> countByAction(AuditLogFilter filter) {
        var cb = entityManager.getCriteriaBuilder();
        var query = cb.createTupleQuery();
        var root = query.from(AuditLog.class);
        var action = root.get("action");
        var count = cb.count(root);
        query.select(cb.tuple(action.alias("action"), count.alias("total")));
        var predicate = buildSearchSpecification(filter).toPredicate(root, query, cb);
        if (predicate != null) query.where(predicate);
        query.groupBy(action);
        query.orderBy(cb.desc(count), cb.asc(action));
        List<Tuple> rows = entityManager.createQuery(query).getResultList();
        List<AuditActionCount> result = new java.util.ArrayList<>();
        long other = 0;
        for (int i = 0; i < rows.size(); i++) {
            long value = rows.get(i).get("total", Long.class);
            if (i < 8) {
                AuditAction item = rows.get(i).get("action", AuditAction.class);
                result.add(new AuditActionCount(item.getLabel(), value, 0));
            } else {
                other += value;
            }
        }
        if (other > 0) result.add(new AuditActionCount("Các hành động khác", other, 0, true));
        long max = result.stream().mapToLong(AuditActionCount::count).max().orElse(1);
        return result.stream()
                .map(item -> new AuditActionCount(item.label(), item.count(), item.count() * 100.0 / max, item.aggregate()))
                .sorted(java.util.Comparator.comparingLong(AuditActionCount::count)
                        .thenComparing(AuditActionCount::label))
                .toList();
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public AuditOutcomeSummary summarizeOutcomes(AuditLogFilter filter) {
        var cb = entityManager.getCriteriaBuilder();
        var query = cb.createTupleQuery();
        var root = query.from(AuditLog.class);
        var result = root.get("result");
        query.select(cb.tuple(result.alias("result"), cb.count(root).alias("total")));
        var predicate = buildSearchSpecification(filter).toPredicate(root, query, cb);
        if (predicate != null) query.where(predicate);
        query.groupBy(result);
        long success = 0;
        long failure = 0;
        for (Tuple row : entityManager.createQuery(query).getResultList()) {
            long count = row.get("total", Long.class);
            if (row.get("result", AuditResult.class) == AuditResult.SUCCESS) success = count;
            else failure = count;
        }
        return new AuditOutcomeSummary(success, failure);
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public AuditDashboardSnapshot dashboardSnapshot(AuditLogFilter filter) {
        var outcomes = summarizeOutcomes(filter);
        var actions = allActionCounts(filter);
        var cb = entityManager.getCriteriaBuilder();
        var actorQuery = cb.createQuery(Long.class);
        var actorRoot = actorQuery.from(AuditLog.class);
        actorQuery.select(cb.countDistinct(actorRoot.get("actorId")));
        var actorPredicate = buildSearchSpecification(filter).toPredicate(actorRoot, actorQuery, cb);
        if (actorPredicate != null) actorQuery.where(actorPredicate);
        long activeActors = entityManager.createQuery(actorQuery).getSingleResult();

        var groupCounts = new EnumMap<AuditActionGroup, Long>(AuditActionGroup.class);
        for (var item : actions) groupCounts.merge(AuditActionGroup.of(item.action()), item.count(), Long::sum);
        var groups = groupCounts.entrySet().stream()
                .map(entry -> new AuditGroupMetric(entry.getKey(), entry.getValue()))
                .sorted(java.util.Comparator.comparingLong(AuditGroupMetric::count).reversed())
                .toList();
        long loginFailures = actions.stream().filter(item -> item.action() == AuditAction.LOGIN_FAILURE)
                .mapToLong(AuditActionMetric::count).sum();
        long securityEvents = actions.stream()
                .filter(item -> AuditActionGroup.of(item.action()) == AuditActionGroup.SECURITY
                        || item.action() == AuditAction.LOGIN_FAILURE)
                .mapToLong(AuditActionMetric::count).sum();
        var timeline = dailyTimeline(filter);
        var heatmap = activityHeatmap(filter);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        LocalDate from = filter.getFromDate() != null ? filter.getFromDate()
                : timeline.isEmpty() ? today : timeline.getFirst().date();
        LocalDate to = filter.getToDate() != null ? filter.getToDate()
                : timeline.isEmpty() ? today : timeline.getLast().date();
        return new AuditDashboardSnapshot(outcomes.total(), outcomes.successCount(), outcomes.failureCount(),
                activeActors, loginFailures, securityEvents, from, to, actions, groups, timeline, heatmap);
    }

    private List<AuditActionMetric> allActionCounts(AuditLogFilter filter) {
        var cb = entityManager.getCriteriaBuilder();
        var query = cb.createTupleQuery();
        var root = query.from(AuditLog.class);
        var action = root.get("action");
        var count = cb.count(root);
        query.select(cb.tuple(action.alias("action"), count.alias("total")));
        var predicate = buildSearchSpecification(filter).toPredicate(root, query, cb);
        if (predicate != null) query.where(predicate);
        query.groupBy(action);
        query.orderBy(cb.desc(count), cb.asc(action));
        return entityManager.createQuery(query).getResultList().stream()
                .map(row -> new AuditActionMetric(row.get("action", AuditAction.class), row.get("total", Long.class)))
                .toList();
    }

    private List<AuditTimelinePoint> dailyTimeline(AuditLogFilter filter) {
        var cb = entityManager.getCriteriaBuilder();
        var query = cb.createTupleQuery();
        var root = query.from(AuditLog.class);
        var date = root.get("occurredAt");
        var year = cb.function("year", Integer.class, date);
        var month = cb.function("month", Integer.class, date);
        var day = cb.function("day", Integer.class, date);
        var result = root.get("result");
        query.select(cb.tuple(year.alias("year"), month.alias("month"), day.alias("day"),
                result.alias("result"), cb.count(root).alias("total")));
        var predicate = buildSearchSpecification(filter).toPredicate(root, query, cb);
        if (predicate != null) query.where(predicate);
        query.groupBy(year, month, day, result);
        Map<LocalDate, long[]> counts = new HashMap<>();
        for (Tuple row : entityManager.createQuery(query).getResultList()) {
            LocalDate key = LocalDate.of(row.get("year", Integer.class), row.get("month", Integer.class),
                    row.get("day", Integer.class));
            counts.computeIfAbsent(key, ignored -> new long[2])
                    [row.get("result", AuditResult.class) == AuditResult.SUCCESS ? 0 : 1] += row.get("total", Long.class);
        }
        if (counts.isEmpty()) return List.of();
        LocalDate from = filter.getFromDate() != null ? filter.getFromDate() : counts.keySet().stream().min(LocalDate::compareTo).orElseThrow();
        LocalDate to = filter.getToDate() != null ? filter.getToDate() : counts.keySet().stream().max(LocalDate::compareTo).orElseThrow();
        List<AuditTimelinePoint> points = new ArrayList<>();
        for (LocalDate cursor = from; !cursor.isAfter(to); cursor = cursor.plusDays(1)) {
            long[] values = counts.getOrDefault(cursor, new long[2]);
            points.add(new AuditTimelinePoint(cursor, values[0], values[1]));
        }
        return points;
    }

    private List<AuditHeatmapCell> activityHeatmap(AuditLogFilter filter) {
        var cb = entityManager.getCriteriaBuilder();
        var query = cb.createTupleQuery();
        var root = query.from(AuditLog.class);
        var date = root.get("occurredAt");
        var weekday = cb.function("dayofweek", Integer.class, date);
        var hour = cb.function("hour", Integer.class, date);
        query.select(cb.tuple(weekday.alias("weekday"), hour.alias("hour"), cb.count(root).alias("total")));
        var predicate = buildSearchSpecification(filter).toPredicate(root, query, cb);
        if (predicate != null) query.where(predicate);
        query.groupBy(weekday, hour);
        Map<Integer, Long> counts = new HashMap<>();
        for (Tuple row : entityManager.createQuery(query).getResultList()) {
            int isoDay = (row.get("weekday", Integer.class) + 5) % 7 + 1;
            int h = row.get("hour", Integer.class);
            counts.put((isoDay - 1) * 24 + h, row.get("total", Long.class));
        }
        List<AuditHeatmapCell> cells = new ArrayList<>(168);
        for (int day = 1; day <= 7; day++) for (int hourOfDay = 0; hourOfDay < 24; hourOfDay++) {
            cells.add(new AuditHeatmapCell(day, hourOfDay, counts.getOrDefault((day - 1) * 24 + hourOfDay, 0L)));
        }
        return cells;
    }

    private Specification<AuditLog> buildSearchSpecification(AuditLogFilter filter) {
        AuditLogFilter criteria = filter == null ? new AuditLogFilter() : filter;
        LocalDate from = criteria.getFromDate();
        LocalDate to = criteria.getToDate();
        if (from != null && to != null && from.isAfter(to)) {
            LocalDate swap = from;
            from = to;
            to = swap;
        }
        Specification<AuditLog> specification = Specification.unrestricted();
        if (criteria.getAction() != null) specification = specification.and((root, query, cb) -> cb.equal(root.get("action"), criteria.getAction()));
        if (criteria.getGroup() != null) specification = specification.and((root, query, cb) -> root.get("action").in(criteria.getGroup().actions()));
        if (criteria.getActorId() != null) specification = specification.and((root, query, cb) -> cb.equal(root.get("actorId"), criteria.getActorId()));
        String actorRole = normalize(criteria.getActorRole(), 50);
        if (actorRole != null) {
            String rolePattern = "%" + com.hieu.edurepo.util.SearchTextNormalizer.escapeLike(actorRole.toUpperCase(java.util.Locale.ROOT)) + "%";
            specification = specification.and((root, query, cb) -> cb.like(cb.upper(root.get("actorRoles")), rolePattern, '!'));
        }
        if (criteria.getTargetType() != null) specification = specification.and((root, query, cb) -> cb.equal(root.get("targetType"), criteria.getTargetType()));
        if (criteria.getResult() != null) specification = specification.and((root, query, cb) -> cb.equal(root.get("result"), criteria.getResult()));
        String ipAddress = normalize(criteria.getIpAddress(), 64);
        if (ipAddress != null) specification = specification.and((root, query, cb) -> cb.equal(root.get("ipAddress"), ipAddress));
        if (criteria.getWeekday() != null) {
            int databaseDay = criteria.getWeekday() % 7 + 1;
            specification = specification.and((root, query, cb) -> cb.equal(
                    cb.function("dayofweek", Integer.class, root.get("occurredAt")), databaseDay));
        }
        if (criteria.getHour() != null) specification = specification.and((root, query, cb) -> cb.equal(
                cb.function("hour", Integer.class, root.get("occurredAt")), criteria.getHour()));
        if (from != null) {
            var start = from.atStartOfDay();
            specification = specification.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("occurredAt"), start));
        }
        if (to != null) {
            var endExclusive = to.plusDays(1).atStartOfDay();
            specification = specification.and((root, query, cb) -> cb.lessThan(root.get("occurredAt"), endExclusive));
        }
        String keyword = normalize(criteria.getKeyword(), 1000);
        if (keyword != null) {
            String pattern = "%" + com.hieu.edurepo.util.SearchTextNormalizer.escapeLike(keyword.toLowerCase(java.util.Locale.ROOT)) + "%";
            specification = specification.and((root, query, cb) -> cb.or(
                    cb.like(cb.lower(cb.coalesce(root.get("description"), "")), pattern, '!'),
                    cb.like(cb.lower(cb.coalesce(root.get("actorName"), "")), pattern, '!'),
                    cb.like(cb.lower(cb.coalesce(root.get("actorIdentifier"), "")), pattern, '!'),
                    cb.like(cb.lower(cb.coalesce(root.get("targetName"), "")), pattern, '!')
            ));
        }
        return specification;
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public AuditLog findById(Long id) {
        return repository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy bản ghi nhật kí"));
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<AdminRecentAuditRow> findRecentForDashboard(int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 10);
        return repository.findRecentDashboardLogs(PageRequest.of(0, safeLimit)).stream()
                .map(this::sanitizeDashboardRow)
                .toList();
    }

    private AdminRecentAuditRow sanitizeDashboardRow(AdminRecentAuditRow row) {
        String safeActorName = sanitizeOptionalDisplayText(row.actorName(), 120);
        String safeActorIdentifier = sanitizeOptionalDisplayText(row.actorIdentifier(), 120);
        String safeTargetName = sanitizeDashboardTargetName(row.action(), row.targetType(), row.targetName());
        return new AdminRecentAuditRow(
                row.id(),
                row.occurredAt(),
                safeActorName,
                safeActorIdentifier,
                row.actorRoles(),
                row.action(),
                row.targetType(),
                row.targetId(),
                safeTargetName,
                row.result()
        );
    }

    private String sanitizeDashboardTargetName(AuditAction action, AuditTargetType targetType, String targetName) {
        if (targetType == AuditTargetType.ASSISTANT_MESSAGE) {
            return null;
        }
        if (action == AuditAction.PASSWORD_RESET || action == AuditAction.LOGIN_FAILURE) {
            return null;
        }
        return sanitizeOptionalDisplayText(targetName, 160);
    }

    private String sanitizeOptionalDisplayText(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String cleaned = redactSensitiveText(value.trim());
        cleaned = normalize(cleaned.replaceAll("[\\r\\n\\t]+", " "), maxLength);
        return cleaned;
    }

    private String redactSensitiveText(String value) {
        String text = SENSITIVE_VALUE.matcher(value).replaceAll("$1=[ĐÃ ẨN]");
        text = QUERY_SENSITIVE_PARAM.matcher(text).replaceAll("$1[ĐÃ ẨN]");
        text = BEARER_TOKEN.matcher(text).replaceAll("Bearer [ĐÃ ẨN]");
        text = JWT_TOKEN.matcher(text).replaceAll("[ĐÃ ẨN TOKEN]");
        text = API_KEY_TOKEN.matcher(text).replaceAll("[ĐÃ ẨN TOKEN]");
        text = INTERNAL_PATH.matcher(text).replaceAll("[ĐÃ ẨN ĐƯỜNG DẪN]");
        text = PRIVATE_CONTENT.matcher(text).replaceAll("[ĐÃ ẨN NỘI DUNG RIÊNG TƯ]");
        return text;
    }

    private AuditLog baseLog(AuditAction action, AuditTargetType targetType, Long targetId, String targetName,
                             String description, AuditResult result) {
        AuditLog log = new AuditLog();
        log.setAction(Objects.requireNonNull(action));
        log.setTargetType(Objects.requireNonNull(targetType));
        log.setTargetId(targetId);
        log.setTargetName(normalize(targetName, 255));
        log.setDescription(sanitize(description));
        log.setResult(result == null ? AuditResult.SUCCESS : result);
        if (action == AuditAction.AGENT_OPERATION) return log;
        try {
            HttpServletRequest request = requestProvider.getIfAvailable();
            if (request != null) {
                log.setIpAddress(normalize(request.getRemoteAddr(), 64));
                log.setUserAgent(normalize(request.getHeader("User-Agent"), 500));
            }
        } catch (RuntimeException exception) {
            LOGGER.debug("Không có request HTTP để ghi IP/User-Agent", exception);
        }
        return log;
    }

    private void persistSafely(AuditLog log) {
        try {
            requiresNew.executeWithoutResult(status -> repository.saveAndFlush(log));
        } catch (RuntimeException exception) {
            LOGGER.warn("Không thể ghi nhật kí hệ thống cho hành động {}", log.getAction(), exception);
        }
    }

    private void applyActor(AuditLog log, User actor) {
        if (actor == null) return;
        log.setActorId(actor.getId());
        if (log.getAction() != AuditAction.AGENT_OPERATION) {
            log.setActorName(normalize(actor.getFullName(), 255));
            log.setActorIdentifier(normalize(actor.getEmail(), 255));
        }
        if (actor.getRoles() != null) {
            log.setActorRoles(actor.getRoles().stream().map(role -> role.getName().name())
                    .sorted().collect(Collectors.joining(", ")));
        }
    }

    private String sanitize(String value) {
        String text = value == null || value.isBlank() ? "Không có mô tả" : value.trim();
        text = redactSensitiveText(text);
        return normalize(text.replaceAll("[\\r\\n\\t]+", " "), 1000);
    }

    private String normalize(String value, int maxLength) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.trim();
        return normalized.length() <= maxLength ? normalized : normalized.substring(0, maxLength);
    }
}
