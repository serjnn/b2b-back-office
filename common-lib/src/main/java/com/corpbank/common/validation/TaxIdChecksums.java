package com.corpbank.common.validation;

/**
 * Russian corporate tax/registration identifier checksum algorithms (FNS mod-11 / mod-13).
 */
public final class TaxIdChecksums {

    private static final int[] INN_10_WEIGHTS = {2, 4, 10, 3, 5, 9, 4, 6, 8};
    private static final int[] INN_12_WEIGHTS_11 = {7, 2, 4, 10, 3, 5, 9, 4, 6, 8};
    private static final int[] INN_12_WEIGHTS_12 = {3, 7, 2, 4, 10, 3, 5, 9, 4, 6, 8};

    public enum InnLength {
        ANY,
        LEGAL_ENTITY_10,
        IE_12
    }

    public enum OgrnType {
        ANY,
        OGRN_13,
        OGRNIP_15
    }

    private TaxIdChecksums() {
    }

    public static boolean isValidInn(String rawInn, InnLength expectedLength) {
        if (rawInn == null || rawInn.isBlank()) {
            return false;
        }
        String inn = rawInn.trim();
        if (!isAllDigits(inn) || isAllZeros(inn)) {
            return false;
        }
        return switch (expectedLength) {
            case LEGAL_ENTITY_10 -> inn.length() == 10 && verifyInn10(inn);
            case IE_12 -> inn.length() == 12 && verifyInn12(inn);
            case ANY -> (inn.length() == 10 && verifyInn10(inn))
                    || (inn.length() == 12 && verifyInn12(inn));
        };
    }

    public static boolean isValidOgrn(String rawOgrn, OgrnType expectedType) {
        if (rawOgrn == null || rawOgrn.isBlank()) {
            return false;
        }
        String ogrn = rawOgrn.trim();
        if (!isAllDigits(ogrn) || isAllZeros(ogrn)) {
            return false;
        }
        return switch (expectedType) {
            case OGRN_13 -> ogrn.length() == 13 && verifyOgrn13(ogrn);
            case OGRNIP_15 -> ogrn.length() == 15 && verifyOgrnip15(ogrn);
            case ANY -> (ogrn.length() == 13 && verifyOgrn13(ogrn))
                    || (ogrn.length() == 15 && verifyOgrnip15(ogrn));
        };
    }

    public static String computeInn10(String prefix9) {
        if (prefix9 == null || prefix9.length() != 9 || !isAllDigits(prefix9)) {
            throw new IllegalArgumentException("prefix9 must be exactly 9 digits");
        }
        int c10 = weightedDigit(prefix9, INN_10_WEIGHTS);
        return prefix9 + c10;
    }

    public static String computeInn12(String prefix10) {
        if (prefix10 == null || prefix10.length() != 10 || !isAllDigits(prefix10)) {
            throw new IllegalArgumentException("prefix10 must be exactly 10 digits");
        }
        int c11 = weightedDigit(prefix10, INN_12_WEIGHTS_11);
        String with11 = prefix10 + c11;
        int c12 = weightedDigit(with11, INN_12_WEIGHTS_12);
        return with11 + c12;
    }

    public static String computeOgrn13(String prefix12) {
        if (prefix12 == null || prefix12.length() != 12 || !isAllDigits(prefix12)) {
            throw new IllegalArgumentException("prefix12 must be exactly 12 digits");
        }
        long base = Long.parseLong(prefix12);
        int checkDigit = (int) ((base % 11L) % 10L);
        return prefix12 + checkDigit;
    }

    public static String computeOgrnip15(String prefix14) {
        if (prefix14 == null || prefix14.length() != 14 || !isAllDigits(prefix14)) {
            throw new IllegalArgumentException("prefix14 must be exactly 14 digits");
        }
        long base = Long.parseLong(prefix14);
        int checkDigit = (int) ((base % 13L) % 10L);
        return prefix14 + checkDigit;
    }

    private static boolean verifyInn10(String inn) {
        int expected = weightedDigit(inn, INN_10_WEIGHTS);
        return (inn.charAt(9) - '0') == expected;
    }

    private static boolean verifyInn12(String inn) {
        int c11 = weightedDigit(inn, INN_12_WEIGHTS_11);
        if ((inn.charAt(10) - '0') != c11) {
            return false;
        }
        int c12 = weightedDigit(inn, INN_12_WEIGHTS_12);
        return (inn.charAt(11) - '0') == c12;
    }

    private static boolean verifyOgrn13(String ogrn) {
        long base = Long.parseLong(ogrn.substring(0, 12));
        int expected = (int) ((base % 11L) % 10L);
        return (ogrn.charAt(12) - '0') == expected;
    }

    private static boolean verifyOgrnip15(String ogrnip) {
        long base = Long.parseLong(ogrnip.substring(0, 14));
        int expected = (int) ((base % 13L) % 10L);
        return (ogrnip.charAt(14) - '0') == expected;
    }

    private static int weightedDigit(String digits, int[] weights) {
        int sum = 0;
        for (int i = 0; i < weights.length; i++) {
            sum += (digits.charAt(i) - '0') * weights[i];
        }
        return (sum % 11) % 10;
    }

    private static boolean isAllDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < '0' || ch > '9') {
                return false;
            }
        }
        return !s.isEmpty();
    }

    private static boolean isAllZeros(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) != '0') {
                return false;
            }
        }
        return true;
    }
}
