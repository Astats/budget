package com.astats.budget.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.shared.UnprocessableEntityException;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;

/** With a real connection: ExportIT. */
class BrokenResponseResolverTest {

    private final MockHttpServletResponse response = new MockHttpServletResponse();

    static Stream<Exception> failures() {
        return Stream.of(
                new IllegalStateException("bug"),
                new UnprocessableEntityException("some-rule"),
                new AsyncRequestTimeoutException());
    }

    @DisplayName("once the response has begun, no failure ends it normally")
    @ParameterizedTest
    @MethodSource("failures")
    void begun(Exception failure) {
        response.setCommitted(true);

        assertThatThrownBy(() -> resolve(failure)).hasCause(failure);
    }

    @DisplayName("before that, failures become problems as usual")
    @ParameterizedTest
    @MethodSource("failures")
    void notBegun(Exception failure) {
        assertThat(resolve(failure)).isNull();
    }

    @Test
    @DisplayName("a client that has gone is not an error of the server")
    void clientGone() {
        response.setCommitted(true);

        assertThat(resolve(new AsyncRequestNotUsableException("broken pipe"))).isNull();
    }

    private Object resolve(Exception failure) {
        return new BrokenResponseResolver().resolveException(new MockHttpServletRequest(), response, null, failure);
    }
}
