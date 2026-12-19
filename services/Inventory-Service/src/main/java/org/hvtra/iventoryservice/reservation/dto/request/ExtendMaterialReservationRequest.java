package org.hvtra.iventoryservice.reservation.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Gia hạn giữ chỗ nguyên liệu đang RESERVED của các khóa giữ chỗ (vd. dòng bundle của hóa đơn nháp). */
public record ExtendMaterialReservationRequest(
        @NotEmpty List<@NotNull UUID> reservationKeys,
        @NotNull Instant expiresAt
) {}
