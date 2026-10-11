package com.upscaller.auth_service.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT signing key configuration ({@code auth.jwt.*}, env AUTH_JWT_*).
 * Keys can be given inline as PEM text or as a file path (optionally prefixed with {@code file:}).
 */
@ConfigurationProperties(prefix = "auth.jwt")
public class JwtKeyProperties {

    /** PKCS#8 PEM private key (text or path). Env: AUTH_JWT_PRIVATE_KEY. */
    private String privateKey;
    /** X.509 PEM public key (text or path); derived from the private key when absent. Env: AUTH_JWT_PUBLIC_KEY. */
    private String publicKey;
    /** Stable key id; defaults to the RFC 7638 thumbprint of the public key. */
    private String keyId;
    /** Generate and persist a key pair at the configured file paths when they do not exist yet. */
    private boolean generateIfMissing = false;
    private String issuer = "http://localhost:8081";
    private long expiresInSeconds = 3600;

    public String getPrivateKey() { return privateKey; }
    public void setPrivateKey(String privateKey) { this.privateKey = privateKey; }
    public String getPublicKey() { return publicKey; }
    public void setPublicKey(String publicKey) { this.publicKey = publicKey; }
    public String getKeyId() { return keyId; }
    public void setKeyId(String keyId) { this.keyId = keyId; }
    public boolean isGenerateIfMissing() { return generateIfMissing; }
    public void setGenerateIfMissing(boolean generateIfMissing) { this.generateIfMissing = generateIfMissing; }
    public String getIssuer() { return issuer; }
    public void setIssuer(String issuer) { this.issuer = issuer; }
    public long getExpiresInSeconds() { return expiresInSeconds; }
    public void setExpiresInSeconds(long expiresInSeconds) { this.expiresInSeconds = expiresInSeconds; }
}
