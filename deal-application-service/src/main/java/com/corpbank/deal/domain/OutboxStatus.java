package com.corpbank.deal.domain;

public enum OutboxStatus {
    NEW,
    CLAIMED,
    SENT,
    FAILED
}
