package org.hvtra.identityservice.auth.client;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.identityservice.auth.config.WebSessionProperties;
import org.hvtra.identityservice.auth.model.WebSessionModels.OidcTokenSet;
import org.hvtra.identityservice.auth.service.WebSessionException;
import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Gọi endpoint OIDC của Keycloak bằng client confidential đăng nhập web (idp.client-id). Không log token/secret.
 */
@Slf4j
@Component
public class KeycloakOidcClient {

    private final RestClient restClient;
    private final WebSessionProperties properties;

    public KeycloakOidcClient(RestClient keycloakAdminRestClient, WebSessionProperties properties) {
        this.restClient = keycloakAdminRestClient;
        this.properties = properties;
    }

    public OidcTokenSet exchangeCode(String code, String codeVerifier) {
        MultiValueMap<String, String> form = clientForm();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("code_verifier", codeVerifier);
        form.add("redirect_uri", properties.redirectUri());
        return tokenRequest(form, "authorization_code");
    }

    public OidcTokenSet refresh(String refreshToken) {
        MultiValueMap<String, String> form = clientForm();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", refreshToken);
        return tokenRequest(form, "refresh_token");
    }

    /** Kết thúc phiên SSO trên Keycloak. Lỗi chỉ ghi WARN: phiên phía HVTra đã bị xoá trước đó. */
    public void logout(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return;
        }
        MultiValueMap<String, String> form = clientForm();
        form.add("refresh_token", refreshToken);
        try {
            restClient.post()
                    .uri(properties.logoutEndpoint())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException ex) {
            log.warn("Keycloak logout failed: client={}, error={}", properties.getClientId(), ex.getClass().getSimpleName());
        }
    }

    private OidcTokenSet tokenRequest(MultiValueMap<String, String> form, String grantType) {
        JsonNode body;
        try {
            body = restClient.post()
                    .uri(properties.tokenEndpoint())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientResponseException ex) {
            HttpStatusCode status = ex.getStatusCode();
            String error = oauthError(ex);
            log.warn("Keycloak token request rejected: grant={}, status={}, error={}", grantType, status.value(), error);
            if (status.is4xxClientError()) {
                Reason reason = "refresh_token".equals(grantType) ? Reason.SESSION_EXPIRED : Reason.INVALID_LOGIN;
                throw new WebSessionException(reason, "Keycloak rejected " + grantType + ": " + error);
            }
            throw new WebSessionException(Reason.UNAVAILABLE, "Keycloak token endpoint returned " + status.value());
        } catch (RestClientException ex) {
            log.warn("Keycloak token endpoint unreachable: grant={}, error={}", grantType, ex.getClass().getSimpleName());
            throw new WebSessionException(Reason.UNAVAILABLE, "Keycloak token endpoint unreachable", ex);
        }
        if (body == null || !body.hasNonNull("access_token")) {
            throw new WebSessionException(Reason.UNAVAILABLE, "Keycloak token response has no access_token");
        }
        return new OidcTokenSet(
                body.path("access_token").asText(),
                body.path("refresh_token").asText(null),
                body.path("id_token").asText(null),
                body.path("expires_in").asLong(60),
                body.path("refresh_expires_in").asLong(0));
    }

    private MultiValueMap<String, String> clientForm() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", properties.getClientId());
        form.add("client_secret", properties.getClientSecret());
        return form;
    }

    /** Chỉ lấy mã lỗi OAuth (vd. invalid_grant), không lấy error_description có thể chứa dữ liệu người dùng. */
    private static String oauthError(RestClientResponseException ex) {
        String raw = ex.getResponseBodyAsString();
        int index = raw.indexOf("\"error\"");
        if (index < 0) {
            return "unknown";
        }
        int start = raw.indexOf('"', raw.indexOf(':', index) + 1);
        int end = start < 0 ? -1 : raw.indexOf('"', start + 1);
        if (start < 0 || end < 0 || end - start > 64) {
            return "unknown";
        }
        return raw.substring(start + 1, end);
    }
}
