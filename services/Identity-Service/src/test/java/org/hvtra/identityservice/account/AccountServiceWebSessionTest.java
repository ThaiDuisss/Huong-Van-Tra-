package org.hvtra.identityservice.account;

import org.hvtra.commonservice.common_core.exception.BusinessException;
import org.hvtra.identityservice.account.client.KeycloakAdminClient;
import org.hvtra.identityservice.account.client.KeycloakRole;
import org.hvtra.identityservice.account.client.KeycloakUser;
import org.hvtra.identityservice.account.dto.CreateAccountRequest;
import org.hvtra.identityservice.account.service.AccountService;
import org.hvtra.identityservice.auth.service.WebSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Changes of AccountService for the web session (cookie SID) and integrated applications. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AccountService web session Unit Tests")
class AccountServiceWebSessionTest {

    private static final String USER_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final KeycloakRole SALE_STAFF = new KeycloakRole("r-sale", "SALE_STAFF");

    @Mock
    private KeycloakAdminClient keycloak;
    @Mock
    private WebSessionService webSessions;

    @InjectMocks
    private AccountService service;

    @BeforeEach
    void setUp() {
        KeycloakUser user = new KeycloakUser();
        user.setId(USER_ID);
        user.setUsername("lan.nguyen");
        user.setEmail("lan@hvt.vn");
        user.setEnabled(true);
        when(keycloak.getUser(USER_ID)).thenReturn(user);
        when(keycloak.getUserRealmRoles(USER_ID)).thenReturn(List.of(SALE_STAFF));
        when(keycloak.listRealmRoles()).thenReturn(List.of(SALE_STAFF));
    }

    private static CreateAccountRequest request(String username) {
        return new CreateAccountRequest(username, "hoa@hvt.vn", "Hoa", "Pham", "Init@12345", List.of("SALE_STAFF"));
    }

    @Nested
    @DisplayName("create tests")
    class CreateTests {

        @ParameterizedTest
        @ValueSource(strings = {"service-account-ke-toan", " Service-Account-order-service ", "SERVICE-ACCOUNT-x"})
        @DisplayName("create rejects usernames reserved for Keycloak service accounts without calling Keycloak")
        void create_WhenUsernameLooksLikeServiceAccount_ShouldThrowUsernameReserved(String username) {
            assertThatThrownBy(() -> service.create(request(username)))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo("USERNAME_RESERVED"));
            verifyNoInteractions(keycloak);
        }

        @Test
        @DisplayName("create accepts a username that only contains service-account- later in the name")
        void create_WhenPrefixNotAtStart_ShouldCreateUser() {
            when(keycloak.createUser(any())).thenReturn("u-new");
            KeycloakUser created = new KeycloakUser();
            created.setId("u-new");
            created.setUsername("hoa.service-account-");
            created.setEmail("hoa@hvt.vn");
            created.setEnabled(true);
            when(keycloak.getUser("u-new")).thenReturn(created);

            assertThat(service.create(request("hoa.service-account-")).id()).isEqualTo("u-new");
        }
    }

    @Nested
    @DisplayName("changeStatus tests")
    class ChangeStatusTests {

        @Test
        @DisplayName("changeStatus(false) ends Keycloak sessions and every web session of the user")
        void changeStatus_WhenDisabling_ShouldEndWebSessions() {
            service.changeStatus(USER_ID, false, "u-admin");

            verify(keycloak).logoutUser(USER_ID);
            verify(webSessions).logoutAllForUser(USER_ID);
        }

        @Test
        @DisplayName("changeStatus(false) still ends web sessions when the Keycloak logout fails")
        void changeStatus_WhenKeycloakLogoutFails_ShouldStillEndWebSessions() {
            doThrow(new IllegalStateException("Keycloak unreachable")).when(keycloak).logoutUser(USER_ID);

            service.changeStatus(USER_ID, false, "u-admin");

            verify(webSessions).logoutAllForUser(USER_ID);
        }

        @Test
        @DisplayName("changeStatus(true) keeps the web sessions")
        void changeStatus_WhenEnabling_ShouldNotEndWebSessions() {
            service.changeStatus(USER_ID, true, "u-admin");

            verify(webSessions, never()).logoutAllForUser(anyString());
        }
    }

    @Nested
    @DisplayName("resetPassword tests")
    class ResetPasswordTests {

        @Test
        @DisplayName("resetPassword ends every web session so the old password session cannot continue")
        void resetPassword_WhenCalled_ShouldEndWebSessions() {
            service.resetPassword(USER_ID, "Temp@12345");

            verify(keycloak).resetPassword(anyString(), any());
            verify(webSessions).logoutAllForUser(USER_ID);
        }
    }
}
