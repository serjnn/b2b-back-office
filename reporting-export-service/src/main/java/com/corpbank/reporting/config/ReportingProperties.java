package com.corpbank.reporting.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "corp.reporting")
public record ReportingProperties(
        int fetchSize,
        int sxssfRowAccessWindow,
        double slaMaxTotalCycleDays,
        double slaMaxDocsStageHours
) {
    public ReportingProperties {
        fetchSize = fetchSize > 0 ? fetchSize : 500;
        sxssfRowAccessWindow = sxssfRowAccessWindow > 0 ? sxssfRowAccessWindow : 100;
        slaMaxTotalCycleDays = slaMaxTotalCycleDays > 0 ? slaMaxTotalCycleDays : 5.0;
        slaMaxDocsStageHours = slaMaxDocsStageHours > 0 ? slaMaxDocsStageHours : 48.0;
    }
}
