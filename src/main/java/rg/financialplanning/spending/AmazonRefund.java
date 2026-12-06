package rg.financialplanning.spending;

import java.time.LocalDate;

/** One refund Amazon paid out, by order. */
public record AmazonRefund(String orderId, LocalDate refundDate, double amount, String status) {
}
