package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Controller cung cấp tệp chuẩn SEO kỹ thuật ({@code /robots.txt} và {@code /sitemap.xml}).
 * Chỉ công khai tài liệu ở trạng thái {@code PUBLISHED}, không bao giờ lộ tài liệu nội bộ/nháp.
 */
@RestController
public class SeoController {

    private static final int MAX_SITEMAP_DOCUMENTS = 5000;
    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE;

    private final DocumentRepository documentRepository;

    public SeoController(DocumentRepository documentRepository) {
        this.documentRepository = documentRepository;
    }

    @GetMapping(value = "/robots.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> robots(HttpServletRequest request) {
        String baseUrl = resolveBaseUrl(request);
        String body = """
                User-agent: *
                Allow: /
                Allow: /repository
                Allow: /repository/
                Disallow: /admin/
                Disallow: /api/
                Disallow: /moderation/
                Disallow: /reviews/
                Disallow: /documents/
                Disallow: /profile/
                Disallow: /library/
                Disallow: /assistant/
                Disallow: /actuator/
                Disallow: /events/
                Disallow: /login
                Disallow: /register
                Disallow: /forgot-password
                Disallow: /reset-password

                Sitemap: %s/sitemap.xml
                """.formatted(baseUrl);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofHours(6)).cachePublic())
                .contentType(new MediaType("text", "plain", java.nio.charset.StandardCharsets.UTF_8))
                .body(body);
    }

    @GetMapping(value = "/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> sitemap(HttpServletRequest request) {
        String baseUrl = resolveBaseUrl(request);
        List<Document> published = documentRepository.findByStatusOrderByPublishedAtDesc(
                DocumentStatus.PUBLISHED, PageRequest.of(0, MAX_SITEMAP_DOCUMENTS));

        StringBuilder xml = new StringBuilder(2048);
        xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        xml.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        appendUrl(xml, baseUrl + "/", null, "daily", "1.0");
        appendUrl(xml, baseUrl + "/repository", null, "daily", "0.9");
        for (Document doc : published) {
            if (doc.getId() == null || doc.getStatus() != DocumentStatus.PUBLISHED) {
                continue;
            }
            LocalDateTime modified = doc.getUpdatedAt() != null ? doc.getUpdatedAt() : doc.getPublishedAt();
            appendUrl(xml, baseUrl + "/repository/" + doc.getId(), modified, "weekly", "0.8");
        }
        xml.append("</urlset>\n");

        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(30)).cachePublic())
                .contentType(new MediaType("application", "xml", java.nio.charset.StandardCharsets.UTF_8))
                .body(xml.toString());
    }

    private void appendUrl(StringBuilder xml, String loc, LocalDateTime lastMod, String changeFreq, String priority) {
        xml.append("  <url>\n");
        xml.append("    <loc>").append(escapeXml(loc)).append("</loc>\n");
        if (lastMod != null) {
            xml.append("    <lastmod>").append(ISO_DATE.format(lastMod.toLocalDate())).append("</lastmod>\n");
        }
        xml.append("    <changefreq>").append(changeFreq).append("</changefreq>\n");
        xml.append("    <priority>").append(priority).append("</priority>\n");
        xml.append("  </url>\n");
    }

    private String resolveBaseUrl(HttpServletRequest request) {
        try {
            String base = ServletUriComponentsBuilder.fromRequestUri(request)
                    .replacePath(request.getContextPath())
                    .replaceQuery(null)
                    .build()
                    .toUriString();
            return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        } catch (Exception ignored) {
            return "http://localhost:8080";
        }
    }

    private static String escapeXml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
