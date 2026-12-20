package org.hvtra.iventoryservice.shared;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class QuantityFormatterTest {
    @Test
    void formatQuantityGroupsThousandsAndPreservesFractionalStock() {
        assertThat(QuantityFormatter.formatQuantity(new BigDecimal("13200000.0"))).isEqualTo("13.200.000,0");
        assertThat(QuantityFormatter.formatQuantity(new BigDecimal("600.0000"))).isEqualTo("600,0");
        assertThat(QuantityFormatter.formatQuantity(new BigDecimal("0.000001"))).isEqualTo("0,000001");
        assertThat(QuantityFormatter.formatQuantity(new BigDecimal("-1234.5600"))).isEqualTo("-1.234,56");
    }
}
