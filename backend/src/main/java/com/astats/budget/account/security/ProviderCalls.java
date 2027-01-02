package com.astats.budget.account.security;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.web.client.RestClient;

/**
 * Makes the calls to the identity provider visible in traces, and ends them if it doesn't answer. Spring Security
 * doesn't let us replace the HTTP client that fetches the provider's keys. Rather than copying its token validation, that
 * call is observed from outside (ADR 0023), and its timeouts are those of the JVM, set in the image (ADR 0024).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ProviderCalls {

    /** A person is waiting: better an error and another try than a page that loads for half a minute. */
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);

    static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    /** For our own calls to the provider. */
    static RestClient.Builder http(ObservationRegistry observations) {
        var requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
        requests.setReadTimeout(READ_TIMEOUT);
        return RestClient.builder().requestFactory(requests).observationRegistry(observations);
    }

    /** Exchanges the code for tokens. As Spring Security's default client, but observed. */
    @Bean
    OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenClient(ObservationRegistry observations) {
        var errors = new OAuth2ErrorResponseErrorHandler();
        var client = new RestClientAuthorizationCodeTokenResponseClient();
        client.setRestClient(http(observations)
                .configureMessageConverters(converters -> {
                    converters.addCustomConverter(new FormHttpMessageConverter());
                    converters.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter());
                })
                .defaultStatusHandler(
                        HttpStatusCode::isError,
                        (request, response) -> errors.handleError(request.getURI(), request.getMethod(), response))
                .build());
        return client;
    }

    /** Validates ID tokens as Spring Security does by default, which includes fetching the provider's keys. */
    @Bean
    JwtDecoderFactory<ClientRegistration> idTokenDecoderFactory(ObservationRegistry observations) {
        var factory = new OidcIdTokenDecoderFactory();
        return registration -> {
            JwtDecoder decoder = factory.createDecoder(registration);
            return token -> observe("budget.oidc.verify-id-token", observations, () -> decoder.decode(token));
        };
    }

    static <T> T observe(String name, ObservationRegistry observations, Supplier<T> call) {
        return Observation.createNotStarted(name, observations).observe(call);
    }
}
