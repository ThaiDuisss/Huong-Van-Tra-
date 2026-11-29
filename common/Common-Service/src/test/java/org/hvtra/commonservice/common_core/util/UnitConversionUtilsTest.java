package org.hvtra.commonservice.common_core.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UnitConversionUtilsTest {

    @Test
    void convert_ConvertsAcrossMultiLevelHierarchy() {
        UUID gramId = UUID.randomUUID();
        UUID kgId = UUID.randomUUID();
        UUID box100gId = UUID.randomUUID();

        Map<UUID, UnitConversionUtils.UnitNode> unitMap = UnitConversionUtils.toUnitMap(List.of(
                new UnitConversionUtils.UnitNode(gramId, "Gram", "g", null, BigDecimal.ONE),
                new UnitConversionUtils.UnitNode(kgId, "Kilogram", "kg", gramId, new BigDecimal("1000")),
                new UnitConversionUtils.UnitNode(box100gId, "Hộp 100g", "hop100g", gramId, new BigDecimal("100"))
        ), u -> u);

        assertEquals(0, new BigDecimal("0.3").compareTo(
                UnitConversionUtils.convert(new BigDecimal("300"), gramId, kgId, unitMap)));
        assertEquals(0, new BigDecimal("5000").compareTo(
                UnitConversionUtils.convert(new BigDecimal("5"), kgId, gramId, unitMap)));
        assertEquals(0, new BigDecimal("0.2").compareTo(
                UnitConversionUtils.convert(new BigDecimal("2"), box100gId, kgId, unitMap)));
    }

    @Test
    void convert_ThrowsWhenDifferentRootUnits() {
        UUID gramId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();

        Map<UUID, UnitConversionUtils.UnitNode> unitMap = UnitConversionUtils.toUnitMap(List.of(
                new UnitConversionUtils.UnitNode(gramId, "Gram", "g", null, BigDecimal.ONE),
                new UnitConversionUtils.UnitNode(pieceId, "Cái", "cai", null, BigDecimal.ONE)
        ), u -> u);

        assertThrows(IllegalArgumentException.class,
                () -> UnitConversionUtils.convert(BigDecimal.TEN, gramId, pieceId, unitMap));
        assertEquals(0, BigDecimal.TEN.compareTo(
                UnitConversionUtils.convertOrOriginal(BigDecimal.TEN, gramId, pieceId, unitMap)));
    }
}
