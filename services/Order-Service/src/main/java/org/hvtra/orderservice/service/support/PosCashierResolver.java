package org.hvtra.orderservice.service.support;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.commonservice.common_core.config.KeycloakJwtPrincipalMapper;
import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.orderservice.client.IdentityUserClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/** Resolves the human who creates a POS invoice, independently of audit/payment actors. */
@Component
@RequiredArgsConstructor
@Slf4j
public class PosCashierResolver {
    private final IdentityUserClient identityUserClient;

    public Cashier currentCashier() {
        InternalUserPrincipal user = SecurityUtils.currentUser();
        if (user.hasRole(KeycloakJwtPrincipalMapper.SYSTEM_ROLE)
                || user.hasRole(KeycloakJwtPrincipalMapper.APPLICATION_ROLE)) {
            throw new AccessDeniedException("Hóa đơn POS cần danh tính nhân viên");
        }
        UUID subject;
        try {
            subject = UUID.fromString(user.userId() == null ? "" : user.userId());
        } catch (IllegalArgumentException exception) {
            throw new AccessDeniedException("Không xác định được nhân viên POS", exception);
        }
        String name = trim(user.username());
        try {
            List<IdentityUserClient.UserBrief> users = identityUserClient.findBySubjects(List.of(subject.toString()));
            if (users != null) {
                name = users.stream().filter(row -> row != null
                                && subject.toString().equals(row.keycloakSubject()) && trim(row.fullName()) != null)
                        .map(row -> trim(row.fullName())).findFirst().orElse(name);
            }
        } catch (RuntimeException exception) {
            // The verified username remains usable if the optional display-name lookup is unavailable.
            log.warn("Cannot resolve POS cashier display name; retaining authenticated username");
        }
        return new Cashier(subject, name);
    }

    private String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record Cashier(UUID id, String name) {}
}
