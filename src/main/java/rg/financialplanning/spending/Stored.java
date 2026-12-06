package rg.financialplanning.spending;

import java.time.LocalDate;

/** The rows as the store holds them, with their ids, for the matcher and the views. */
public final class Stored {

    private Stored() {}

    public record Account(long id, String key, String institution, String kind, String label, String last4, String holder) {
        public boolean card() {
            return "CARD".equals(kind);
        }

        public boolean loan() {
            return "LOAN".equals(kind);
        }
    }

    public record Txn(
            long id,
            Account account,
            LocalDate postedDate,
            LocalDate txnDate,
            double amount,
            String description,
            String merchant,
            String bankCategory,
            String bankType,
            String reference,
            String holder,
            Kind kind,
            String category,
            String categorySource,
            Long matchId,
            boolean excluded,
            boolean manual,
            Double balance,
            String note) {

        public Txn withCategory(String category, String source) {
            return new Txn(id, account, postedDate, txnDate, amount, description, merchant, bankCategory, bankType,
                    reference, holder, kind, category, source, matchId, excluded, manual, balance, note);
        }

        public Txn withMatch(Long matchId, boolean excluded, String note) {
            return new Txn(id, account, postedDate, txnDate, amount, description, merchant, bankCategory, bankType,
                    reference, holder, kind, category, categorySource, matchId, excluded, manual, balance, note);
        }
    }

    public record Item(
            long id,
            AmazonItem item,
            String category,
            String categorySource,
            Long matchId,
            boolean counted,
            boolean manual) {

        public Item withMatch(Long matchId, boolean counted) {
            return new Item(id, item, category, categorySource, matchId, counted, manual);
        }
    }

    public record Refund(long id, AmazonRefund refund, boolean counted) {}

    public record Match(long id, String type, int confidence, String status, String note, String createdAt) {}
}
