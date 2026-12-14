package org.hvtra.identityservice.application.service;

import org.hvtra.identityservice.application.entity.ApplicationType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Dựng ClientRepresentation / ProtocolMapperRepresentation gửi Keycloak cho phân hệ đăng ký qua Identity. */
final class ApplicationClientRepresentations {

    /** Attribute đánh dấu client do Identity quản lý; Identity từ chối sửa client không có dấu này. */
    static final String ATTRIBUTE_MANAGED = "hvtra.managed";
    static final String MAPPER_SELF_AUDIENCE = "hvtra-audience-self";
    static final String MAPPER_API_AUDIENCE = "hvtra-audience-api";

    private ApplicationClientRepresentations() {
    }

    static Map<String, Object> newClient(String code, String name, String description, ApplicationType type,
                                         boolean serviceAccount, List<String> redirectUris) {
        boolean web = type == ApplicationType.WEB;
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put(ATTRIBUTE_MANAGED, "true");
        if (web) {
            attributes.put("pkce.code.challenge.method", "S256");
            attributes.put("post.logout.redirect.uris", "+");
        }

        Map<String, Object> client = new LinkedHashMap<>();
        client.put("clientId", code);
        client.put("name", name);
        client.put("description", description == null ? "" : description);
        client.put("enabled", true);
        client.put("protocol", "openid-connect");
        client.put("publicClient", false);
        client.put("clientAuthenticatorType", "client-secret");
        client.put("standardFlowEnabled", web);
        client.put("implicitFlowEnabled", false);
        client.put("directAccessGrantsEnabled", false);
        client.put("serviceAccountsEnabled", serviceAccount);
        client.put("redirectUris", web ? redirectUris : List.of());
        client.put("webOrigins", web ? List.of("+") : List.of());
        client.put("attributes", attributes);
        client.put("protocolMappers", new ArrayList<>(List.of(audienceMapper(MAPPER_SELF_AUDIENCE, code))));
        return client;
    }

    /** Thêm {@code audience} vào claim {@code aud} của access token do client này cấp. */
    static Map<String, Object> audienceMapper(String mapperName, String audience) {
        Map<String, String> config = new LinkedHashMap<>();
        config.put("included.client.audience", audience);
        config.put("access.token.claim", "true");
        config.put("id.token.claim", "false");
        config.put("introspection.token.claim", "true");

        Map<String, Object> mapper = new LinkedHashMap<>();
        mapper.put("name", mapperName);
        mapper.put("protocol", "openid-connect");
        mapper.put("protocolMapper", "oidc-audience-mapper");
        mapper.put("consentRequired", false);
        mapper.put("config", config);
        return mapper;
    }

    static boolean isManaged(Map<String, Object> client) {
        return client.get("attributes") instanceof Map<?, ?> attributes
                && "true".equals(String.valueOf(attributes.get(ATTRIBUTE_MANAGED)));
    }

    /** id của protocol mapper theo tên, null nếu client chưa có. */
    static String mapperId(Map<String, Object> client, String mapperName) {
        Object mappers = client.get("protocolMappers");
        if (!(mappers instanceof List<?> list)) {
            return null;
        }
        for (Object item : list) {
            if (item instanceof Map<?, ?> mapper && mapperName.equals(mapper.get("name"))) {
                Object id = mapper.get("id");
                return id == null ? null : id.toString();
            }
        }
        return null;
    }
}
