package org.hvtra.identityservice.application.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("PortalPresets Unit Tests")
class PortalPresetsTest {

    @Nested
    @DisplayName("preset tests")
    class PresetTests {

        @Test
        @DisplayName("default icon and default color are part of the allowed presets")
        void presets_WhenDefaultsUsed_ShouldBeAllowed() {
            assertThat(PortalPresets.ICONS).contains(PortalPresets.DEFAULT_ICON);
            assertThat(PortalPresets.COLORS).contains(PortalPresets.DEFAULT_COLOR);
        }

        @Test
        @DisplayName("presets have 24 icons and 11 colors, all lower-case kebab keys shared with the web app")
        void presets_WhenListed_ShouldMatchWebAppKeys() {
            assertThat(PortalPresets.ICONS).hasSize(24).contains("wallet", "calculator", "store", "settings")
                    .allMatch(icon -> icon.matches("^[a-z]+(-[a-z]+)*$"));
            assertThat(PortalPresets.COLORS).hasSize(11).contains("blue", "green", "slate")
                    .allMatch(color -> color.matches("^[a-z]+$"));
        }
    }
}
