package com.astats.budget.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.account.security.AccessProperties.LogoutStyle;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/** SEC-A13: Spring's decoder, set up from our client registration, against crafted ID tokens. */
class IdTokenValidationTest {

    private static HttpServer jwks;
    private static RSAKey key;
    private static JwtDecoder decoder;

    @BeforeAll
    static void startKeyServer() throws IOException, JOSEException {
        key = new RSAKeyGenerator(2048).keyID("test").generate();
        byte[] keys = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        jwks = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        jwks.createContext("/jwks", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, keys.length);
            try (var body = exchange.getResponseBody()) {
                body.write(keys);
            }
        });
        jwks.start();
        String uri = "http://localhost:" + jwks.getAddress().getPort() + "/jwks";
        decoder = new ProviderCalls()
                .idTokenDecoderFactory(ObservationRegistry.NOOP)
                .createDecoder(TestAccess.registration(LogoutStyle.OIDC, uri));
    }

    @AfterAll
    static void stopKeyServer() {
        jwks.stop(0);
    }

    @Test
    @DisplayName("a correct token is accepted (so the rejections below have the reason they claim)")
    void valid() throws JOSEException {
        assertThat(decoder.decode(signed(key, claims -> claims)).getSubject()).isEqualTo("alice");
    }

    @Test
    @DisplayName("a token for another client is rejected")
    void wrongAudience() throws JOSEException {
        assertRejected(signed(key, claims -> claims.audience("another-client")), "aud");
    }

    @Test
    @DisplayName("a token of another issuer is rejected")
    void wrongIssuer() throws JOSEException {
        assertRejected(signed(key, claims -> claims.issuer("https://evil.test")), "iss");
    }

    @Test
    @DisplayName("an expired token is rejected")
    void expired() throws JOSEException {
        Instant now = Instant.now();
        assertRejected(
                signed(
                        key,
                        claims -> claims.issueTime(Date.from(now.minusSeconds(7200)))
                                .expirationTime(Date.from(now.minusSeconds(3600)))),
                "exp");
    }

    @Test
    @DisplayName("a token signed with another key is rejected, even with the right key id")
    void wrongSignature() throws JOSEException {
        RSAKey forged = new RSAKeyGenerator(2048).keyID("test").generate();
        assertRejected(signed(forged, claims -> claims), "signature");
    }

    @Test
    @DisplayName("an unsigned token is rejected")
    void unsigned() {
        assertRejected(new PlainJWT(claims(claims -> claims)).serialize(), "algorithm");
    }

    private static void assertRejected(String token, String reason) {
        assertThatThrownBy(() -> decoder.decode(token))
                .isInstanceOf(JwtException.class)
                .hasMessageContaining(reason);
    }

    private static String signed(RSAKey signingKey, UnaryOperator<JWTClaimsSet.Builder> change) throws JOSEException {
        var header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build();
        var jwt = new SignedJWT(header, claims(change));
        jwt.sign(new RSASSASigner(signingKey));
        return jwt.serialize();
    }

    private static JWTClaimsSet claims(UnaryOperator<JWTClaimsSet.Builder> change) {
        Instant now = Instant.now();
        return change.apply(new JWTClaimsSet.Builder()
                        .issuer(TestAccess.ISSUER)
                        .subject("alice")
                        .audience("budget-web")
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plusSeconds(300))))
                .build();
    }
}
