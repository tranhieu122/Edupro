package com.hieu.edurepo.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Cấu hình trừu tượng hóa tầng lưu trữ tệp (mặc định {@code local}, sẵn sàng mở rộng sang S3/MinIO).
 * Không di chuyển hay xóa tệp hiện có trong thư mục upload cục bộ.
 */
@Component
@ConfigurationProperties(prefix = "app.storage")
public class StorageProperties {

    /** Nhà cung cấp lưu trữ: {@code local} (mặc định) hoặc {@code s3} (S3/MinIO-compatible). */
    private String provider = "local";
    private String s3Endpoint = "";
    private String s3Bucket = "";
    private String s3Region = "ap-southeast-1";
    private String s3KeyPrefix = "documents/";

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider == null || provider.isBlank() ? "local" : provider.trim().toLowerCase();
    }

    public String getS3Endpoint() {
        return s3Endpoint;
    }

    public void setS3Endpoint(String s3Endpoint) {
        this.s3Endpoint = s3Endpoint == null ? "" : s3Endpoint.trim();
    }

    public String getS3Bucket() {
        return s3Bucket;
    }

    public void setS3Bucket(String s3Bucket) {
        this.s3Bucket = s3Bucket == null ? "" : s3Bucket.trim();
    }

    public String getS3Region() {
        return s3Region;
    }

    public void setS3Region(String s3Region) {
        this.s3Region = s3Region == null || s3Region.isBlank() ? "ap-southeast-1" : s3Region.trim();
    }

    public String getS3KeyPrefix() {
        return s3KeyPrefix;
    }

    public void setS3KeyPrefix(String s3KeyPrefix) {
        this.s3KeyPrefix = s3KeyPrefix == null ? "" : s3KeyPrefix.trim();
    }

    public boolean isS3Configured() {
        return "s3".equalsIgnoreCase(provider) && !s3Bucket.isBlank() && !s3Endpoint.isBlank();
    }
}
