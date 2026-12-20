package org.hvtra.iventoryservice.replenishmentAlert.controller;

import org.hvtra.commonservice.common_importing.event.ImportedEventPublisher;
import org.hvtra.iventoryservice.domain.enums.InventoryLocationType;
import org.hvtra.iventoryservice.replenishmentAlert.dto.request.BulkReplenishmentPolicyRequest;
import org.hvtra.iventoryservice.replenishmentAlert.event.ImportedReplenishmentPoliciesEvent;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentPolicyService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReplenishmentPolicyControllerTest {

    private final ReplenishmentPolicyService service = mock(ReplenishmentPolicyService.class);
    private final List<Object> events = new ArrayList<>();
    private final ReplenishmentPolicyController controller = new ReplenishmentPolicyController(
            service, new ImportedEventPublisher(events::add));
    private final BulkReplenishmentPolicyRequest request = new BulkReplenishmentPolicyRequest(List.of(
            new BulkReplenishmentPolicyRequest.BulkReplenishmentPolicyItem(
                    UUID.randomUUID(), InventoryLocationType.SHELF, BigDecimal.TEN, null, null, true)));

    @Test
    void publishesOnlyAfterImportCommits() {
        var transactions = new TransactionTemplate(new DataSourceTransactionManager(
                new DriverManagerDataSource("jdbc:h2:mem:policyImport")));
        transactions.executeWithoutResult(status -> {
            controller.importPolicies(request);
            status.setRollbackOnly();
        });
        controller.bulkUpsert(request);
        assertTrue(events.isEmpty());
        transactions.executeWithoutResult(status -> {
            controller.importPolicies(request);
            assertTrue(events.isEmpty());
        });
        assertEquals(List.of(new ImportedReplenishmentPoliciesEvent(request.items())), events);
    }

    @Test
    void doesNotPublishWhenSaveFails() {
        when(service.bulkUpsert(request)).thenThrow(new IllegalStateException());
        assertThrows(IllegalStateException.class, () -> controller.importPolicies(request));
        assertTrue(events.isEmpty());
    }
}
