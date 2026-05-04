package com.example.orderservice.event;

import lombok.Builder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Event payloads published to Kafka via the outbox.
 * Using records keeps them immutable and self-documenting.
 */
public class OrderEvents {

    public static final String TOPIC_ORDERS = "orders";

    @Builder
    public record OrderCreatedEvent(
            UUID orderId,
            String customerId,
            BigDecimal totalAmount,
            String currency,
            List<OrderItemEvent> items,
            Instant occurredAt
    ) {}

    @Builder
    public record OrderStatusChangedEvent(
            UUID orderId,
            String customerId,
            String previousStatus,
            String newStatus,
            Instant occurredAt
    ) {}

    @Builder
    public record OrderCancelledEvent(
            UUID orderId,
            String customerId,
            String reason,
            Instant occurredAt
    ) {}

    public record OrderItemEvent(
            String productId,
            String productName,
            Integer quantity,
            BigDecimal unitPrice
    ) {}
}
