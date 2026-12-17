package org.hvtra.commonservice.common_core.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RequestLoggingFilterTest {

    private final RequestLoggingFilter filter = filter();

    @Test
    void streamedBodyReachesClientWhenFlushedAndHasNoContentLength() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/notifications/stream");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> seenByClientDuringChain = new AtomicReference<>();

        FilterChain sseHandler = (req, res) -> {
            res.setContentType("text/event-stream");
            res.getOutputStream().write("event:connected\ndata:ok\n\n".getBytes(StandardCharsets.UTF_8));
            res.flushBuffer();
            seenByClientDuringChain.set(response.getContentAsString());
        };
        filter.doFilter(request, response, sseHandler);

        assertThat(seenByClientDuringChain.get()).isEqualTo("event:connected\ndata:ok\n\n");
        assertThat(response.getHeader("Content-Length")).isNull();
        assertThat(response.getHeader("X-Request-ID")).isNotBlank();
    }

    @Test
    void jsonBodyIsStillWrittenAndRequestBodyStillReadable() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/orders");
        request.setContentType("application/json");
        request.setContent("{\"a\":1}".getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {
            req.getInputStream().readAllBytes();
            ((HttpServletResponse) res).setStatus(201);
            res.getWriter().write("{\"ok\":true}");
        });

        assertThat(response.getStatus()).isEqualTo(201);
        assertThat(response.getContentAsString()).isEqualTo("{\"ok\":true}");
    }

    private static RequestLoggingFilter filter() {
        RequestLoggingFilter f = new RequestLoggingFilter(new LoggingProperties());
        ReflectionTestUtils.setField(f, "serviceName", "test");
        return f;
    }
}
