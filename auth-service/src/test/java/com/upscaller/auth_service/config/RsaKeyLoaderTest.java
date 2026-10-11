package com.upscaller.auth_service.config;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class RsaKeyLoaderTest {

    @TempDir
    Path dir;

    private JwtKeyProperties fileProps() {
        JwtKeyProperties p = new JwtKeyProperties();
        p.setPrivateKey(dir.resolve("jwt.pem").toString());
        p.setGenerateIfMissing(true);
        return p;
    }

    @Test
    void restartKeepsKeyAndKidSoOldTokensStayValid() throws Exception {
        RSAKey first = RsaKeyLoader.load(fileProps(), false);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(first.getKeyID()).build(),
                new JWTClaimsSet.Builder().subject("alice").build());
        jwt.sign(new RSASSASigner(first));

        RSAKey second = RsaKeyLoader.load(fileProps(), false); // "restart"

        assertEquals(first.getKeyID(), second.getKeyID());
        assertTrue(jwt.verify(new RSASSAVerifier(second.toRSAPublicKey())));
        assertTrue(Files.exists(dir.resolve("jwt.pem.pub")));
    }

    @Test
    void loadsInlinePemAndExplicitKid() throws Exception {
        RSAKey generated = RsaKeyLoader.load(fileProps(), false);
        JwtKeyProperties p = new JwtKeyProperties();
        p.setPrivateKey(Files.readString(dir.resolve("jwt.pem")));
        p.setPublicKey(Files.readString(dir.resolve("jwt.pem.pub")));
        p.setKeyId("my-kid");

        RSAKey loaded = RsaKeyLoader.load(p, false);

        assertEquals("my-kid", loaded.getKeyID());
        assertEquals(generated.toRSAPublicKey(), loaded.toRSAPublicKey());
    }

    @Test
    void missingKeyOutsideDevFailsFast() {
        assertThrows(IllegalStateException.class, () -> RsaKeyLoader.load(new JwtKeyProperties(), false));
    }

    @Test
    void missingKeyInDevGeneratesEphemeralKey() {
        RSAKey k = RsaKeyLoader.load(new JwtKeyProperties(), true);
        assertNotNull(k.getKeyID());
        assertTrue(k.isPrivate());
    }

    @Test
    void missingFileWithoutGenerateFlagFails() {
        JwtKeyProperties p = fileProps();
        p.setGenerateIfMissing(false);
        assertThrows(IllegalStateException.class, () -> RsaKeyLoader.load(p, false));
    }
}
