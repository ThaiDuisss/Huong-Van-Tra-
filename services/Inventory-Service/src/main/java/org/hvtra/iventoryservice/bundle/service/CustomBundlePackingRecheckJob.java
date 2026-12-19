package org.hvtra.iventoryservice.bundle.service;

import org.hvtra.iventoryservice.bundle.repository.CustomBundlePackingRepository;
import org.hvtra.iventoryservice.domain.entity.bundle.CustomBundlePacking;
import org.hvtra.iventoryservice.domain.enums.CustomBundlePackingStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class CustomBundlePackingRecheckJob {

    private static final Logger log = LoggerFactory.getLogger(CustomBundlePackingRecheckJob.class);

    private final CustomBundlePackingRepository repository;
    private final CustomBundlePackingService packingService;

    public CustomBundlePackingRecheckJob(
            CustomBundlePackingRepository repository,
            CustomBundlePackingService packingService) {
        this.repository = repository;
        this.packingService = packingService;
    }

    @Scheduled(fixedDelayString = "${inventory.custom-bundle.recheck.fixed-delay-ms:60000}")
    public void recheckWaitingPackings() {
        for (CustomBundlePacking packing : repository.findByStatusAndIsDeletedFalseOrderByCreatedAtAsc(
                CustomBundlePackingStatus.WAITING_MATERIAL, PageRequest.of(0, 50))) {
            try {
                packingService.recheckAutomatically(packing.getId());
            } catch (RuntimeException exception) {
                log.warn("Không thể kiểm tra lại yêu cầu đóng gói {}", packing.getId(), exception);
            }
        }
    }
}
