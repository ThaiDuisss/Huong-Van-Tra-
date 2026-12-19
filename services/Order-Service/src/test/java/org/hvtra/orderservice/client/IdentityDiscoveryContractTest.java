package org.hvtra.orderservice.client;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.cloud.client.discovery.simple.SimpleDiscoveryClient;
import org.springframework.cloud.client.discovery.simple.SimpleDiscoveryProperties;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.core.io.ClassPathResource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IdentityDiscoveryContractTest {
    @Test
    void prodDiscoveryCanResolveTheCashierIdentityClientWithoutAUrlOverride() {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application-prod.yml"));
        var properties = new Binder(new MapConfigurationPropertySource(yaml.getObject()))
                .bind("spring.cloud.discovery.client.simple", SimpleDiscoveryProperties.class).get();
        var discovery = new SimpleDiscoveryClient(properties);
        String service = IdentityUserClient.class.getAnnotation(FeignClient.class).name();

        var instances = discovery.getInstances(service);

        assertEquals(1, instances.size());
        assertEquals("identity-service", instances.getFirst().getUri().getHost());
        assertEquals(8183, instances.getFirst().getUri().getPort());
    }
}
