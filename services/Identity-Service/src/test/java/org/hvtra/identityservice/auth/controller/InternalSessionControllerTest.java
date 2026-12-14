package org.hvtra.identityservice.auth.controller;

import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.identityservice.auth.model.WebSessionModels.ResolvedSession;
import org.hvtra.identityservice.auth.service.WebSessionException;
import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.hvtra.identityservice.auth.service.WebSessionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("InternalSessionController Unit Tests")
class InternalSessionControllerTest {

    private static final String RESOLVE = "/internal/identity/sessions/resolve";
    private static final String SID = "s".repeat(43);
    private static final String SUBJECT = "550e8400-e29b-41d4-a716-446655440000";

    private WebSessionService sessions;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        sessions = mock(WebSessionService.class);
        mvc = MockMvcBuilders.standaloneSetup(new InternalSessionController(sessions, "service:api-gateway")).build();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticateAs(String userId) {
        InternalUserPrincipal principal = new InternalUserPrincipal(userId, userId, "internal", Set.of("SYSTEM"),
                "req-1", Set.of());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private ResultActions resolve(String json) throws Exception {
        return mvc.perform(post(RESOLVE).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Nested
    @DisplayName("resolve tests")
    class ResolveTests {

        @Test
        @DisplayName("resolve rejects any caller other than service:api-gateway with 403")
        void resolve_WhenCallerIsAnotherService_ShouldReturn403() throws Exception {
            authenticateAs("service:order-service");

            resolve("{\"sessionId\":\"" + SID + "\"}")
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            verify(sessions, never()).resolve(anyString(), anyBoolean());
        }

        @Test
        @DisplayName("resolve for the gateway returns the access token, subject and expiry with no-store and passes touch=false")
        void resolve_WhenGatewayAndActive_ShouldReturnToken() throws Exception {
            authenticateAs("SERVICE:API-GATEWAY");
            when(sessions.resolve(SID, false)).thenReturn(Optional.of(
                    new ResolvedSession(SUBJECT, "access-1", Instant.ofEpochSecond(1_800_000_000L))));

            resolve("{\"sessionId\":\"" + SID + "\",\"touch\":false}")
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.active").value(true))
                    .andExpect(jsonPath("$.subject").value(SUBJECT))
                    .andExpect(jsonPath("$.accessToken").value("access-1"))
                    .andExpect(jsonPath("$.expiresAt").value(1_800_000_000L));
        }

        @Test
        @DisplayName("resolve of an unknown session returns active=false without token and defaults touch to true")
        void resolve_WhenSessionUnknown_ShouldReturnInactive() throws Exception {
            authenticateAs("service:api-gateway");
            when(sessions.resolve(any(), anyBoolean())).thenReturn(Optional.empty());

            resolve("{\"sessionId\":\"x\"}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.active").value(false))
                    .andExpect(jsonPath("$.accessToken").doesNotExist());
            verify(sessions).resolve("x", true);
        }

        @Test
        @DisplayName("resolve maps SESSION_EXPIRED and INVALID_LOGIN to 200 active=false")
        void resolve_WhenSessionExpired_ShouldReturnInactive() throws Exception {
            authenticateAs("service:api-gateway");
            when(sessions.resolve(any(), anyBoolean()))
                    .thenThrow(new WebSessionException(Reason.SESSION_EXPIRED, "Stored session is unreadable"))
                    .thenThrow(new WebSessionException(Reason.INVALID_LOGIN, "bad"));

            resolve("{\"sessionId\":\"" + SID + "\"}").andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
            resolve("{\"sessionId\":\"" + SID + "\"}").andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        }

        @Test
        @DisplayName("resolve maps UNAVAILABLE to 503 IAM_UNAVAILABLE so the gateway does not log the user out")
        void resolve_WhenUnavailable_ShouldReturn503() throws Exception {
            authenticateAs("service:api-gateway");
            when(sessions.resolve(any(), anyBoolean())).thenThrow(new WebSessionException(Reason.UNAVAILABLE, "down"));

            resolve("{\"sessionId\":\"" + SID + "\"}")
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("IAM_UNAVAILABLE"));
        }

        @Test
        @DisplayName("resolve maps DISABLED to 404 WEB_SESSION_DISABLED")
        void resolve_WhenDisabled_ShouldReturn404() throws Exception {
            authenticateAs("service:api-gateway");
            when(sessions.resolve(any(), anyBoolean())).thenThrow(new WebSessionException(Reason.DISABLED, "off"));

            resolve("{\"sessionId\":\"" + SID + "\"}")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("WEB_SESSION_DISABLED"));
        }

        @Test
        @DisplayName("ResolveRequest.toString never prints the session id")
        void resolve_WhenRequestLogged_ShouldHideSessionId() {
            assertThat(new InternalSessionController.ResolveRequest(SID, true).toString()).isEqualTo("ResolveRequest{}");
        }
    }
}
