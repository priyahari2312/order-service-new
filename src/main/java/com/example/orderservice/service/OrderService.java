package com.example.orderservice.service;

import com.example.orderservice.dto.OrderDtos.*;
import com.example.orderservice.entity.Order;
import com.example.orderservice.entity.OrderItem;
import com.example.orderservice.entity.OrderStatus;
import com.example.orderservice.entity.OutboxEvent;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.event.OrderEvents.*;
import com.example.orderservice.exception.InvalidStatusTransitionException;
import com.example.orderservice.exception.OrderNotFoundException;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.OutboxEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    // Define valid status transitions — prevents illegal state changes
    private static final java.util.Map<OrderStatus, Set<OrderStatus>> VALID_TRANSITIONS = java.util.Map.of(
            OrderStatus.PENDING,     Set.of(OrderStatus.CONFIRMED, OrderStatus.CANCELLED),
            OrderStatus.CONFIRMED,   Set.of(OrderStatus.PROCESSING, OrderStatus.CANCELLED),
            OrderStatus.PROCESSING,  Set.of(OrderStatus.SHIPPED, OrderStatus.CANCELLED),
            OrderStatus.SHIPPED,     Set.of(OrderStatus.DELIVERED),
            OrderStatus.DELIVERED,   Set.of(),
            OrderStatus.CANCELLED,   Set.of()
    );

    /**
     * Creates an order and writes an outbox event — all within one DB transaction.
     *
     * This is the transactional outbox pattern in action:
     * - The order and the outbox event are persisted atomically.
     * - If the transaction rolls back, neither is written.
     * - The OutboxPoller will pick up the event and publish it to Kafka asynchronously.
     */
    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request) {
        List<OrderItem> items = buildItems(request);

        BigDecimal total = items.stream()
                .map(i -> i.getUnitPrice().multiply(BigDecimal.valueOf(i.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Order order = Order.builder()
                .customerId(request.customerId())
                .status(OrderStatus.PENDING)
                .totalAmount(total)
                .currency(request.currency())
                .build();

        // Link items to order before saving
        items.forEach(item -> item.setOrder(order));
        order.setItems(items);

        Order saved = orderRepository.save(order);
        log.info("Order created: orderId={}, customerId={}", saved.getId(), saved.getCustomerId());

        // Write outbox event atomically within the same transaction
        writeOutboxEvent(saved.getId().toString(),
                OrderEvents.TOPIC_ORDERS,
                "OrderCreated",
                OrderCreatedEvent.builder()
                        .orderId(saved.getId())
                        .customerId(saved.getCustomerId())
                        .totalAmount(saved.getTotalAmount())
                        .currency(saved.getCurrency())
                        .items(toItemEvents(items))
                        .occurredAt(Instant.now())
                        .build());

        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(UUID orderId) {
        return orderRepository.findById(orderId)
                .map(this::toResponse)
                .orElseThrow(() -> new OrderNotFoundException(orderId));
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> getOrdersByCustomer(String customerId) {
        return orderRepository.findByCustomerId(customerId).stream()
                .map(this::toResponse)
                .toList();
    }

    /**
     * Updates order status with validation and outbox event publishing.
     * Guards against illegal transitions (e.g., DELIVERED -> PENDING).
     */
    @Transactional
    public OrderResponse updateStatus(UUID orderId, String newStatusStr) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

        OrderStatus newStatus = OrderStatus.valueOf(newStatusStr.toUpperCase());
        validateTransition(order.getStatus(), newStatus);

        OrderStatus previousStatus = order.getStatus();
        order.setStatus(newStatus);
        Order updated = orderRepository.save(order);

        log.info("Order status changed: orderId={}, {} -> {}", orderId, previousStatus, newStatus);

        writeOutboxEvent(orderId.toString(),
                OrderEvents.TOPIC_ORDERS,
                "OrderStatusChanged",
                OrderStatusChangedEvent.builder()
                        .orderId(orderId)
                        .customerId(order.getCustomerId())
                        .previousStatus(previousStatus.name())
                        .newStatus(newStatus.name())
                        .occurredAt(Instant.now())
                        .build());

        return toResponse(updated);
    }

    @Transactional
    public void cancelOrder(UUID orderId, String reason) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

        validateTransition(order.getStatus(), OrderStatus.CANCELLED);
        order.setStatus(OrderStatus.CANCELLED);
        orderRepository.save(order);

        log.info("Order cancelled: orderId={}, reason={}", orderId, reason);

        writeOutboxEvent(orderId.toString(),
                OrderEvents.TOPIC_ORDERS,
                "OrderCancelled",
                OrderCancelledEvent.builder()
                        .orderId(orderId)
                        .customerId(order.getCustomerId())
                        .reason(reason)
                        .occurredAt(Instant.now())
                        .build());
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private void validateTransition(OrderStatus from, OrderStatus to) {
        if (!VALID_TRANSITIONS.getOrDefault(from, Set.of()).contains(to)) {
            throw new InvalidStatusTransitionException(from.name(), to.name());
        }
    }

    private void writeOutboxEvent(String aggregateId, String topic, String eventType, Object payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            outboxEventRepository.save(OutboxEvent.builder()
                    .topic(topic)
                    .aggregateId(aggregateId)
                    .eventType(eventType)
                    .payload(json)
                    .build());
        } catch (JsonProcessingException e) {
            // This should never happen with well-formed record payloads,
            // but we log and rethrow to roll back the transaction rather than silently drop the event
            log.error("Failed to serialise outbox event: eventType={}", eventType, e);
            throw new RuntimeException("Event serialisation failed", e);
        }
    }

    private List<OrderItem> buildItems(CreateOrderRequest request) {
        return request.items().stream()
                .map(i -> OrderItem.builder()
                        .productId(i.productId())
                        .productName(i.productName())
                        .quantity(i.quantity())
                        .unitPrice(i.unitPrice())
                        .build())
                .toList();
    }

    private List<OrderItemEvent> toItemEvents(List<OrderItem> items) {
        return items.stream()
                .map(i -> new OrderItemEvent(i.getProductId(), i.getProductName(), i.getQuantity(), i.getUnitPrice()))
                .toList();
    }

    private OrderResponse toResponse(Order order) {
        List<OrderItemResponse> itemResponses = order.getItems() == null ? List.of() :
                order.getItems().stream()
                        .map(i -> OrderItemResponse.builder()
                                .id(i.getId())
                                .productId(i.getProductId())
                                .productName(i.getProductName())
                                .quantity(i.getQuantity())
                                .unitPrice(i.getUnitPrice())
                                .lineTotal(i.getUnitPrice().multiply(BigDecimal.valueOf(i.getQuantity())))
                                .build())
                        .toList();

        return OrderResponse.builder()
                .id(order.getId())
                .customerId(order.getCustomerId())
                .status(order.getStatus().name())
                .totalAmount(order.getTotalAmount())
                .currency(order.getCurrency())
                .createdAt(order.getCreatedAt())
                .updatedAt(order.getUpdatedAt())
                .items(itemResponses)
                .build();
    }
}
