package com.ticketledger.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import jakarta.servlet.ServletException;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.ticketledger.service.context.BookingRequestContext;
import com.ticketledger.service.context.LogId;

class RequestIdFilterTest {

    private final BookingRequestContext requestContext = mock();
    private final RequestIdFilter filter = new RequestIdFilter(requestContext);

    @Test
    void nextWorkOfTheSameThreadDoesNotSeeTheIdAlsoAfterAFailure() throws Exception {
        when(requestContext.getRequestId()).thenReturn("first", "second");
        List<String> seen = new ArrayList<>();

        assertThatThrownBy(() -> filter.doFilter(
                        new MockHttpServletRequest(), new MockHttpServletResponse(), (request, response) -> {
                            seen.add(MDC.get(LogId.KEY));
                            throw new ServletException("Broken");
                        }))
                .hasMessage("Broken");
        assertThat(MDC.get(LogId.KEY)).isNull();
        filter.doFilter(
                new MockHttpServletRequest(),
                new MockHttpServletResponse(),
                (request, response) -> seen.add(MDC.get(LogId.KEY)));

        assertThat(seen).containsExactly("first", "second");
        assertThat(MDC.get(LogId.KEY)).isNull();
    }
}
