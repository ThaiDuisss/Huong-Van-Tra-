package org.hvtra.catalog.taste;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hvtra.catalog.taste.BomDigestRecoveryService.ExecuteRequest;
import org.hvtra.catalog.taste.BomDigestRecoveryService.RecoveryGroup;
import org.hvtra.catalog.taste.BomDigestRecoveryService.RecoveryReport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Opt-in CLI runner for one-off Catalog BOM composition digest recovery.
 * Never activates on normal service startup and exposes no HTTP endpoints.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "catalog.bom-recovery", name = "cli-enabled", havingValue = "true")
public class BomDigestRecoveryCliRunner implements ApplicationRunner {

    private final BomDigestRecoveryService recoveryService;
    private final ConfigurableApplicationContext context;

    @Value("${catalog.bom-recovery.group:GROUP_A}")
    private RecoveryGroup group;

    @Value("${catalog.bom-recovery.apply:false}")
    private boolean apply;

    @Value("${catalog.bom-recovery.approval-reference:}")
    private String approvalReference;

    @Value("${catalog.bom-recovery.expected-manifest-sha256:}")
    private String expectedManifestSha256;

    @Value("${catalog.bom-recovery.allowlist:}")
    private List<UUID> allowlist;

    @Override
    public void run(ApplicationArguments args) {
        try {
            RecoveryReport report = recoveryService.execute(
                    new ExecuteRequest(group, allowlist, apply, approvalReference, expectedManifestSha256));
            log.info(
                    "BOM_DIGEST_RECOVERY group={} dryRun={} requested={} eligible={} updated={} alreadyCurrent={} invalid={} approvedToStale={} manifestSha256={}",
                    report.group(),
                    report.dryRun(),
                    report.requestedCount(),
                    report.eligibleCount(),
                    report.updatedCount(),
                    report.alreadyCurrentCount(),
                    report.invalidCount(),
                    report.approvedToStaleCount(),
                    report.manifestSha256()
            );
        } finally {
            context.close();
        }
    }
}
