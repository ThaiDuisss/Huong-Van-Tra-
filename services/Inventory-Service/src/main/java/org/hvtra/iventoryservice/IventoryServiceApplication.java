package org.hvtra.iventoryservice;

import org.hvtra.commonservice.common_core.config.FeignConfig;
import org.hvtra.commonservice.common_core.config.SwaggerConfig;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {
        "org.hvtra.iventoryservice",
        "org.hvtra.commonservice.common_core",
        "org.hvtra.commonservice.common_importing"
})
@EnableJpaRepositories(basePackages = "org.hvtra")
@EntityScan(basePackages = "org.hvtra")
@EnableFeignClients(basePackages = "org.hvtra", defaultConfiguration = FeignConfig.class)
@EnableAsync
@EnableScheduling
@EnableKafka
@Import(SwaggerConfig.class)
public class IventoryServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(IventoryServiceApplication.class, args);
    }

}
