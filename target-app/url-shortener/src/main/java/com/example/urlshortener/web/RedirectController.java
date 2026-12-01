package com.example.urlshortener.web;

import com.example.urlshortener.analytics.ClickEventBuffer;
import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.service.UrlService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.util.Map;

@RestController
public class RedirectController {

    private final UrlService urlService;
    private final ClickEventBuffer clickBuffer;
    private final HttpStatus redirectStatus;
    private final String baseUrl;

    public RedirectController(UrlService urlService, ClickEventBuffer clickBuffer, AppProperties props) {
        this.urlService = urlService;
        this.clickBuffer = clickBuffer;
        this.redirectStatus = props.redirectStatus() == 301 ? HttpStatus.MOVED_PERMANENTLY : HttpStatus.FOUND;
        this.baseUrl = props.normalizedBaseUrl();
    }

    /** The hot path: cache lookup -> enqueue click (non-blocking) -> 302. */
    @GetMapping("/{code:[A-Za-z0-9_-]{3,32}}")
    public Mono<ResponseEntity<Void>> redirect(@PathVariable String code, ServerHttpRequest request) {
        return urlService.resolve(code).map(target -> {
            clickBuffer.record(code, request);
            return ResponseEntity.status(redirectStatus)
                    .location(URI.create(target))
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .<Void>build();
        });
    }

    @GetMapping("/")
    public Map<String, Object> home() {
        return Map.of(
                "service", "url-shortener",
                "create", "POST " + baseUrl + "/api/v1/urls",
                "list", "GET " + baseUrl + "/api/v1/urls",
                "health", "GET " + baseUrl + "/actuator/health");
    }
}
