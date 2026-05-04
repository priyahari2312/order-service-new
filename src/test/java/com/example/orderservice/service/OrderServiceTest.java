package com.example.orderservice.service;

import com.example.orderservice.dto.OrderDtos.*;
import com.example.orderservice.entity.Order;
import com.example.orderservice.entity.OrderItem;
import com.example.orderservice.entity.OrderStatus;
import com.example.orderservice.exception.InvalidStatusTransitionException;
import com.example.orderservice.exception.OrderNotFoundException;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("OrderService unit tests")
class OrderServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @InjectMocks
    private OrderService orderService;

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.findAndRegisterModules(); // register JavaTimeModule etc.
        // inject real ObjectMapper since @InjectMocks won't wire it
        orderService = new OrderService(orderRepository, outboxEventRepository, objectMapper);
    }

    @Test
    @DisplayName("createOrder: saves order and writes outbox event atomically")
    void createOrder_savesOrderAndOutboxEvent() {
        // Arrange
        var request = new CreateOrderRequest(
                "customer-123",
                List.of(new OrderItemRequest("prod-1", "JYSK Sofa", 2, BigDecimal.valueOf(499.99))),
                "DKK"
        );

        Order savedOrder = Order.builder()
                .id(UUID.randomUUID())
                .customerId("customer-123")
                .status(OrderStatus.PENDING)
                .totalAmount(BigDecimal.valueOf(999.98))
                .currency("DKK")
                .items(List.of())
                .build();

        when(orderRepository.save(any(Order.class))).thenReturn(savedOrder);
        when(outboxEventRepository.save(any())).thenReturn(null);

        // Act
        OrderResponse response = orderService.createOrder(request);

        // Assert
        assertThat(response.customerId()).isEqualTo("customer-123");
        assertThat(response.status()).isEqualTo("PENDING");

        // Verify outbox event was written
        verify(outboxEventRepository, times(1)).save(argThat(event ->
                event.getEventType().equals("OrderCreated") &&
                event.getTopic().equals("orders")
        ));
    }

    @Test
    @DisplayName("updateStatus: PENDING -> CONFIRMED is valid")
    void updateStatus_validTransition_succeeds() {
        UUID orderId = UUID.randomUUID();
        Order order = buildOrder(orderId, OrderStatus.PENDING);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(any())).thenReturn(order);
        when(outboxEventRepository.save(any())).thenReturn(null);

        OrderResponse response = orderService.updateStatus(orderId, "CONFIRMED");

        assertThat(response).isNotNull();
        verify(outboxEventRepository).save(argThat(e -> e.getEventType().equals("OrderStatusChanged")));
    }

    @Test
    @DisplayName("updateStatus: DELIVERED -> PENDING throws InvalidStatusTransitionException")
    void updateStatus_invalidTransition_throws() {
        UUID orderId = UUID.randomUUID();
        Order order = buildOrder(orderId, OrderStatus.DELIVERED);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> orderService.updateStatus(orderId, "PENDING"))
                .isInstanceOf(InvalidStatusTransitionException.class)
                .hasMessageContaining("DELIVERED")
                .hasMessageContaining("PENDING");

        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    @DisplayName("getOrder: throws OrderNotFoundException for unknown ID")
    void getOrder_notFound_throws() {
        UUID orderId = UUID.randomUUID();
        when(orderRepository.findById(orderId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orderService.getOrder(orderId))
                .isInstanceOf(OrderNotFoundException.class)
                .hasMessageContaining(orderId.toString());
    }

    @Test
    @DisplayName("cancelOrder: CONFIRMED -> CANCELLED is valid and writes outbox event")
    void cancelOrder_valid_writesOutboxEvent() {
        UUID orderId = UUID.randomUUID();
        Order order = buildOrder(orderId, OrderStatus.CONFIRMED);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(any())).thenReturn(order);
        when(outboxEventRepository.save(any())).thenReturn(null);

        orderService.cancelOrder(orderId, "Customer changed mind");

        verify(outboxEventRepository).save(argThat(e ->
                e.getEventType().equals("OrderCancelled") &&
                e.getAggregateId().equals(orderId.toString())
        ));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private Order buildOrder(UUID id, OrderStatus status) {
        return Order.builder()
                .id(id)
                .customerId("cust-001")
                .status(status)
                .totalAmount(BigDecimal.valueOf(100))
                .currency("DKK")
                .items(List.of())
                .build();
    }
}
