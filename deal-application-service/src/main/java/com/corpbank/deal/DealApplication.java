package com.corpbank.deal;

import com.corpbank.common.security.HmacPartitionKeyGenerator;
import com.corpbank.deal.config.DealApplicationProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableFeignClients
@EnableScheduling
@ConfigurationPropertiesScan
public class DealApplication {

    public static void main(String[] args) {
        SpringApplication.run(DealApplication.class, args);
    }

    @Bean
    public HmacPartitionKeyGenerator hmacPartitionKeyGenerator(DealApplicationProperties properties) {
        return new HmacPartitionKeyGenerator(properties.hmacPepper());
    }
}
