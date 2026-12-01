package com.example.urlshortener.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** Request / response payloads for the public API. */
public final class Dtos {

    private Dtos() {
    }

    public record CreateUrlRequest(
            @NotBlank(message = "url is required")
            @Size(max = 2048, message = "url must be at most 2048 characters")
            String url,

            @Size(min = 3, max = 32, message = "customAlias must be 3-32 characters")
            String customAlias,

            @Positive(message = "ttlSeconds must be positive")
            Long ttlSeconds,

            OffsetDateTime expiresAt) {
    }

    public record UpdateUrlRequest(
            @Size(max = 2048, message = "url must be at most 2048 characters")
            String url,
            Boolean active,
            OffsetDateTime expiresAt,
            Boolean removeExpiry) {
    }

    public record BulkCreateRequest(
            @NotEmpty(message = "items must not be empty")
            @Size(max = 100, message = "at most 100 items per bulk request")
            List<@Valid CreateUrlRequest> items) {
    }

    public record UrlResponse(
            String code,
            String shortUrl,
            String originalUrl,
            boolean customAlias,
            boolean active,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            OffsetDateTime expiresAt,
            long clickCount,
            OffsetDateTime lastAccessedAt) {
    }

    public record BulkItemResult(int index, boolean success, UrlResponse result, String error) {
    }

    public record BulkCreateResponse(int succeeded, int failed, List<BulkItemResult> results) {
    }

    public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {
    }

    public record DailyCount(LocalDate date, long clicks) {
    }

    public record NamedCount(String name, long clicks) {
    }

    public record AnalyticsResponse(
            String code,
            String originalUrl,
            long lifetimeClicks,
            OffsetDateTime lastAccessedAt,
            int periodDays,
            OffsetDateTime from,
            OffsetDateTime to,
            long clicksInPeriod,
            long uniqueVisitorsInPeriod,
            List<DailyCount> clicksByDay,
            List<NamedCount> topReferrers,
            List<NamedCount> browsers,
            List<NamedCount> operatingSystems,
            List<NamedCount> devices) {
    }
}
