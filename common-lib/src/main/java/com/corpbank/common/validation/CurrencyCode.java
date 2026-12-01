package com.corpbank.common.validation;

/**
 * Supported corporate banking settlement currencies.
 */
public enum CurrencyCode {
    RUB,
    USD,
    EUR,
    CNY;

    public static boolean isSupported(String rawCurrency) {
        if (rawCurrency == null || rawCurrency.isBlank()) {
            return false;
        }
        String normalized = rawCurrency.trim();
        for (CurrencyCode code : values()) {
            if (code.name().equals(normalized)) {
                return true;
            }
        }
        return false;
    }
}
