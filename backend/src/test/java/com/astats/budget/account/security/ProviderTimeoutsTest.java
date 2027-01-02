package com.astats.budget.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.account.security.AccessProperties.LogoutStyle;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.web.client.ResourceAccessException;

/** A provider that accepts connections and never answers must not keep a sign-in waiting for long. */
class ProviderTimeoutsTest {

    private static final Duration PATIENCE = ProviderCalls.READ_TIMEOUT.plusSeconds(3);

    @Test
    @DisplayName("fetching the discovery document gives up after the read timeout")
    void discovery() throws IOException {
        try (ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Instant start = Instant.now();

            assertThatThrownBy(() -> OidcClientConfiguration.providerMetadata(
                            URI.create("http://localhost:" + silent.getLocalPort()), ObservationRegistry.NOOP))
                    .isInstanceOf(ResourceAccessException.class);

            assertThat(Duration.between(start, Instant.now()))
                    .isBetween(ProviderCalls.READ_TIMEOUT.minusMillis(100), PATIENCE);
        }
    }

    @Test
    @DisplayName("exchanging the code for tokens gives up after the read timeout")
    void tokens() throws IOException {
        try (ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            var registration = ClientRegistration.withClientRegistration(
                            TestAccess.registration(LogoutStyle.OIDC, "http://unused.test/keys"))
                    .tokenUri("http://localhost:" + silent.getLocalPort() + "/token")
                    .build();
            var exchange = new OAuth2AuthorizationExchange(
                    OAuth2AuthorizationRequest.authorizationCode()
                            .clientId("budget-web")
                            .authorizationUri("http://unused.test/authorize")
                            .redirectUri("http://unused.test/callback")
                            .state("state")
                            .build(),
                    OAuth2AuthorizationResponse.success("code")
                            .redirectUri("http://unused.test/callback")
                            .state("state")
                            .build());
            var client = new ProviderCalls().tokenClient(ObservationRegistry.NOOP);
            Instant start = Instant.now();

            assertThatThrownBy(() ->
                            client.getTokenResponse(new OAuth2AuthorizationCodeGrantRequest(registration, exchange)))
                    .hasRootCauseInstanceOf(IOException.class);

            assertThat(Duration.between(start, Instant.now()))
                    .isBetween(ProviderCalls.READ_TIMEOUT.minusMillis(100), PATIENCE);
        }
    }

    /** The image sets both properties (infra/docker/Dockerfile), because there is no setting in Spring Security. */
    @Test
    @DisplayName("fetching the provider's keys obeys the JVM's timeouts for HTTP connections")
    void keys() throws IOException {
        System.setProperty("sun.net.client.defaultReadTimeout", "300");
        try (ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            var registration =
                    TestAccess.registration(LogoutStyle.OIDC, "http://localhost:" + silent.getLocalPort() + "/keys");
            var decoder = new ProviderCalls()
                    .idTokenDecoderFactory(ObservationRegistry.NOOP)
                    .createDecoder(registration);
            Instant start = Instant.now();

            // {"alg":"RS256"} . {} . "sig": the keys are needed before anything else is checked
            assertThatThrownBy(() -> decoder.decode("eyJhbGciOiJSUzI1NiJ9.e30.c2ln"))
                    .hasStackTraceContaining("timed out");

            assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(3));
        } finally {
            System.clearProperty("sun.net.client.defaultReadTimeout");
        }
    }

    @Test
    @DisplayName("a discovery document of another issuer is refused")
    void otherIssuer() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/realm/.well-known/openid-configuration", exchange -> {
            byte[] body = "{\"issuer\":\"https://other.test\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            URI issuer = URI.create("http://localhost:" + server.getAddress().getPort() + "/realm");

            assertThatThrownBy(() -> OidcClientConfiguration.providerMetadata(issuer, ObservationRegistry.NOOP))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("issuer");
        } finally {
            server.stop(0);
        }
    }
}
