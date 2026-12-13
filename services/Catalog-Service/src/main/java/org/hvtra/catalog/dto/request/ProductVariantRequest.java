package org.hvtra.catalog.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import org.hvtra.catalog.enums.InventoryPolicy;
import org.hvtra.catalog.enums.Status;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record ProductVariantRequest(
        @NotNull(message = "quantity is required")
        @DecimalMin(value = "0.01", message = "quantity must be greater than 0")
        BigDecimal quantity,
        @NotNull @DecimalMin("0.00") BigDecimal sellingPrice,
        @NotNull @DecimalMin("0.00") BigDecimal costPrice,
        @NotNull UUID unitId,
        @NotNull InventoryPolicy inventoryPolicy,
        @NotNull Status status,
        String barcode,
        @Valid PriceConfigInput pricing,
        List<@NotNull @Valid BomItemRequest> bomItems
) {
    public ProductVariantRequest(BigDecimal quantity, BigDecimal sellingPrice, BigDecimal costPrice,
                                 UUID unitId, InventoryPolicy inventoryPolicy, Status status, String barcode) {
        this(quantity, sellingPrice, costPrice, unitId, inventoryPolicy, status, barcode, null, null);
    }
}
