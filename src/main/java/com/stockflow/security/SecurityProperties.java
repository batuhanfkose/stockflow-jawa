package com.stockflow.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Account passwords supplied by the environment, e.g.
 * {@code STOCKFLOW_SECURITY_ADMIN_PASSWORD}. A blank or absent value disables that account;
 * no password is ever generated or defaulted.
 */
@ConfigurationProperties(prefix = "stockflow.security")
public record SecurityProperties(String adminPassword, String warehousePassword, String salesPassword) {

    @Override
    public String toString() {
        // Never print secrets, even if a configuration dump is logged.
        return "SecurityProperties[adminPassword=<redacted>, warehousePassword=<redacted>, salesPassword=<redacted>]";
    }
}
