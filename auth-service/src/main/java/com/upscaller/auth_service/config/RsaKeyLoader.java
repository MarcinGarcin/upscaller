package com.upscaller.auth_service.config;

import com.nimbusds.jose.jwk.RSAKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** Builds the persistent RSA signing key from configuration. */
public final class RsaKeyLoader {

    private static final Logger log = LoggerFactory.getLogger(RsaKeyLoader.class);

    private RsaKeyLoader() {
    }

    /**
     * @param devMode when true and no key is configured, an ephemeral key is generated (tokens are invalidated on restart)
     */
    public static RSAKey load(JwtKeyProperties props, boolean devMode) {
        try {
            String priv = blankToNull(props.getPrivateKey());
            String pub = blankToNull(props.getPublicKey());

            if (priv != null && props.isGenerateIfMissing() && isPath(priv) && !Files.exists(toPath(priv))) {
                generateAndStore(toPath(priv), pub != null && isPath(pub) ? toPath(pub) : null);
            }

            if (priv != null) {
                RSAPrivateKey privateKey = parsePrivate(readPem(priv));
                RSAPublicKey publicKey = pub != null ? parsePublic(readPem(pub)) : derivePublic(privateKey);
                return build(publicKey, privateKey, props.getKeyId());
            }

            if (!devMode) {
                throw new IllegalStateException("No JWT signing key configured. Set AUTH_JWT_PRIVATE_KEY "
                        + "(PEM or file path) and optionally AUTH_JWT_PUBLIC_KEY / AUTH_JWT_KEY_ID, "
                        + "or run with the 'dev' profile to use an ephemeral key.");
            }
            log.warn("No auth.jwt.private-key configured: generating an EPHEMERAL RSA key (dev profile). "
                    + "Issued tokens become invalid when the service restarts.");
            KeyPair kp = generate();
            return build((RSAPublicKey) kp.getPublic(), (RSAPrivateKey) kp.getPrivate(), props.getKeyId());
        } catch (IOException | java.security.GeneralSecurityException e) {
            throw new IllegalStateException("Cannot load JWT signing key: " + e.getMessage(), e);
        }
    }

    private static RSAKey build(RSAPublicKey pub, RSAPrivateKey priv, String kid) {
        RSAKey.Builder b = new RSAKey.Builder(pub).privateKey(priv);
        if (kid != null && !kid.isBlank()) {
            b.keyID(kid);
        } else {
            try {
                b.keyID(new RSAKey.Builder(pub).build().computeThumbprint().toString());
            } catch (com.nimbusds.jose.JOSEException e) {
                throw new IllegalStateException(e);
            }
        }
        return b.build();
    }

    static KeyPair generate() throws java.security.NoSuchAlgorithmException {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        return g.generateKeyPair();
    }

    private static void generateAndStore(Path privPath, Path pubPath) throws IOException, java.security.GeneralSecurityException {
        KeyPair kp = generate();
        write(privPath, pem("PRIVATE KEY", kp.getPrivate().getEncoded()), true);
        if (pubPath == null) {
            pubPath = privPath.resolveSibling(privPath.getFileName() + ".pub");
        }
        write(pubPath, pem("PUBLIC KEY", kp.getPublic().getEncoded()), false);
        log.info("Generated new JWT signing key pair at {}", privPath);
    }

    private static void write(Path p, String content, boolean secret) throws IOException {
        if (p.getParent() != null) {
            Files.createDirectories(p.getParent());
        }
        Files.writeString(p, content, StandardCharsets.UTF_8);
        if (secret) {
            try {
                Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
                // non-POSIX file system
            }
        }
    }

    static String pem(String type, byte[] der) {
        String b64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der);
        return "-----BEGIN " + type + "-----\n" + b64 + "\n-----END " + type + "-----\n";
    }

    private static boolean isPath(String v) {
        return !v.contains("-----BEGIN");
    }

    private static Path toPath(String v) {
        return Paths.get(v.startsWith("file:") ? v.substring(5) : v);
    }

    private static String readPem(String v) throws IOException {
        return isPath(v) ? Files.readString(toPath(v), StandardCharsets.UTF_8) : v.replace("\\n", "\n");
    }

    private static byte[] der(String pem) {
        String body = pem.replaceAll("-----(BEGIN|END)[A-Z ]+-----", "").replaceAll("\\s", "");
        return Base64.getDecoder().decode(body);
    }

    private static RSAPrivateKey parsePrivate(String pem) throws java.security.GeneralSecurityException {
        if (pem.contains("BEGIN RSA PRIVATE KEY")) {
            throw new IllegalArgumentException("PKCS#1 keys are not supported; convert with: "
                    + "openssl pkcs8 -topk8 -nocrypt -in key.pem -out key-pkcs8.pem");
        }
        return (RSAPrivateKey) KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der(pem)));
    }

    private static RSAPublicKey parsePublic(String pem) throws java.security.GeneralSecurityException {
        return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der(pem)));
    }

    private static RSAPublicKey derivePublic(RSAPrivateKey priv) throws java.security.GeneralSecurityException {
        if (!(priv instanceof RSAPrivateCrtKey crt)) {
            throw new IllegalArgumentException("auth.jwt.public-key is required for non-CRT private keys");
        }
        return (RSAPublicKey) KeyFactory.getInstance("RSA")
                .generatePublic(new RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
