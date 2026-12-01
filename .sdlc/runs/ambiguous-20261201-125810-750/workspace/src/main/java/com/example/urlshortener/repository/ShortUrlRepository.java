package com.example.urlshortener.repository;

import com.example.urlshortener.domain.ShortUrl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.OffsetDateTime;

public interface ShortUrlRepository extends ReactiveCrudRepository<ShortUrl, Long> {

    Mono<ShortUrl> findByCode(String code);

    Mono<Boolean> existsByCode(String code);

    Flux<ShortUrl> findAllBy(Pageable pageable);

    @Modifying
    @Query("DELETE FROM short_url WHERE code = :code")
    Mono<Integer> deleteByCode(@Param("code") String code);

    @Modifying
    @Query("UPDATE short_url SET click_count = click_count + :delta, last_accessed_at = :ts WHERE code = :code")
    Mono<Integer> incrementClicks(@Param("code") String code,
                                  @Param("delta") long delta,
                                  @Param("ts") OffsetDateTime ts);
}
