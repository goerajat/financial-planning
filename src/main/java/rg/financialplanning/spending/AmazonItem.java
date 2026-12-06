package rg.financialplanning.spending;

import java.time.LocalDate;

/** One item of an Amazon order as the order-history export lists it. */
public record AmazonItem(
        String orderId,
        LocalDate orderDate,
        LocalDate shipDate,
        String asin,
        String product,
        String department,
        int quantity,
        double itemTotal,
        String paymentMethod,
        String paymentLast4,
        String website,
        String status) {

    public boolean cancelled() {
        return status != null && status.equalsIgnoreCase("Cancelled");
    }

    /** The "Visa - 1234" style payment method's last four, or null for gift cards and unknowns. */
    public static String last4Of(String paymentMethod) {
        if (paymentMethod == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{4})(?!.*\\d{4})").matcher(paymentMethod);
        return m.find() ? m.group(1) : null;
    }

    /** True for the Amazon store card, whose statements do not come from a bank export. */
    public static boolean storeCard(String paymentMethod) {
        if (paymentMethod == null) return false;
        String p = paymentMethod.toUpperCase();
        return p.contains("AMAZONPLCC") || p.contains("STORE CARD") || p.contains("SYNCHRONY");
    }
}
