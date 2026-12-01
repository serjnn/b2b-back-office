package com.corpbank.deal.outbox;

import com.corpbank.deal.domain.OutboxEvent;
import com.corpbank.deal.domain.OutboxStatus;
import com.corpbank.deal.repository.OutboxEventRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Owns short local PostgreSQL transactions for claiming and finalizing outbox rows.
 * Separating DB locks from Kafka network I/O prevents HikariCP pool exhaustion during broker slowdowns.
 */
@Service
public class OutboxClaimService {

    private static final int MAX_RETRIES = 10;

    private final OutboxEventRepository outboxEventRepository;

    public OutboxClaimService(OutboxEventRepository outboxEventRepository) {
        this.outboxEventRepository = outboxEventRepository;
    }

    @Transactional
    public List<OutboxEvent> claimNextBatch(int batchSize) {
        List<OutboxEvent> locked = outboxEventRepository.lockNextBatch(batchSize);
        if (locked.isEmpty()) {
            return List.of();
        }
        for (OutboxEvent event : locked) {
            event.setStatus(OutboxStatus.CLAIMED);
        }
        return outboxEventRepository.saveAllAndFlush(locked);
    }

    @Transactional
    public void markSent(List<UUID> eventIds) {
        if (eventIds.isEmpty()) {
            return;
        }
        List<OutboxEvent> events = outboxEventRepository.findAllById(eventIds);
        for (OutboxEvent event : events) {
            event.setStatus(OutboxStatus.SENT);
        }
        outboxEventRepository.saveAllAndFlush(events);
    }

    @Transactional
    public void releaseFailed(List<UUID> failedIds, List<UUID> shedIds) {
        if (!failedIds.isEmpty()) {
            List<OutboxEvent> failed = outboxEventRepository.findAllById(failedIds);
            for (OutboxEvent event : failed) {
                event.incrementRetryCount();
                event.setStatus(event.getRetryCount() >= MAX_RETRIES ? OutboxStatus.FAILED : OutboxStatus.NEW);
            }
            outboxEventRepository.saveAllAndFlush(failed);
        }
        if (!shedIds.isEmpty()) {
            List<OutboxEvent> shed = outboxEventRepository.findAllById(shedIds);
            for (OutboxEvent event : shed) {
                event.setStatus(OutboxStatus.NEW);
            }
            outboxEventRepository.saveAllAndFlush(shed);
        }
    }
}
