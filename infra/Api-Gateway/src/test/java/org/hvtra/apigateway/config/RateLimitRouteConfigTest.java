package org.hvtra.apigateway.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/** NFR-P12 / NFR-SEC14: mọi route đều bị giới hạn tần suất, và không route nào bị đếm hai lần. */
class RateLimitRouteConfigTest {

    private static final String PREFIX = "spring.cloud.gateway.server.webflux.";

    private final Properties properties;

    RateLimitRouteConfigTest() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        properties = yaml.getObject();
    }

    @Test
    void rateLimiterIsADefaultFilterForEveryRoute() {
        assertThat(properties.getProperty(PREFIX + "default-filters[0].name")).isEqualTo("RequestRateLimiter");
        assertThat(properties.getProperty(PREFIX + "default-filters[0].args.rate-limiter"))
                .isEqualTo("#{@customerRateLimiter}");
        assertThat(properties.getProperty(PREFIX + "default-filters[0].args.key-resolver"))
                .isEqualTo("#{@keycloakUserOrGuestKeyResolver}");
    }

    @Test
    void noRouteDeclaresItsOwnRateLimiter() {
        assertThat(properties.stringPropertyNames())
                .filteredOn(key -> key.startsWith(PREFIX + "routes[") && key.contains(".filters["))
                .allSatisfy(key -> assertThat(properties.getProperty(key)).isNotEqualTo("RequestRateLimiter"));
    }
}
