package com.chaos.victim.order;

import java.math.BigDecimal;
import java.util.List;

/**
 * Incoming order payload. A Java 17 record: Jackson binds JSON fields to the
 * canonical constructor, and springdoc reads the components to build the schema.
 */
public record OrderRequest(
        String orderId,
        String customerEmail,
        List<OrderItem> items,
        BigDecimal totalAmount
) {
}
