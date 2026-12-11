package org.hvtra.notificationservice.controller;

import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.notificationservice.service.NotificationSseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

/** The web-app marks the bell as connected only after a "connected" event, and needs heartbeats to stay open. */
class NotificationSseStreamTest {

    private final NotificationSseService service = new NotificationSseService();
    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new NotificationSseController(service))
            .build();

    @BeforeEach
    void authenticate() {
        InternalUserPrincipal principal =
                new InternalUserPrincipal("user-1", "cashier", "fixture-issuer", Set.of("SALE_STAFF"), "corr-1");
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void streamStartsWithAConnectedEvent() throws Exception {
        MockHttpServletResponse response = mockMvc
                .perform(get("/api/notifications/stream").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn().getResponse();

        assertThat(response.getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
        assertThat(response.getContentAsString()).startsWith("event:connected\ndata:ok\n\n");
    }

    @Test
    void heartbeatIsWrittenToOpenStreams() throws Exception {
        MockHttpServletResponse response = mockMvc
                .perform(get("/api/notifications/stream").accept(MediaType.TEXT_EVENT_STREAM))
                .andReturn().getResponse();

        service.sendHeartbeat();

        assertThat(response.getContentAsString()).contains(":heartbeat\n\n");
    }
}
