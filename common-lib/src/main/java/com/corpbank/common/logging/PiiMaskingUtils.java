package com.corpbank.common.logging;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Central PII masking utilities for application logs and non-privileged exports (152-FZ / Banking Secrecy).
 */
public final class PiiMaskingUtils {

    private static final Pattern LABELED_INN_PATTERN = Pattern.compile(
            "(?i)(\"?(?:inn|taxpayerId)\"?\\s*[:=]\\s*\"?)(\\d{4})(\\d{8}|\\d{6})(\"?)(?!\\d)"
    );
    private static final Pattern LABELED_PASSPORT_PATTERN = Pattern.compile(
            "(?i)(\"?(?:passport(?:Number|Series|Data)?)\"?\\s*[:=]\\s*\"?)([0-9\\s-]{4,14})(\"?)"
    );
    private static final Pattern LABELED_PERSON_PATTERN = Pattern.compile(
            "(?i)(\"?(?:beneficiary(?:Name)?|director(?:Name)?|fullName)\"?\\s*[:=]\\s*)(\"[^\"]+\"|[^,;}\\]]+)"
    );
    private static final Pattern STANDALONE_INN_PATTERN = Pattern.compile(
            "(?<![\\d-])(\\d{4})(\\d{8}|\\d{6})(?![\\d-])"
    );
    private static final Pattern STANDALONE_PASSPORT_PATTERN = Pattern.compile(
            "(?<![\\d-])\\d{4}\\s\\d{6}(?![\\d-])"
    );

    private PiiMaskingUtils() {
    }

    /**
     * Masks an INN by keeping only the leading 4 region/inspection digits (e.g., {@code 7707******}).
     */
    public static String maskInn(String inn) {
        if (inn == null || inn.isBlank()) {
            return "";
        }
        String trimmed = inn.trim();
        if (trimmed.length() <= 4) {
            return "*".repeat(trimmed.length());
        }
        return trimmed.substring(0, 4) + "*".repeat(trimmed.length() - 4);
    }

    public static String maskPassport(String passport) {
        if (passport == null || passport.isBlank()) {
            return "";
        }
        return "**** ******";
    }

    /**
     * Redacts INNs (10 and 12 digits), passport numbers, and labeled beneficiary/director names from log lines.
     */
    public static String maskLogMessage(String message) {
        if (message == null || message.isEmpty()) {
            return message;
        }
        String masked = replaceInnMatches(message, LABELED_INN_PATTERN, true);
        masked = LABELED_PASSPORT_PATTERN.matcher(masked).replaceAll("$1**** ******$3");
        masked = replacePersonMatches(masked);
        masked = replaceInnMatches(masked, STANDALONE_INN_PATTERN, false);
        masked = STANDALONE_PASSPORT_PATTERN.matcher(masked).replaceAll("**** ******");
        return masked;
    }

    private static String replaceInnMatches(String input, Pattern pattern, boolean labeled) {
        Matcher matcher = pattern.matcher(input);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String replacement;
            if (labeled) {
                String stars = "*".repeat(matcher.group(3).length());
                replacement = Matcher.quoteReplacement(matcher.group(1) + matcher.group(2) + stars + matcher.group(4));
            } else {
                String stars = "*".repeat(matcher.group(2).length());
                replacement = Matcher.quoteReplacement(matcher.group(1) + stars);
            }
            matcher.appendReplacement(sb, replacement);
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String replacePersonMatches(String input) {
        Matcher matcher = LABELED_PERSON_PATTERN.matcher(input);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String rawValue = matcher.group(2);
            String replacement = rawValue.startsWith("\"") ? "\"***REDACTED***\"" : "***REDACTED***";
            matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group(1) + replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }
}
