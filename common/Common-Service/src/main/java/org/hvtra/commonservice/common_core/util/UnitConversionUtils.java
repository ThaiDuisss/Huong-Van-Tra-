package org.hvtra.commonservice.common_core.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Shared utility for converting quantities across a unit's baseUnit hierarchy.
 */
public final class UnitConversionUtils {

    private static final int DIVISION_SCALE = 4;

    private UnitConversionUtils() {
    }

    public record UnitNode(
            UUID id,
            String name,
            String symbol,
            UUID baseUnitId,
            BigDecimal conversionRate
    ) {
    }

    public static <T> Map<UUID, UnitNode> toUnitMap(Collection<T> units, Function<T, UnitNode> mapper) {
        if (units == null || units.isEmpty()) {
            return Map.of();
        }
        return units.stream()
                .filter(u -> u != null)
                .map(mapper)
                .filter(node -> node != null && node.id() != null)
                .collect(Collectors.toMap(UnitNode::id, Function.identity(), (a, b) -> a));
    }

    /**
     * Converts quantity from sourceUnitId to targetUnitId, throwing IllegalArgumentException
     * when either unit is missing or belongs to a different root unit.
     */
    public static BigDecimal convert(
            BigDecimal quantity,
            UUID sourceUnitId,
            UUID targetUnitId,
            Map<UUID, UnitNode> unitById) {
        if (quantity == null) {
            return BigDecimal.ZERO;
        }
        if (sourceUnitId == null || targetUnitId == null || sourceUnitId.equals(targetUnitId)) {
            return quantity;
        }
        ChainResult source = resolveToRoot(sourceUnitId, unitById);
        ChainResult target = resolveToRoot(targetUnitId, unitById);
        if (!source.rootId().equals(target.rootId())) {
            throw new IllegalArgumentException(
                    "Đơn vị '" + source.label() + "' không cùng hệ quy đổi với đơn vị '" + target.label() + "'");
        }
        return applyRatio(quantity, source.factorToRoot(), target.factorToRoot());
    }

    /**
     * Converts quantity from sourceUnitId to targetUnitId, returning the original quantity
     * if unit metadata is unavailable or incompatible.
     */
    public static BigDecimal convertOrOriginal(
            BigDecimal quantity,
            UUID sourceUnitId,
            UUID targetUnitId,
            Map<UUID, UnitNode> unitById) {
        if (quantity == null) {
            return BigDecimal.ZERO;
        }
        if (sourceUnitId == null || targetUnitId == null || sourceUnitId.equals(targetUnitId) || unitById == null) {
            return quantity;
        }
        try {
            return convert(quantity, sourceUnitId, targetUnitId, unitById);
        } catch (IllegalArgumentException ignored) {
            return quantity;
        }
    }

    private static BigDecimal applyRatio(BigDecimal quantity, BigDecimal sourceFactor, BigDecimal targetFactor) {
        if (BigDecimal.ONE.compareTo(targetFactor) == 0) {
            return quantity.multiply(sourceFactor);
        }
        return quantity.multiply(sourceFactor)
                .divide(targetFactor, DIVISION_SCALE, RoundingMode.HALF_UP);
    }

    private static ChainResult resolveToRoot(UUID unitId, Map<UUID, UnitNode> unitById) {
        if (unitById == null) {
            throw new IllegalArgumentException("Không tìm thấy thông tin đơn vị tính: " + unitId);
        }
        UnitNode first = unitById.get(unitId);
        if (first == null) {
            throw new IllegalArgumentException("Không tìm thấy thông tin đơn vị tính: " + unitId);
        }
        BigDecimal factor = BigDecimal.ONE;
        UUID currentId = unitId;
        UUID rootId = unitId;
        Set<UUID> visited = new HashSet<>();
        while (currentId != null && visited.add(currentId)) {
            UnitNode current = unitById.get(currentId);
            if (current == null) {
                throw new IllegalArgumentException("Chuỗi quy đổi đơn vị bị đứt tại đơn vị: " + currentId);
            }
            rootId = current.id();
            if (current.baseUnitId() == null) {
                break;
            }
            BigDecimal rate = current.conversionRate();
            if (rate == null || rate.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException("Tỷ lệ quy đổi không hợp lệ cho đơn vị: " + current.name());
            }
            factor = factor.multiply(rate);
            currentId = current.baseUnitId();
        }
        String label = first.name() != null ? first.name() : (first.symbol() != null ? first.symbol() : unitId.toString());
        return new ChainResult(rootId, factor, label);
    }

    private record ChainResult(UUID rootId, BigDecimal factorToRoot, String label) {
    }
}
