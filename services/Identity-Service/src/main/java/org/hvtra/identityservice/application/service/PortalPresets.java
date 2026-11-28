package org.hvtra.identityservice.application.service;

import java.util.Set;

/**
 * Icon và màu được phép cho ô phân hệ trên màn chọn phân hệ. Phải khớp
 * {@code web-app/src/features/portal/application-appearance.ts}.
 */
public final class PortalPresets {

    public static final Set<String> ICONS = Set.of(
            "settings", "store", "layout-grid", "landmark", "calendar-check", "briefcase", "file-signature",
            "gauge", "ruler", "users", "cpu", "boxes", "building", "clipboard-list", "network", "file-text",
            "wallet", "calculator", "truck", "chart-column", "shopping-cart", "package", "factory", "megaphone");

    public static final Set<String> COLORS = Set.of(
            "red", "orange", "amber", "green", "teal", "cyan", "blue", "indigo", "purple", "pink", "slate");

    public static final String DEFAULT_ICON = "layout-grid";
    public static final String DEFAULT_COLOR = "red";

    private PortalPresets() {
    }
}
