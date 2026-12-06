package com.hieu.edurepo.moderation;

/**
 * Thrown when content is rejected by the Global Content Moderation or Anti-Spam Engine.
 */
public class ModerationRejectedException extends RuntimeException {
    private final String decision;
    private final int riskScore;
    private final String reasonCode;
    private final long retryAfterSeconds;
    private final int httpStatus;

    public ModerationRejectedException(String message, String decision, int riskScore,
                                       String reasonCode, long retryAfterSeconds, int httpStatus) {
        super(message);
        this.decision = decision;
        this.riskScore = riskScore;
        this.reasonCode = reasonCode;
        this.retryAfterSeconds = Math.max(0L, retryAfterSeconds);
        this.httpStatus = httpStatus;
    }

    public String getDecision() { return decision; }
    public int getRiskScore() { return riskScore; }
    public String getReasonCode() { return reasonCode; }
    public long getRetryAfterSeconds() { return retryAfterSeconds; }
    public int getHttpStatus() { return httpStatus; }
}
