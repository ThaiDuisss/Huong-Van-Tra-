package org.hvtra.catalog.importing;

import org.hvtra.catalog.enums.Status;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

public final class ImportStatus {
    private static final Pattern SPACES = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    public static final String ERROR = "Trạng thái không hợp lệ. Hãy chọn Đang hoạt động hoặc Ngừng hoạt động.";

    private ImportStatus() {}

    public static String normalize(String value) {
        return SPACES.matcher(Normalizer.normalize(value, Normalizer.Form.NFC)).replaceAll(" ").trim();
    }

    public static Status parse(String normalized) {
        return switch (normalized.toLowerCase(Locale.ROOT)) {
            case "", "active", "đang hoạt động" -> Status.ACTIVE;
            case "inactive", "ngừng hoạt động" -> Status.INACTIVE;
            default -> null;
        };
    }
}
