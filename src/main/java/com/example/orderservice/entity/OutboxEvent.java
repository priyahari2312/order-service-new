package com.example.orderservice.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * Transactional Outbox Pattern:
 *
 * Instead of publishing directly to Kafka inside a business transaction
 * (which risks dual-write failures — DB commits but Kafka publish fails,
 * or vice versa), we write the event to this outbox table atomically
 * within the same DB transaction. A separate scheduler then polls this
 * table and publishes to Kafka, guaranteeing at-least-once delivery.
 *
 * This pattern ensures:
 * - No events are lost if the service crashes between DB write and Kafka publish
 * - No "phantom" Kafka messages if the DB transaction rolls back
 * - Events are eventually published even after restarts
 */
@Entity
@Table(name = "outbox_events", indexes = {
        @Index(name = "idx_outbox_published_at", columnList = "publishedAt"),
        @Index(name = "idx_outbox_created_at", columnList = "createdAt")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    /** The Kafka topic to publish to */
    @Column(nullable = false)
    private String topic;

    /** Partition key — usually the aggregate ID for ordering guarantees */
    @Column(nullable = false)
    private String aggregateId;

    /** The event type, e.g. "OrderCreated", "OrderCancelled" */
    @Column(nullable = false)
    private String eventType;

    /** JSON-serialised event payload */
    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(nullable = false)
    private Instant createdAt;

    /** Set when the event has been successfully published to Kafka */
    private Instant publishedAt;

    /** Retry counter — allows dead-lettering after N failures */
    @Builder.Default
    private int retryCount = 0;

    @PrePersist
    public void prePersist() {
        createdAt = Instant.now();
    }
}
