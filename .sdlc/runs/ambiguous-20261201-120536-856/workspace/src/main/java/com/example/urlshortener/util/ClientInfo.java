package com.example.urlshortener.util;

import org.springframework.http.server.reactive.ServerHttpRequest;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/** Helpers to extract client details from a request. */
public final class ClientInfo {

    private ClientInfo() {
    }

    public record Agent(String browser, String os, String deviceType) {
    }

    public static String clientIp(ServerHttpRequest request) {
        String xff = request.getHeaders().getFirst("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        String realIp = request.getHeaders().getFirst("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        InetSocketAddress remote = request.getRemoteAddress();
        if (remote != null && remote.getAddress() != null) {
            return remote.getAddress().getHostAddress();
        }
        return "unknown";
    }

    public static String hashIp(String ip, String salt) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((salt + ":" + ip).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Returns only the referrer host (keeps analytics groupable and avoids storing full URLs). */
    public static String referrerHost(String referer) {
        if (referer == null || referer.isBlank()) {
            return null;
        }
        try {
            String host = URI.create(referer.trim()).getHost();
            if (host != null) {
                return truncate(host.toLowerCase(Locale.ROOT), 255);
            }
        } catch (IllegalArgumentException ignored) {
            // fall through
        }
        return truncate(referer.trim(), 255);
    }

    /** Lightweight user-agent classification; good enough for dashboards, no extra dependency. */
    public static Agent parseUserAgent(String ua) {
        if (ua == null || ua.isBlank()) {
            return new Agent("Unknown", "Unknown", "Unknown");
        }
        String s = ua.toLowerCase(Locale.ROOT);

        String browser;
        if (s.contains("postman")) browser = "Postman";
        else if (s.startsWith("curl")) browser = "curl";
        else if (s.contains("edg/")) browser = "Edge";
        else if (s.contains("opr/") || s.contains("opera")) browser = "Opera";
        else if (s.contains("chrome/") || s.contains("crios/")) browser = "Chrome";
        else if (s.contains("firefox/") || s.contains("fxios/")) browser = "Firefox";
        else if (s.contains("safari/")) browser = "Safari";
        else browser = "Other";

        String os;
        if (s.contains("windows")) os = "Windows";
        else if (s.contains("android")) os = "Android";
        else if (s.contains("iphone") || s.contains("ipad") || s.contains("ios")) os = "iOS";
        else if (s.contains("mac os x") || s.contains("macintosh")) os = "macOS";
        else if (s.contains("linux")) os = "Linux";
        else os = "Other";

        String device;
        if (s.contains("bot") || s.contains("crawler") || s.contains("spider")) device = "Bot";
        else if (s.contains("ipad") || s.contains("tablet")) device = "Tablet";
        else if (s.contains("mobi") || s.contains("iphone") || s.contains("android")) device = "Mobile";
        else if (browser.equals("Postman") || browser.equals("curl")) device = "API Client";
        else device = "Desktop";

        return new Agent(browser, os, device);
    }

    private static String truncate(String v, int max) {
        return v.length() <= max ? v : v.substring(0, max);
    }
}
