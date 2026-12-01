package com.example.urlshortener.domain;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.OffsetDateTime;

@Table("click_event")
public class ClickEvent {

    @Id
    private Long id;

    @Column("code")
    private String code;

    @Column("clicked_at")
    private OffsetDateTime clickedAt;

    /** Salted SHA-256 of the client IP: lets us count unique visitors without storing raw IPs. */
    @Column("ip_hash")
    private String ipHash;

    /** Referrer host only (e.g. "www.linkedin.com"), null when direct. */
    @Column("referrer")
    private String referrer;

    @Column("browser")
    private String browser;

    @Column("os")
    private String os;

    @Column("device_type")
    private String deviceType;

    public ClickEvent() {
    }

    public ClickEvent(String code, OffsetDateTime clickedAt, String ipHash, String referrer,
                      String browser, String os, String deviceType) {
        this.code = code;
        this.clickedAt = clickedAt;
        this.ipHash = ipHash;
        this.referrer = referrer;
        this.browser = browser;
        this.os = os;
        this.deviceType = deviceType;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public OffsetDateTime getClickedAt() { return clickedAt; }
    public void setClickedAt(OffsetDateTime clickedAt) { this.clickedAt = clickedAt; }
    public String getIpHash() { return ipHash; }
    public void setIpHash(String ipHash) { this.ipHash = ipHash; }
    public String getReferrer() { return referrer; }
    public void setReferrer(String referrer) { this.referrer = referrer; }
    public String getBrowser() { return browser; }
    public void setBrowser(String browser) { this.browser = browser; }
    public String getOs() { return os; }
    public void setOs(String os) { this.os = os; }
    public String getDeviceType() { return deviceType; }
    public void setDeviceType(String deviceType) { this.deviceType = deviceType; }
}
