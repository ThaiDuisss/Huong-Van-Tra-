package org.hvtra.identityservice.auth.service;

import org.hvtra.commonservice.common_core.logging.action.ActionLogEvent;
import org.hvtra.commonservice.common_core.logging.action.ActionLogPublisher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("WebAuthAuditor Unit Tests")
class WebAuthAuditorTest {

    private static final String SUBJECT = "550e8400-e29b-41d4-a716-446655440000";

    @Mock
    private ActionLogPublisher publisher;

    @InjectMocks
    private WebAuthAuditor auditor;

    private ActionLogEvent published() {
        ArgumentCaptor<ActionLogEvent> captor = ArgumentCaptor.forClass(ActionLogEvent.class);
        verify(publisher).publish(captor.capture());
        return captor.getValue();
    }

    private static MockHttpServletRequest callbackRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/identity/public/auth/callback");
        request.setRemoteAddr("10.0.0.5");
        request.addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0) Chrome/131.0");
        return request;
    }

    @Nested
    @DisplayName("loginSucceeded tests")
    class LoginSucceededTests {

        @Test
        @DisplayName("loginSucceeded publishes WEB_LOGIN SUCCESS with subject, method, path, IP and user agent")
        void loginSucceeded_WhenRequestPresent_ShouldPublishSuccessEvent() {
            auditor.loginSucceeded(SUBJECT, callbackRequest());

            ActionLogEvent event = published();
            assertThat(event.getAction()).isEqualTo("WEB_LOGIN");
            assertThat(event.getStatus()).isEqualTo("SUCCESS");
            assertThat(event.getUserId()).isEqualTo(SUBJECT);
            assertThat(event.getEntityType()).isEqualTo("WebSession");
            assertThat(event.getEntityId()).isEqualTo(SUBJECT);
            assertThat(event.getHttpMethod()).isEqualTo("GET");
            assertThat(event.getPath()).isEqualTo("/api/identity/public/auth/callback");
            assertThat(event.getIp()).isEqualTo("10.0.0.5");
            assertThat(event.getDetail()).isEqualTo("Mozilla/5.0 (Windows NT 10.0) Chrome/131.0");
            assertThat(event.getErrorMessage()).isNull();
        }

        @Test
        @DisplayName("loginSucceeded takes the first X-Forwarded-For address as client IP")
        void loginSucceeded_WhenForwardedForPresent_ShouldUseFirstAddress() {
            MockHttpServletRequest request = callbackRequest();
            request.addHeader("X-Forwarded-For", " 203.0.113.7 , 10.0.0.1");

            auditor.loginSucceeded(SUBJECT, request);

            assertThat(published().getIp()).isEqualTo("203.0.113.7");
        }

        @Test
        @DisplayName("loginSucceeded cuts a 300-character user agent to 200 characters")
        void loginSucceeded_WhenUserAgentTooLong_ShouldTruncateTo200() {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/identity/public/auth/callback");
            request.addHeader("User-Agent", "A".repeat(300));

            auditor.loginSucceeded(SUBJECT, request);

            assertThat(published().getDetail()).hasSize(200);
        }

        @Test
        @DisplayName("loginSucceeded works without a request (no method, path, IP or user agent)")
        void loginSucceeded_WhenRequestNull_ShouldPublishWithoutRequestFields() {
            auditor.loginSucceeded(SUBJECT, null);

            ActionLogEvent event = published();
            assertThat(event.getHttpMethod()).isNull();
            assertThat(event.getPath()).isNull();
            assertThat(event.getIp()).isNull();
            assertThat(event.getDetail()).isNull();
        }

        @Test
        @DisplayName("loginSucceeded never fails the login when the publisher throws")
        void loginSucceeded_WhenPublisherThrows_ShouldSwallowException() {
            doThrow(new IllegalStateException("Kafka unavailable")).when(publisher).publish(any());

            assertThatCode(() -> auditor.loginSucceeded(SUBJECT, callbackRequest())).doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("loginFailed tests")
    class LoginFailedTests {

        @Test
        @DisplayName("loginFailed publishes WEB_LOGIN FAIL with the error code and no subject")
        void loginFailed_WhenErrorCode_ShouldPublishFailEvent() {
            auditor.loginFailed("SSO_LOGIN_FAILED", callbackRequest());

            ActionLogEvent event = published();
            assertThat(event.getAction()).isEqualTo("WEB_LOGIN");
            assertThat(event.getStatus()).isEqualTo("FAIL");
            assertThat(event.getErrorMessage()).isEqualTo("SSO_LOGIN_FAILED");
            assertThat(event.getUserId()).isNull();
        }
    }

    @Nested
    @DisplayName("loggedOut tests")
    class LoggedOutTests {

        @Test
        @DisplayName("loggedOut publishes WEB_LOGOUT SUCCESS for the subject")
        void loggedOut_WhenSubject_ShouldPublishLogoutEvent() {
            auditor.loggedOut(SUBJECT, new MockHttpServletRequest("POST", "/api/identity/public/auth/logout"));

            ActionLogEvent event = published();
            assertThat(event.getAction()).isEqualTo("WEB_LOGOUT");
            assertThat(event.getStatus()).isEqualTo("SUCCESS");
            assertThat(event.getUserId()).isEqualTo(SUBJECT);
            assertThat(event.getHttpMethod()).isEqualTo("POST");
        }
    }
}
