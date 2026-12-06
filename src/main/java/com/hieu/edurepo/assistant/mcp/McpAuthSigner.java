package com.hieu.edurepo.assistant.mcp;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.OptionalLong;

/**
 * Ký và xác thực danh tính người dùng giữa MCP Client (Spring Boot backend) và MCP Server.
 *
 * Nguyên tắc bảo mật:
 * - Chỉ chứa actorId (ID phiên đã xác thực ở server), timestamp và nonce, ký HMAC-SHA256.
 * - Không mang role trong token; MCP Server luôn truy vấn User + Role hiện hành từ database.
 * - Không bao giờ cho phép người dùng hay model truyền actorId/ownerId/userId/role.
 */
@Component
public class McpAuthSigner {

    public static final String HEADER_NAME = "X-EduRepo-Mcp-Auth";
    private static final long MAX_SKEW_SECONDS = 30L;
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final AssistantProperties properties;
    private final byte[] ephemeralSecret;
    private final SecureRandom random = new SecureRandom();

    public McpAuthSigner(AssistantProperties properties) {
        this.properties = properties;
        this.ephemeralSecret = new byte[32];
        this.random.nextBytes(this.ephemeralSecret);
    }

    public String signActor(long actorId) {
        if (actorId <= 0) {
            throw new IllegalArgumentException("actorId must be positive");
        }
        long epochSec = Instant.now().getEpochSecond();
        byte[] nonceBytes = new byte[8];
        random.nextBytes(nonceBytes);
        String nonce = HexFormat.of().formatHex(nonceBytes);
        String payload = actorId + "." + epochSec + "." + nonce;
        String sig = hmacBase64Url(payload);
        return payload + "." + sig;
    }

    public OptionalLong verifyActor(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return OptionalLong.empty();
        }
        String[] parts = headerValue.strip().split("\\.", -1);
        if (parts.length != 4) {
            return OptionalLong.empty();
        }
        long actorId;
        long epochSec;
        try {
            actorId = Long.parseLong(parts[0]);
            epochSec = Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            return OptionalLong.empty();
        }
        if (actorId <= 0) {
            return OptionalLong.empty();
        }
        String nonce = parts[2];
        if (!nonce.matches("[a-f0-9]{16}")) {
            return OptionalLong.empty();
        }
        long now = Instant.now().getEpochSecond();
        if (Math.abs(now - epochSec) > MAX_SKEW_SECONDS) {
            return OptionalLong.empty();
        }
        String expected = hmacBase64Url(parts[0] + "." + parts[1] + "." + nonce);
        byte[] expectedBytes = expected.getBytes(StandardCharsets.UTF_8);
        byte[] actualBytes = parts[3].getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expectedBytes, actualBytes)) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(actorId);
    }

    private String hmacBase64Url(String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(signingKey(), HMAC_ALGORITHM));
            byte[] raw = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to compute MCP HMAC signature", e);
        }
    }

    private byte[] signingKey() {
        String configured = properties.getMcp().getSharedSecret();
        if (configured != null && !configured.isBlank()) {
            try {
                return MessageDigest.getInstance("SHA-256")
                        .digest(configured.getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw new IllegalStateException("Unable to derive MCP shared secret key", e);
            }
        }
        return ephemeralSecret;
    }
}
