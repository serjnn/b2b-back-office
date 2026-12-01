package com.corpbank.reporting;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ReportingExportApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReportingExportApplication.class, args);
    }
}
