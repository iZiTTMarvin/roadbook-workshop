package com.nmu.tripassistant.agent.dto;

import java.math.BigDecimal;

public record BudgetBreakdown(
        BigDecimal ticket,
        BigDecimal transport,
        BigDecimal lodging,
        BigDecimal food,
        BigDecimal total,
        BigDecimal limit,
        boolean overBudget,
        String comment
) {
}
