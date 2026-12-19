package org.hvtra.iventoryservice.item.controller;

import org.hvtra.commonservice.common_core.domain.constants.Role;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.iventoryservice.item.service.InventoryItemsSyncService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class InventoryItemsSyncControllerTest {
    @ParameterizedTest
    @EnumSource(Role.class)
    void restrictsAllSyncOperations(Role role) {
        var service = mock(InventoryItemsSyncService.class);
        var controller = new InventoryItemsSyncController(service);
        var request = mock(InventoryItemsSyncService.Request.class);
        try (var security = mockStatic(SecurityUtils.class)) {
            security.when(() -> SecurityUtils.hasRole(role)).thenReturn(true);
            if (role == Role.SUPER_ADMIN || role == Role.MANAGER) {
                controller.preview();
                controller.sync(request);
                controller.bulk(List.of(request));
                verify(service).preview();
                verify(service).sync(request);
                verify(service).bulk(List.of(request));
            } else {
                assertThrows(AccessDeniedException.class, controller::preview);
                assertThrows(AccessDeniedException.class, () -> controller.sync(request));
                assertThrows(AccessDeniedException.class, () -> controller.bulk(List.of(request)));
                verifyNoInteractions(service);
            }
        }
    }
}
