package com.hieu.edurepo.assistant.cache;

import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Versioned, reusable full response payload stored in ai_response_cache.response_payload
 * and L1 Caffeine cache. Never contains user-specific sessionId, messageId, or private tokens.
 */
public record CachedResponsePayload(
        int schemaVersion,
        String code,
        String status,
        String answer,
        String message,
        String intent,
        String source,
        List<AssistantData.Source> sources,
        List<DocumentCardDto> documents,
        List<WebResourceCard> webResources,
        int total,
        String provider,
        String difficulty,
        String routeReason,
        boolean grounded,
        double confidence,
        String scope
) {
    public static final int CURRENT_SCHEMA_VERSION = 2;

    /**
     * Structured rich card metadata extracted from research/web/internal resource rows
     * so imageUrl, faviconUrl, domain, provider, title, description, and type are preserved
     * verbatim across Cache Hit, server restarts, and F5 reloads.
     */
    public record WebResourceCard(
            String title,
            String url,
            String domain,
            String provider,
            String description,
            String resourceType,
            String imageUrl,
            String faviconUrl,
            boolean internal,
            Long documentId
    ) {}

    private static final Pattern RESOURCE_LINE = Pattern.compile(
            "(?m)^\\s*-\\s*\\[([^\\]\\n]{1,200})\\]\\(((?:https://|/(?:view|repository)/)[^\\s)]+)\\)\\s*\\|\\s*(.+)$");

    private static final Pattern INTERNAL_DOC_ID = Pattern.compile("^/(?:view|repository)/(\\d+)$");

    /**
     * Build a reusable, sanitized v2 payload from a live GlobalAnswer (Cache Miss).
     */
    public static CachedResponsePayload fromGlobalAnswer(AssistantData.GlobalAnswer ans) {
        String text = ans.answer() != null ? ans.answer() : "";
        List<WebResourceCard> webCards = extractWebResources(text);
        return new CachedResponsePayload(
                CURRENT_SCHEMA_VERSION,
                ans.code() != null && !ans.code().isBlank() ? ans.code() : "ANSWER",
                ans.status() != null && !ans.status().isBlank() ? ans.status() : "ANSWER",
                text,
                ans.message() != null ? ans.message() : text,
                ans.intent() != null ? ans.intent() : "GLOBAL_CHAT",
                ans.source() != null ? ans.source() : "RAG",
                ans.sources() != null ? List.copyOf(ans.sources()) : List.of(),
                ans.documents() != null ? List.copyOf(ans.documents()) : List.of(),
                webCards,
                ans.total(),
                ans.provider() != null ? ans.provider() : "unknown",
                ans.difficulty() != null ? ans.difficulty() : "STANDARD",
                ans.routeReason() != null ? ans.routeReason() : "cached",
                ans.grounded(),
                ans.confidence(),
                ans.scope() != null ? ans.scope() : "GLOBAL"
        );
    }

    /**
     * Convert back to a GlobalAnswer whose rendering structure matches Cache Miss identically,
     * with sessionId=null (fresh session/message created per caller) and optional ADMIN-only CacheMetadata.
     */
    public AssistantData.GlobalAnswer toGlobalAnswer(AssistantData.CacheMetadata adminCacheMeta) {
        List<AssistantData.Source> safeSources = sources != null ? sources : List.of();
        List<DocumentCardDto> safeDocs = documents != null ? documents : List.of();
        return new AssistantData.GlobalAnswer(
                answer != null ? answer : "",
                status != null ? status : "ANSWER",
                safeSources,
                code != null && !code.isBlank() ? code : "ANSWER",
                true,
                intent != null ? intent : "GLOBAL_CHAT",
                source != null ? source : "RAG",
                message != null ? message : (answer != null ? answer : ""),
                safeDocs,
                total > 0 ? total : Math.max(safeDocs.size(), webResources != null ? webResources.size() : 0),
                provider != null ? provider : "gpt-6-luna",
                difficulty != null ? difficulty : "STANDARD",
                routeReason != null ? routeReason : "cached",
                grounded,
                confidence,
                scope != null ? scope : "GLOBAL",
                null,
                null,
                adminCacheMeta
        );
    }

    /**
     * Extract structured Web/Internal resource cards from verified EduRepo research Markdown lines
     * without making any external HTTP/AI call. Sanitizes URLs against XSS/SSRF/private query tokens.
     */
    public static List<WebResourceCard> extractWebResources(String markdown) {
        if (markdown == null || markdown.isBlank()) return List.of();
        List<WebResourceCard> out = new ArrayList<>();
        Matcher m = RESOURCE_LINE.matcher(markdown);
        while (m.find()) {
            String title = m.group(1).trim();
            String rawUrl = m.group(2).trim();
            String rest = m.group(3).trim();
            String[] fields = rest.split("\\s*\\|\\s*");

            Matcher internalMatch = INTERNAL_DOC_ID.matcher(rawUrl);
            if (internalMatch.matches()) {
                Long docId = Long.parseLong(internalMatch.group(1));
                String provider = fields.length > 0 ? fields[0].trim() : "EduRepo";
                String desc = fields.length > 1 ? fields[1].trim() : "";
                out.add(new WebResourceCard(
                        title,
                        rawUrl,
                        "edurepo",
                        provider,
                        desc,
                        "INTERNAL_DOCUMENT",
                        "/repository/" + docId + "/cover",
                        null,
                        true,
                        docId
                ));
                continue;
            }

            String safeUrl = sanitizeExternalHttpsUrl(rawUrl);
            if (safeUrl == null) continue;
            String domain = extractHost(safeUrl);
            if (domain == null || isBlockedInternalHost(domain)) continue;

            String provider = fields.length > 1 ? fields[1].trim() : domain;
            String desc = fields.length > 2 ? fields[2].trim() : "";
            String rawImage = (fields.length >= 5 && !fields[3].isBlank()) ? fields[3].trim() : null;
            String resourceType = (fields.length >= 5 && !fields[4].isBlank())
                    ? fields[4].trim().toUpperCase(Locale.ROOT)
                    : "WEBSITE";

            String safeImage = sanitizeImageUrl(rawImage, domain);
            String faviconUrl = "https://www.google.com/s2/favicons?domain=" + domain + "&sz=128";

            out.add(new WebResourceCard(
                    title,
                    safeUrl,
                    domain,
                    provider,
                    desc,
                    resourceType,
                    safeImage,
                    faviconUrl,
                    false,
                    null
            ));
        }
        return List.copyOf(out);
    }

    /**
     * Infer original response code for legacy v1 cache entries that lacked response_code/response_payload.
     */
    public static String inferCodeForLegacyEntry(String responseSource, String intent, String answerMarkdown) {
        String src = responseSource == null ? "" : responseSource.toUpperCase(Locale.ROOT);
        String in = intent == null ? "" : intent.toUpperCase(Locale.ROOT);
        if (src.contains("HYBRID") || in.contains("HYBRID")) return "HYBRID_RESEARCH";
        if (src.contains("WEB") || in.contains("WEB")) return "WEB_RESEARCH";
        if (in.contains("LEARNING_ADVICE") || "REPOSITORY".equals(src)) return "INTERNAL_ADVICE";
        if (answerMarkdown != null && !extractWebResources(answerMarkdown).isEmpty()) {
            boolean hasExternal = extractWebResources(answerMarkdown).stream().anyMatch(c -> !c.internal());
            boolean hasInternal = extractWebResources(answerMarkdown).stream().anyMatch(WebResourceCard::internal);
            if (hasExternal && hasInternal) return "HYBRID_RESEARCH";
            if (hasExternal) return "WEB_RESEARCH";
            if (hasInternal) return "INTERNAL_ADVICE";
        }
        return "ANSWER";
    }

    private static String sanitizeExternalHttpsUrl(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            URI uri = URI.create(raw.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme())) return null;
            if (uri.getHost() == null || uri.getHost().isBlank()) return null;
            // Reject URLs carrying sensitive auth tokens in query params
            String q = uri.getQuery();
            if (q != null && q.toLowerCase(Locale.ROOT).matches(".*(token|key|secret|auth|sig|signature|password)=.*")) {
                return null;
            }
            return uri.toASCIIString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String sanitizeImageUrl(String rawImg, String expectedDomain) {
        String safe = sanitizeExternalHttpsUrl(rawImg);
        if (safe == null) return null;
        String host = extractHost(safe);
        if (host == null || isBlockedInternalHost(host)) return null;
        // Allow same host or known public book-cover / CDN hosts without query tokens
        if (host.equalsIgnoreCase(expectedDomain)
                || host.endsWith("." + expectedDomain.toLowerCase(Locale.ROOT))
                || host.endsWith(".googleusercontent.com")
                || host.endsWith(".openlibrary.org")
                || host.endsWith(".githubassets.com")
                || host.endsWith(".githubusercontent.com")) {
            return safe;
        }
        return null;
    }

    private static String extractHost(String url) {
        try {
            URI uri = URI.create(url);
            return uri.getHost() == null ? null : uri.getHost().toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isBlockedInternalHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("localhost")
                || h.equals("127.0.0.1")
                || h.equals("0.0.0.0")
                || h.equals("::1")
                || h.startsWith("10.")
                || h.startsWith("192.168.")
                || h.startsWith("169.254.")
                || h.endsWith(".local")
                || h.endsWith(".internal");
    }
}
