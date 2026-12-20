package org.hvtra.iventoryservice.replenishmentAlert;

import org.hvtra.iventoryservice.domain.entity.InventoryItem;
import org.hvtra.iventoryservice.domain.entity.InventoryLocation;
import org.hvtra.iventoryservice.domain.entity.InventoryReplenishmentAlert;
import org.hvtra.iventoryservice.domain.enums.InventoryReplenishmentAlertStatus;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReplenishmentAlertWriterTest {

    private static final List<InventoryReplenishmentAlertType> MATERIAL_TYPES = List.of(
            InventoryReplenishmentAlertType.LOW_STOCK,
            InventoryReplenishmentAlertType.OUT_OF_STOCK,
            InventoryReplenishmentAlertType.REORDER_REQUIRED);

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
    void openIfAbsentReopensResolvedShelfAndProductionAlerts() {
        for (InventoryReplenishmentAlertType type : List.of(InventoryReplenishmentAlertType.LOW_STOCK,
                InventoryReplenishmentAlertType.PRODUCTION_REQUIRED)) {
            InventoryReplenishmentAlert incoming = alert(type);
            incoming.setSuggestedQuantity(BigDecimal.TEN);
            InventoryReplenishmentAlert previous = alert(type);
            previous.setStatus(InventoryReplenishmentAlertStatus.RESOLVED);
            previous.setResolvedAt(Instant.now());
            previous.setOrderedAt(Instant.now());
            when(alertRepository.findByItemAndLocationAndAlertTypeForUpdate(
                    incoming.getInventoryItem().getId(), incoming.getLocation().getId(), type)).thenReturn(List.of(previous));

            writer.openIfAbsent(incoming, () -> false);

            assertThat(previous.getStatus()).isEqualTo(InventoryReplenishmentAlertStatus.OPEN);
            assertThat(previous.getResolvedAt()).isNull();
            assertThat(previous.getOrderedAt()).isNull();
            assertThat(previous.getSuggestedQuantity()).isEqualByComparingTo(BigDecimal.TEN);
            verify(alertRepository).saveAndFlush(previous);
            verify(alertRepository, never()).saveAndFlush(incoming);
        }
    }

    @Test
    void existingOpenAlertIsNotDuplicated() {
        assertThat(writer.openIfAbsent(alert(), () -> true)).isFalse();
        verify(alertRepository, never()).saveAndFlush(any());
    }

    @Test
    void accumulateAddsQuantityToTheOpenAlertInsteadOfInsertingAnother() {
        InventoryReplenishmentAlert incoming = alert(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        incoming.setAvailableQuantitySnapshot(new BigDecimal("0"));
        InventoryReplenishmentAlert open = alert(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        open.setSuggestedQuantity(new BigDecimal("20"));
        when(alertRepository.findByItemAndLocationAndStatusInForUpdate(any(), any(), anyCollection()))
                .thenReturn(List.of(open));

        boolean requested = writer.openOrAccumulate(incoming, new BigDecimal("50"), MATERIAL_TYPES);

        assertThat(requested).isTrue();
        assertThat(open.getSuggestedQuantity()).isEqualByComparingTo("70");
        verify(alertRepository).save(open);
        verify(alertRepository, never()).saveAndFlush(any());
    }

    @Test
    void accumulateReopensTheResolvedAlertOfTheSameType() {
        InventoryReplenishmentAlert incoming = alert(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        incoming.setSuggestedQuantity(new BigDecimal("15"));
        InventoryReplenishmentAlert resolved = alert(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        resolved.setStatus(InventoryReplenishmentAlertStatus.RESOLVED);
        resolved.setResolvedAt(Instant.parse("2026-12-01T00:00:00Z"));
        resolved.setSuggestedQuantity(new BigDecimal("99"));
        when(alertRepository.findByItemAndLocationAndStatusInForUpdate(any(), any(), anyCollection()))
                .thenReturn(List.of());
        when(alertRepository.findByItemAndLocationAndAlertTypeForUpdate(any(), any(), any())).thenReturn(List.of(resolved));

        writer.openOrAccumulate(incoming, new BigDecimal("15"), MATERIAL_TYPES);

        assertThat(resolved.getStatus()).isEqualTo(InventoryReplenishmentAlertStatus.OPEN);
        assertThat(resolved.getResolvedAt()).isNull();
        assertThat(resolved.getSuggestedQuantity()).isEqualByComparingTo("15");
        verify(alertRepository).saveAndFlush(resolved);
        verify(alertRepository, never()).saveAndFlush(incoming);
    }

    @Test
    void accumulateInsertsWhenTheItemHasNoAlertYet() {
        InventoryReplenishmentAlert incoming = alert(InventoryReplenishmentAlertType.REORDER_REQUIRED);
        when(alertRepository.findByItemAndLocationAndStatusInForUpdate(any(), any(), anyCollection()))
                .thenReturn(List.of());
        when(alertRepository.findByItemAndLocationAndAlertTypeForUpdate(any(), any(), any())).thenReturn(List.of());

        writer.openOrAccumulate(incoming, new BigDecimal("5"), MATERIAL_TYPES);

        verify(alertRepository).saveAndFlush(incoming);
    }

    @Test
    void withoutQuantityAnOpenAlertIsLeftUntouched() {
        when(alertRepository.existsOpenAlert(any(), any(), anyCollection())).thenReturn(true);

        boolean requested = writer.openOrAccumulate(
                alert(InventoryReplenishmentAlertType.REORDER_REQUIRED), null, MATERIAL_TYPES);

        assertThat(requested).isFalse();
        verify(alertRepository, never()).save(any());
        verify(alertRepository, never()).saveAndFlush(any());
    }

    private InventoryReplenishmentAlert alert() {
        return alert(InventoryReplenishmentAlertType.OUT_OF_STOCK);
    }

    private InventoryReplenishmentAlert alert(InventoryReplenishmentAlertType type) {
        InventoryItem item = new InventoryItem();
        item.setId(UUID.randomUUID());
        InventoryLocation location = new InventoryLocation();
        location.setId(UUID.randomUUID());
        InventoryReplenishmentAlert alert = new InventoryReplenishmentAlert();
        alert.setInventoryItem(item);
        alert.setLocation(location);
        alert.setAlertType(type);
        return alert;
    }
}
