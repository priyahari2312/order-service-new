package com.example.orderservice.service;

import com.example.orderservice.entity.OutboxEvent;
import com.example.orderservice.repository.OutboxEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * Polls the outbox table and publishes pending events to Kafka.
 *
 * Key design decisions:
 * - Runs every 5 seconds (configurable). In production you'd tune this based on latency requirements.
 * - Uses @Transactional so that if Kafka publish succeeds but marking publishedAt fails (unlikely),
 *   the event will be retried on next poll — ensuring at-least-once delivery.
 * - The aggregateId is used as the Kafka message key, guaranteeing partition ordering per aggregate.
 * - After MAX_RETRIES failures, events are logged as dead-lettered (in production: move to a DLQ table).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxPoller {

    private static final int MAX_RETRIES = 3;

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Scheduled(fixedDelayString = "${outbox.poll.interval-ms:5000}")
    @Transactional
    public void pollAndPublish() {
        List<OutboxEvent> pending = outboxEventRepository.findUnpublishedEvents();

        if (pending.isEmpty()) {
            return;
        }

        log.debug("Outbox poller: found {} pending events", pending.size());

        for (OutboxEvent event : pending) {
            try {
                // Send synchronously within the DB transaction for simpler failure handling.
                // In high-throughput systems, you'd use sendAndFlush() or async with callbacks.
                kafkaTemplate.send(event.getTopic(), event.getAggregateId(), event.getPayload())
                        .get(); // block until broker confirms

                event.setPublishedAt(Instant.now());
                outboxEventRepository.save(event);

                log.debug("Published outbox event: id={}, type={}, topic={}",
                        event.getId(), event.getEventType(), event.getTopic());

            } catch (Exception e) {
                int retries = event.getRetryCount() + 1;
                event.setRetryCount(retries);
                outboxEventRepository.save(event);

                if (retries >= MAX_RETRIES) {
                    log.error("Outbox event dead-lettered after {} retries: id={}, type={}",
                            MAX_RETRIES, event.getId(), event.getEventType(), e);
                } else {
                    log.warn("Failed to publish outbox event (retry {}/{}): id={}, type={}",
                            retries, MAX_RETRIES, event.getId(), event.getEventType(), e);
                }
            }
        }
    }
}
