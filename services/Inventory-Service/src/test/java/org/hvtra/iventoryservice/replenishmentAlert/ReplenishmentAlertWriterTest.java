package org.hvtra.iventoryservice.replenishmentAlert;

import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentAlert;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertType;
import org.hvtra.iventoryservice.replenishmentAlert.repository.InventoryReplenishmentAlertRepository;
import org.hvtra.iventoryservice.replenishmentAlert.service.ReplenishmentAlertWriter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReplenishmentAlertWriterTest {

    private InventoryReplenishmentAlertRepository alertRepository;
    private ReplenishmentAlertWriter writer;

    @BeforeEach
    void setUp() {
        alertRepository = mock(InventoryReplenishmentAlertRepository.class);
        writer = new ReplenishmentAlertWriter(alertRepository, mock(PlatformTransactionManager.class));
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void duplicateOpenAlertIsSwallowedSoTheCallerKeepsGoing() {
        when(alertRepository.saveAndFlush(any()))
                .thenThrow(new DataIntegrityViolationException("Duplicate entry for key uq_replenishment_open_alert"));

        assertThatCode(() -> writer.openIfAbsent(alert(), () -> false)).doesNotThrowAnyException();
        verify(alertRepository).saveAndFlush(any());
    }

    @Test
    void insideATransactionTheAlertIsWrittenOnlyAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();

        boolean requested = writer.openIfAbsent(alert(), () -> false);

        assertThat(requested).isTrue();
        verify(alertRepository, never()).saveAndFlush(any());
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(alertRepository).saveAndFlush(any());
    }

    @Test
    void alertOpenedByAnotherWriterBeforeCommitIsNotInsertedAgain() {
        TransactionSynchronizationManager.initSynchronization();
        boolean[] open = {false};

        writer.openIfAbsent(alert(), () -> open[0]);
        open[0] = true;
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        verify(alertRepository, never()).saveAndFlush(any());
    }

    @Test
    void existingOpenAlertIsNotDuplicated() {
        assertThat(writer.openIfAbsent(alert(), () -> true)).isFalse();
        verify(alertRepository, never()).saveAndFlush(any());
    }

    private InventoryReplenishmentAlert alert() {
        InventoryItem item = new InventoryItem();
        item.setId(UUID.randomUUID());
        InventoryLocation location = new InventoryLocation();
        location.setId(UUID.randomUUID());
        InventoryReplenishmentAlert alert = new InventoryReplenishmentAlert();
        alert.setInventoryItem(item);
        alert.setLocation(location);
        alert.setAlertType(InventoryReplenishmentAlertType.OUT_OF_STOCK);
        return alert;
    }
}
