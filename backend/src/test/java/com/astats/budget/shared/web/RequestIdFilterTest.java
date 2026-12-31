package com.astats.budget.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

    @Test
    @DisplayName("a request that continues asynchronously keeps its id, also in the log")
    void asynchronous() throws ServletException, IOException {
        var filter = new RequestIdFilter();
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        List<String> logged = new ArrayList<>();

        for (DispatcherType type : List.of(DispatcherType.REQUEST, DispatcherType.ASYNC)) {
            request.setDispatcherType(type);
            filter.doFilter(request, response, (req, res) -> logged.add(MDC.get(RequestIdFilter.MDC_KEY)));
        }

        String id = response.getHeader(RequestIdFilter.HEADER);
        assertThat(id).isNotNull();
        assertThat(logged).containsExactly(id, id);
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }
}
