package org.example.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record DailySalesDto(LocalDate date, long completedOrders, long unitsSold, BigDecimal completedOrderValue) {
}
