package com.example.urlshortener.util;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.exception.ApiException;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

@Component
public class UrlValidator {

    private final String ownHost;

    public UrlValidator(AppProperties props) {
        String host;
        try {
            host = URI.create(props.normalizedBaseUrl()).getHost();
        } catch (IllegalArgumentException e) {
            host = null;
        }
        this.ownHost = host == null ? null : host.toLowerCase(Locale.ROOT);
    }

    /** Validates and returns a trimmed URL; throws 400 for anything unusable. */
    public String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.badRequest("url is required");
        }
        String trimmed = raw.trim();
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            throw ApiException.badRequest("Invalid URL: " + e.getReason());
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw ApiException.badRequest("Only http and https URLs are allowed");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw ApiException.badRequest("URL must contain a valid host");
        }
        // Prevent redirect loops: never shorten a link that points back at this service.
        if (ownHost != null && host.toLowerCase(Locale.ROOT).equals(ownHost)
                && !"localhost".equals(ownHost)) {
            throw ApiException.badRequest("Cannot shorten a URL that points to this service");
        }
        return trimmed;
    }
}
