package com.example.orderservice.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Builder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public class OrderDtos {

    // ── Request DTOs ──────────────────────────────────────────────────────────

    public record CreateOrderRequest(
            @NotBlank(message = "Customer ID is required")
            String customerId,

            @NotEmpty(message = "Order must have at least one item")
            @Valid
            List<OrderItemRequest> items,

            @NotBlank(message = "Currency is required")
            @Size(min = 3, max = 3, message = "Currency must be a 3-letter ISO code")
            String currency
    ) {}

    public record OrderItemRequest(
            @NotBlank(message = "Product ID is required")
            String productId,

            @NotBlank(message = "Product name is required")
            String productName,

            @NotNull @Min(value = 1, message = "Quantity must be at least 1")
            Integer quantity,

            @NotNull @DecimalMin(value = "0.01", message = "Unit price must be positive")
            BigDecimal unitPrice
    ) {}

    public record UpdateStatusRequest(
            @NotNull(message = "Status is required")
            String status
    ) {}

    // ── Response DTOs ─────────────────────────────────────────────────────────

    @Builder
    public record OrderResponse(
            UUID id,
            String customerId,
            String status,
            BigDecimal totalAmount,
            String currency,
            Instant createdAt,
            Instant updatedAt,
            List<OrderItemResponse> items
    ) {}

    @Builder
    public record OrderItemResponse(
            UUID id,
            String productId,
            String productName,
            Integer quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal
    ) {}

    @Builder
    public record ErrorResponse(
            int status,
            String error,
            String message,
            Instant timestamp
    ) {}
}
