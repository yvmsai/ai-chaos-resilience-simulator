package com.chaos.victim.order;

import java.math.BigDecimal;

public record OrderItem(
        String sku,
        int quantity,
        BigDecimal unitPrice
) {
}
