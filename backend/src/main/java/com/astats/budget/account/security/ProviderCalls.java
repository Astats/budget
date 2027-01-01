package com.astats.budget.account.security;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatusCode;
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
 * Makes the calls to the identity provider visible in traces. Spring Security makes three, and lets us replace the
 * HTTP client of only one. The others are observed from outside, rather than copying its token validation (ADR 0023).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ProviderCalls {

    /** Exchanges the code for tokens. As Spring Security's default client, but observed. */
    @Bean
    OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenClient(ObservationRegistry observations) {
        var errors = new OAuth2ErrorResponseErrorHandler();
        var client = new RestClientAuthorizationCodeTokenResponseClient();
        client.setRestClient(RestClient.builder()
                .observationRegistry(observations)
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
