package com.example.urlshortener;

import com.example.urlshortener.analytics.ClickEventBuffer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class UrlShortenerIntegrationTest {

    @Autowired
    WebTestClient client;

    @Autowired
    ClickEventBuffer clickBuffer;

    @Test
    void createRedirectAndAnalytics() {
        Map<?, ?> created = client.post().uri("/api/v1/urls")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("url", "https://spring.io/projects/spring-boot"))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(Map.class)
                .returnResult().getResponseBody();

        assertThat(created).isNotNull();
        String code = (String) created.get("code");
        assertThat(code).hasSize(7);

        client.get().uri("/" + code)
                .header(HttpHeaders.USER_AGENT, "Mozilla/5.0 (Windows NT 10.0) Chrome/120.0")
                .header(HttpHeaders.REFERER, "https://www.linkedin.com/feed")
                .exchange()
                .expectStatus().isFound()
                .expectHeader().valueEquals(HttpHeaders.LOCATION, "https://spring.io/projects/spring-boot");

        clickBuffer.flushAll().block(Duration.ofSeconds(5));

        client.get().uri("/api/v1/urls/" + code + "/analytics?days=7")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.lifetimeClicks").isEqualTo(1)
                .jsonPath("$.clicksInPeriod").isEqualTo(1)
                .jsonPath("$.uniqueVisitorsInPeriod").isEqualTo(1)
                .jsonPath("$.browsers[0].name").isEqualTo("Chrome")
                .jsonPath("$.topReferrers[0].name").isEqualTo("www.linkedin.com");
    }

    @Test
    void customAliasConflictAndValidation() {
        Map<String, Object> body = Map.of("url", "https://example.org", "customAlias", "my-alias");

        client.post().uri("/api/v1/urls").contentType(MediaType.APPLICATION_JSON).bodyValue(body)
                .exchange().expectStatus().isCreated();

        client.post().uri("/api/v1/urls").contentType(MediaType.APPLICATION_JSON).bodyValue(body)
                .exchange().expectStatus().isEqualTo(409);

        client.post().uri("/api/v1/urls").contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("url", "ftp://example.org"))
                .exchange().expectStatus().isBadRequest();
    }

    @Test
    void disabledAndUnknownLinks() {
        client.post().uri("/api/v1/urls").contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("url", "https://example.com", "customAlias", "to-disable"))
                .exchange().expectStatus().isCreated();

        client.patch().uri("/api/v1/urls/to-disable").contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("active", false))
                .exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.active").isEqualTo(false);

        client.get().uri("/to-disable").exchange().expectStatus().isEqualTo(410);
        client.get().uri("/doesNotExist").exchange().expectStatus().isNotFound();
    }
}
