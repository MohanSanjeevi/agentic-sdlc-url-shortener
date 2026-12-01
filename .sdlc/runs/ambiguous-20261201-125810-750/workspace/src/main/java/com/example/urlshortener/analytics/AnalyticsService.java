package com.example.urlshortener.analytics;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.domain.ShortUrl;
import com.example.urlshortener.dto.Dtos.AnalyticsResponse;
import com.example.urlshortener.dto.Dtos.DailyCount;
import com.example.urlshortener.dto.Dtos.NamedCount;
import com.example.urlshortener.exception.ApiException;
import com.example.urlshortener.service.UrlService;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Service
public class AnalyticsService {

    private static final String WHERE = " FROM click_event WHERE code = :code AND clicked_at >= :from ";

    private final DatabaseClient db;
    private final UrlService urlService;
    private final AppProperties props;

    public AnalyticsService(DatabaseClient db, UrlService urlService, AppProperties props) {
        this.db = db;
        this.urlService = urlService;
        this.props = props;
    }

    public Mono<AnalyticsResponse> analytics(String code, int days) {
        if (days < 1 || days > 365) {
            return Mono.error(ApiException.badRequest("days must be between 1 and 365"));
        }
        return urlService.findOrThrow(code).flatMap(url -> build(url, days)).timeout(props.dbTimeout());
    }

    private Mono<AnalyticsResponse> build(ShortUrl url, int days) {
        String code = url.getCode();
        OffsetDateTime to = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime from = to.minusDays(days);

        Mono<Long> total = single("SELECT COUNT(*) AS c" + WHERE, code, from);
        Mono<Long> unique = single("SELECT COUNT(DISTINCT ip_hash) AS c" + WHERE, code, from);
        Mono<List<DailyCount>> byDay = db.sql("SELECT CAST(clicked_at AS DATE) AS d, COUNT(*) AS c" + WHERE
                        + "GROUP BY CAST(clicked_at AS DATE) ORDER BY d")
                .bind("code", code)
                .bind("from", from)
                .map((row, md) -> new DailyCount(row.get("d", LocalDate.class), toLong(row.get("c"))))
                .all()
                .collectList();

        return Mono.zip(total, unique, byDay,
                        top("referrer", "Direct", code, from),
                        top("browser", "Unknown", code, from),
                        top("os", "Unknown", code, from),
                        top("device_type", "Unknown", code, from))
                .map(t -> new AnalyticsResponse(
                        code,
                        url.getOriginalUrl(),
                        url.getClickCount(),
                        url.getLastAccessedAt(),
                        days,
                        from,
                        to,
                        t.getT1(),
                        t.getT2(),
                        t.getT3(),
                        t.getT4(),
                        t.getT5(),
                        t.getT6(),
                        t.getT7()));
    }

    private Mono<Long> single(String sql, String code, OffsetDateTime from) {
        return db.sql(sql)
                .bind("code", code)
                .bind("from", from)
                .map((row, md) -> toLong(row.get("c")))
                .one()
                .defaultIfEmpty(0L);
    }

    /** column is always one of our own constants, never user input. */
    private Mono<List<NamedCount>> top(String column, String fallback, String code, OffsetDateTime from) {
        String key = "COALESCE(" + column + ", '" + fallback + "')";
        String sql = "SELECT " + key + " AS k, COUNT(*) AS c" + WHERE
                + "GROUP BY " + key + " ORDER BY c DESC LIMIT 10";
        return db.sql(sql)
                .bind("code", code)
                .bind("from", from)
                .map((row, md) -> new NamedCount(row.get("k", String.class), toLong(row.get("c"))))
                .all()
                .collectList();
    }

    private static long toLong(Object v) {
        return v == null ? 0L : ((Number) v).longValue();
    }
}
