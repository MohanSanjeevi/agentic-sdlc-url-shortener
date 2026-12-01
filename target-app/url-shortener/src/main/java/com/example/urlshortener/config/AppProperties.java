package com.example.urlshortener.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        @DefaultValue("http://localhost:8080") String baseUrl,
        @DefaultValue("7") int codeLength,
        @DefaultValue("302") int redirectStatus,
        @DefaultValue("3s") Duration dbTimeout,
        @DefaultValue RateLimit rateLimit,
        @DefaultValue Cache cache,
        @DefaultValue Analytics analytics) {

    public record RateLimit(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("30") int writePerMinute,
            @DefaultValue("120") int readPerMinute,
            @DefaultValue("300") int redirectPerMinute) {
    }

    public record Cache(
            @DefaultValue("10000") long maxSize,
            @DefaultValue("10m") Duration ttl) {
    }

    public record Analytics(
            @DefaultValue("10000") int queueCapacity,
            @DefaultValue("500") int batchSize,
            @DefaultValue("1s") Duration flushInterval,
            @DefaultValue("change-me-in-production") String ipSalt) {
    }

    /** Base URL without a trailing slash. */
    public String normalizedBaseUrl() {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
