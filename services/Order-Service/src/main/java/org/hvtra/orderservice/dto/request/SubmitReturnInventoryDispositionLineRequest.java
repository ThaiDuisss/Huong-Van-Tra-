package org.hvtra.orderservice.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hvtra.orderservice.domain.enums.ReturnInventoryDispositionResult;

import java.math.BigDecimal;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubmitReturnInventoryDispositionLineRequest {

    @NotNull
    private UUID returnItemId;

    @NotNull
    @DecimalMin(value = "1", message = "Số lượng xử lý hàng trả phải là số nguyên từ 1 trở lên")
    private BigDecimal quantity;

    @NotNull
    @Schema(implementation = String.class, allowableValues = {"RESTOCK", "DAMAGED", "WRITE_OFF"})
    private ReturnInventoryDispositionResult result;

    private UUID destinationLocationId;

    @Size(max = 500)
    private String note;
}
