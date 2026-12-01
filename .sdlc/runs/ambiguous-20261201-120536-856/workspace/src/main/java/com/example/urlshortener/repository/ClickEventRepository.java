package com.example.urlshortener.repository;

import com.example.urlshortener.domain.ClickEvent;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Mono;

public interface ClickEventRepository extends ReactiveCrudRepository<ClickEvent, Long> {

    @Modifying
    @Query("DELETE FROM click_event WHERE code = :code")
    Mono<Integer> deleteByCode(@Param("code") String code);
}
