package com.example.orderservice.controller;

import com.example.orderservice.dto.OrderDtos.*;
import com.example.orderservice.exception.GlobalExceptionHandler;
import com.example.orderservice.exception.OrderNotFoundException;
import com.example.orderservice.service.OrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(OrderController.class)
@Import(GlobalExceptionHandler.class)
@DisplayName("OrderController slice tests")
class OrderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private OrderService orderService;

    @Test
    @DisplayName("POST /api/v1/orders returns 201 with order response")
    void createOrder_returnsCreated() throws Exception {
        var request = new CreateOrderRequest(
                "cust-001",
                List.of(new OrderItemRequest("prod-1", "JYSK Bed Frame", 1, BigDecimal.valueOf(1299.00))),
                "DKK"
        );

        var response = OrderResponse.builder()
                .id(UUID.randomUUID())
                .customerId("cust-001")
                .status("PENDING")
                .totalAmount(BigDecimal.valueOf(1299.00))
                .currency("DKK")
                .createdAt(Instant.now())
                .items(List.of())
                .build();

        when(orderService.createOrder(any())).thenReturn(response);

        mockMvc.perform(post("/api/v1/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value("cust-001"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.totalAmount").value(1299.0));
    }

    @Test
    @DisplayName("POST /api/v1/orders with empty items returns 400")
    void createOrder_emptyItems_returnsBadRequest() throws Exception {
        var request = new CreateOrderRequest("cust-001", List.of(), "DKK");

        mockMvc.perform(post("/api/v1/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GET /api/v1/orders/{id} returns 404 for unknown order")
    void getOrder_notFound_returns404() throws Exception {
        UUID id = UUID.randomUUID();
        when(orderService.getOrder(id)).thenThrow(new OrderNotFoundException(id));

        mockMvc.perform(get("/api/v1/orders/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }
}
