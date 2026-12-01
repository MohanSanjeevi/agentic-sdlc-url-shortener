package com.example.urlshortener.web;

import com.example.urlshortener.analytics.AnalyticsService;
import com.example.urlshortener.dto.Dtos.AnalyticsResponse;
import com.example.urlshortener.dto.Dtos.BulkCreateRequest;
import com.example.urlshortener.dto.Dtos.BulkCreateResponse;
import com.example.urlshortener.dto.Dtos.BulkItemResult;
import com.example.urlshortener.dto.Dtos.CreateUrlRequest;
import com.example.urlshortener.dto.Dtos.PageResponse;
import com.example.urlshortener.dto.Dtos.UpdateUrlRequest;
import com.example.urlshortener.dto.Dtos.UrlResponse;
import com.example.urlshortener.service.UrlService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/v1/urls")
public class UrlController {

    private final UrlService urlService;
    private final AnalyticsService analyticsService;

    public UrlController(UrlService urlService, AnalyticsService analyticsService) {
        this.urlService = urlService;
        this.analyticsService = analyticsService;
    }

    @PostMapping
    public Mono<ResponseEntity<UrlResponse>> create(@Valid @RequestBody CreateUrlRequest request) {
        return urlService.create(request)
                .map(r -> ResponseEntity.created(URI.create("/api/v1/urls/" + r.code())).body(r));
    }

    @PostMapping("/bulk")
    public Mono<BulkCreateResponse> bulkCreate(@Valid @RequestBody BulkCreateRequest request) {
        return Flux.fromIterable(request.items())
                .index()
                .concatMap(t -> {
                    int idx = t.getT1().intValue();
                    return urlService.create(t.getT2())
                            .map(r -> new BulkItemResult(idx, true, r, null))
                            .onErrorResume(e -> Mono.just(new BulkItemResult(idx, false, null, e.getMessage())));
                })
                .collectList()
                .map(UrlController::summarize);
    }

    @GetMapping
    public Mono<PageResponse<UrlResponse>> list(@RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        return urlService.list(page, size);
    }

    @GetMapping("/{code}")
    public Mono<UrlResponse> get(@PathVariable String code) {
        return urlService.get(code);
    }

    @PatchMapping("/{code}")
    public Mono<UrlResponse> update(@PathVariable String code, @Valid @RequestBody UpdateUrlRequest request) {
        return urlService.update(code, request);
    }

    @DeleteMapping("/{code}")
    public Mono<ResponseEntity<Void>> delete(@PathVariable String code) {
        return urlService.delete(code).thenReturn(ResponseEntity.noContent().<Void>build());
    }

    @GetMapping("/{code}/analytics")
    public Mono<AnalyticsResponse> analytics(@PathVariable String code,
                                             @RequestParam(defaultValue = "30") int days) {
        return analyticsService.analytics(code, days);
    }

    private static BulkCreateResponse summarize(List<BulkItemResult> results) {
        int ok = (int) results.stream().filter(BulkItemResult::success).count();
        return new BulkCreateResponse(ok, results.size() - ok, results);
    }
}
