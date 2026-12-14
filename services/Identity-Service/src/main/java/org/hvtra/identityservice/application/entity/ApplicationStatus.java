package org.hvtra.identityservice.application.entity;

/** ACTIVE: client bật trên Keycloak. DISABLED: Keycloak từ chối cấp token mới cho client. */
public enum ApplicationStatus {
    ACTIVE,
    DISABLED
}
