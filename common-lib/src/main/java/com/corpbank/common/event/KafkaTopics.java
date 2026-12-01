package com.corpbank.common.event;

/**
 * Central Kafka topic names and corresponding Dead Letter Topic (DLT) identifiers.
 */
public final class KafkaTopics {

    public static final String DEALS_EVENTS = "corp.deals.events";
    public static final String DEALS_EVENTS_DLT = "corp.deals.events.DLT";

    public static final String DOCUMENTS_EVENTS = "corp.documents.events";
    public static final String DOCUMENTS_EVENTS_DLT = "corp.documents.events.DLT";

    public static final String VERIFICATION_RESULTS = "corp.verification.results";
    public static final String VERIFICATION_RESULTS_DLT = "corp.verification.results.DLT";

    public static final String DEALS_CLOSED = "corp.deals.closed";
    public static final String DEALS_CLOSED_DLT = "corp.deals.closed.DLT";

    private KafkaTopics() {
    }
}
