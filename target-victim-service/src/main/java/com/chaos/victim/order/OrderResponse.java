package com.chaos.victim.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record OrderResponse(
        String orderId,
        String customerEmail,
        List<OrderItem> items,
        BigDecimal totalAmount,
        String paymentStatus,
        Instant createdAt
) {
}
