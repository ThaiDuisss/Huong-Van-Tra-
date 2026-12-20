package org.hvtra.iventoryservice.counting.repository.projection;

import java.util.UUID;

/** Số liệu tiến độ của một phiếu kiểm kê, tổng hợp bằng một câu GROUP BY. */
public interface InventoryCountLineStats {
    UUID getCountId();

    Long getTotalLines();

    Long getCountedLines();

    Long getVarianceLines();
}
