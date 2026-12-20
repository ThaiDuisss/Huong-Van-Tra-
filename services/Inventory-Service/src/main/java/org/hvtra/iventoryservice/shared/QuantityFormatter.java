package org.hvtra.iventoryservice.shared;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;

public final class QuantityFormatter {
    private static final Locale VIETNAM = Locale.forLanguageTag("vi-VN");

    private QuantityFormatter() {
    }

    public static String formatQuantity(BigDecimal value) {
        BigDecimal quantity = value == null ? BigDecimal.ZERO : value;
        NumberFormat formatter = NumberFormat.getNumberInstance(VIETNAM);
        formatter.setMinimumFractionDigits(1);
        formatter.setMaximumFractionDigits(Math.max(1, quantity.scale()));
        return formatter.format(quantity);
    }
}
