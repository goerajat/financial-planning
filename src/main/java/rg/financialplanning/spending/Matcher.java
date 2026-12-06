package rg.financialplanning.spending;

import rg.financialplanning.spending.Stored.Item;
import rg.financialplanning.spending.Stored.Txn;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Finds the lines that describe the same money twice, or that belong
 * together, and proposes what to do about each. Pure: it reads the rows and
 * returns proposals; the service decides what is applied.
 */
public final class Matcher {

    public enum Type {
        /** A checking debit that paid a card: both become transfers. */
        CARD_PAYMENT,
        /** A checking debit that paid a mortgage whose own history is imported: the debit steps aside for the split lines. */
        LOAN_PAYMENT,
        /** A card payment that bounced and was taken back: the two card lines cancel. */
        PAYMENT_REVERSAL,
        /** Money moved between two imported accounts. */
        INTERNAL_TRANSFER,
        /** A Zelle or Venmo pair between two imported accounts. */
        P2P_INTERNAL,
        /** A card line that paid for Amazon items: the items are counted instead. */
        AMAZON_CHARGE,
        /** A card credit that reverses an earlier purchase: it takes that purchase's category. */
        REFUND_OF,
        /** A fee charged for a purchase: it takes that purchase's category. */
        FEE_OF
    }

    /** At or above this confidence a proposal is applied without asking. */
    public static final int AUTO = 90;

    public record Proposal(Type type, int confidence, List<Long> txnIds, List<Long> itemIds, String note) {
        public String key() {
            StringBuilder sb = new StringBuilder(type.name());
            txnIds.stream().sorted().forEach(id -> sb.append(",t").append(id));
            itemIds.stream().sorted().forEach(id -> sb.append(",i").append(id));
            return sb.toString();
        }
    }

    private static final Pattern AMAZON = Pattern.compile("AMAZON|AMZN");
    private static final Pattern NOT_ORDER = Pattern.compile("WEB SERVICES|AWS|PRIME VIDEO|PRIMEVIDEO|PRIME MEMBER|KINDLE|AUDIBLE|MUSIC");
    private static final Pattern FX_FEE = Pattern.compile("FOREIGN TRANSACTION FEE");

    private Matcher() {}

    public static List<Proposal> run(List<Txn> txns, List<Item> items, Set<String> rejectedKeys) {
        List<Proposal> out = new ArrayList<>();
        Set<Long> usedTxns = new HashSet<>();
        Set<Long> usedItems = new HashSet<>();
        Set<String> rejected = rejectedKeys == null ? Set.of() : rejectedKeys;

        // Already-decided pairs stay as they are.
        for (Txn t : txns) if (t.matchId() != null) usedTxns.add(t.id());
        for (Item i : items) if (i.matchId() != null) usedItems.add(i.id());

        paymentReversals(txns, usedTxns, rejected, out);
        cardPayments(txns, usedTxns, rejected, out);
        loanPayments(txns, usedTxns, rejected, out);
        transfers(txns, usedTxns, rejected, out);
        amazonCharges(txns, items, usedTxns, usedItems, rejected, out);
        refunds(txns, rejected, out);
        fees(txns, rejected, out);
        return out;
    }

    private static boolean institutionNamed(String description, String institution) {
        String d = description.toUpperCase();
        String i = institution.toUpperCase();
        if (i.contains("BANK OF AMERICA")) return d.contains("BANK OF AMERICA") || d.contains("BOFA") || d.contains("BK OF AMER");
        return d.contains(i.split(" ")[0]);
    }

    /** A payment credit on a card and a returned-payment debit of the same amount within ten days cancel out. */
    private static void paymentReversals(List<Txn> txns, Set<Long> used, Set<String> rejected, List<Proposal> out) {
        List<Txn> debits = new ArrayList<>();
        for (Txn t : txns) {
            if (t.kind() == Kind.PAYMENT && t.account().card() && t.amount() < 0 && !used.contains(t.id())) debits.add(t);
        }
        for (Txn debit : debits) {
            Txn best = null;
            long bestGap = Long.MAX_VALUE;
            for (Txn credit : txns) {
                if (credit.kind() != Kind.PAYMENT || credit.account().id() != debit.account().id() || credit.amount() <= 0) continue;
                if (used.contains(credit.id()) || !sameAmount(credit.amount(), -debit.amount())) continue;
                long gap = Math.abs(ChronoUnit.DAYS.between(credit.postedDate(), debit.postedDate()));
                if (gap > 10 || gap >= bestGap) continue;
                best = credit;
                bestGap = gap;
            }
            if (best == null) continue;
            Proposal p = new Proposal(Type.PAYMENT_REVERSAL, 97, List.of(best.id(), debit.id()), List.of(),
                    "a card payment and its return, " + bestGap + " days apart");
            if (rejected.contains(p.key())) continue;
            used.add(best.id());
            used.add(debit.id());
            out.add(p);
        }
    }

    private static void cardPayments(List<Txn> txns, Set<Long> used, Set<String> rejected, List<Proposal> out) {
        List<Txn> credits = new ArrayList<>();
        List<Txn> debits = new ArrayList<>();
        for (Txn t : txns) {
            if (t.kind() != Kind.PAYMENT || used.contains(t.id())) continue;
            if (t.account().card() && t.amount() > 0) credits.add(t);
            if (!t.account().card() && t.amount() < 0) debits.add(t);
        }
        credits.sort(Comparator.comparing(Txn::postedDate));
        for (Txn credit : credits) {
            Txn best = null;
            int bestScore = -1;
            long bestGap = Long.MAX_VALUE;
            for (Txn debit : debits) {
                if (used.contains(debit.id()) || !sameAmount(-debit.amount(), credit.amount())) continue;
                long gap = ChronoUnit.DAYS.between(debit.postedDate(), credit.postedDate());
                if (gap < -8 || gap > 7) continue;
                String cardLast4 = credit.account().last4();
                int score;
                if (cardLast4 != null && debit.description().contains(cardLast4)) score = 99;
                else if (institutionNamed(debit.description(), credit.account().institution())) score = 99;
                else if (debit.account().institution().equals(credit.account().institution())) score = 95;
                else score = 80;
                long absGap = Math.abs(gap);
                if (score > bestScore || (score == bestScore && absGap < bestGap)) {
                    best = debit;
                    bestScore = score;
                    bestGap = absGap;
                }
            }
            if (best == null) continue;
            Proposal p = new Proposal(Type.CARD_PAYMENT, bestScore, List.of(best.id(), credit.id()), List.of(),
                    bestScore >= AUTO ? "payment named the card's bank, same amount" : "same amount within a week, bank not named");
            if (rejected.contains(p.key())) continue;
            used.add(best.id());
            used.add(credit.id());
            out.add(p);
        }
    }

    /**
     * A loan-payment debit in checking against the servicer's lines for the same payment: the lines of one
     * payment (same day, same wording before the part suffix), or every line of that day when several
     * payments posted together, must add up to the debit within five days either way.
     */
    private static void loanPayments(List<Txn> txns, Set<Long> used, Set<String> rejected, List<Proposal> out) {
        List<Txn> debits = new ArrayList<>();
        Map<String, List<Txn>> byPayment = new TreeMap<>();
        Map<LocalDate, List<Txn>> byDay = new TreeMap<>();
        for (Txn t : txns) {
            if (used.contains(t.id())) continue;
            if (t.account().loan() && t.amount() < 0) {
                int dot = t.description().indexOf(" · ");
                String base = dot < 0 ? t.description() : t.description().substring(0, dot);
                byPayment.computeIfAbsent(t.account().id() + "|" + t.postedDate() + "|" + base, k -> new ArrayList<>()).add(t);
                byDay.computeIfAbsent(t.postedDate(), k -> new ArrayList<>()).add(t);
            } else if (!t.account().loan() && t.kind() == Kind.LOAN_PAYMENT && t.amount() < 0) {
                debits.add(t);
            }
        }
        if (debits.isEmpty() || byPayment.isEmpty()) return;
        List<List<Txn>> groups = new ArrayList<>(byPayment.values());
        for (List<Txn> day : byDay.values()) if (day.size() > 1) groups.add(day);
        debits.sort(Comparator.comparing(Txn::postedDate));
        for (Txn debit : debits) {
            List<Txn> best = null;
            long bestGap = Long.MAX_VALUE;
            for (List<Txn> group : groups) {
                if (group.stream().anyMatch(t -> used.contains(t.id()))) continue;
                double total = group.stream().mapToDouble(Txn::amount).sum();
                if (!sameAmount(total, debit.amount())) continue;
                long gap = Math.abs(ChronoUnit.DAYS.between(debit.postedDate(), group.get(0).postedDate()));
                if (gap > 5 || gap >= bestGap) continue;
                best = group;
                bestGap = gap;
            }
            if (best == null) continue;
            List<Long> ids = new ArrayList<>();
            ids.add(debit.id());
            for (Txn t : best) ids.add(t.id());
            Proposal p = new Proposal(Type.LOAN_PAYMENT, 95, ids, List.of(), "pays the mortgage; its interest is counted from the servicer's own lines");
            if (rejected.contains(p.key())) continue;
            used.addAll(ids);
            out.add(p);
        }
    }

    private static void transfers(List<Txn> txns, Set<Long> used, Set<String> rejected, List<Proposal> out) {
        for (Kind kind : new Kind[] {Kind.TRANSFER, Kind.P2P}) {
            List<Txn> outs = new ArrayList<>();
            List<Txn> ins = new ArrayList<>();
            for (Txn t : txns) {
                if (t.kind() != kind || used.contains(t.id())) continue;
                (t.amount() < 0 ? outs : ins).add(t);
            }
            outs.sort(Comparator.comparing(Txn::postedDate));
            int window = kind == Kind.TRANSFER ? 3 : 2;
            for (Txn o : outs) {
                Txn best = null;
                long bestGap = Long.MAX_VALUE;
                for (Txn i : ins) {
                    if (used.contains(i.id()) || i.account().id() == o.account().id()) continue;
                    if (!sameAmount(-o.amount(), i.amount())) continue;
                    long gap = Math.abs(ChronoUnit.DAYS.between(o.postedDate(), i.postedDate()));
                    if (gap > window) continue;
                    if (gap < bestGap) {
                        best = i;
                        bestGap = gap;
                    }
                }
                if (best == null) continue;
                boolean p2p = kind == Kind.P2P;
                Proposal p = new Proposal(p2p ? Type.P2P_INTERNAL : Type.INTERNAL_TRANSFER, p2p ? 80 : 95,
                        List.of(o.id(), best.id()), List.of(),
                        p2p ? "a Zelle or Venmo payment and a receipt of the same amount in another imported account"
                            : "same amount left one imported account and arrived in another");
                if (rejected.contains(p.key())) continue;
                used.add(o.id());
                used.add(best.id());
                out.add(p);
            }
        }
    }

    private static boolean amazonOrderLine(Txn t) {
        String m = t.merchant().toUpperCase();
        return AMAZON.matcher(m).find() && !NOT_ORDER.matcher(m).find();
    }

    private static void amazonCharges(List<Txn> txns, List<Item> items, Set<Long> usedTxns, Set<Long> usedItems,
                                      Set<String> rejected, List<Proposal> out) {
        // Candidate groups: items of one order shipped together, then the whole order, then each item alone.
        Map<String, List<Item>> byOrder = new TreeMap<>();
        for (Item i : items) {
            if (usedItems.contains(i.id()) || i.item().cancelled() || i.item().itemTotal() <= 0) continue;
            byOrder.computeIfAbsent(i.item().orderId(), k -> new ArrayList<>()).add(i);
        }
        List<List<Item>> groups = new ArrayList<>();
        for (List<Item> order : byOrder.values()) {
            Map<LocalDate, List<Item>> byShip = new HashMap<>();
            for (Item i : order) byShip.computeIfAbsent(i.item().shipDate(), k -> new ArrayList<>()).add(i);
            if (byShip.size() > 1) groups.addAll(byShip.values());
            groups.add(order);
            if (order.size() > 1) for (Item i : order) groups.add(List.of(i));
        }

        List<Txn> lines = new ArrayList<>();
        for (Txn t : txns) {
            if (t.kind() == Kind.PURCHASE && t.account().card() && !usedTxns.contains(t.id()) && amazonOrderLine(t)) lines.add(t);
        }
        lines.sort(Comparator.comparing(Txn::txnDate));
        for (Txn line : lines) {
            double want = -line.amount();
            List<Item> best = null;
            int bestScore = -1;
            long bestGap = Long.MAX_VALUE;
            for (List<Item> g : groups) {
                if (g.stream().anyMatch(i -> usedItems.contains(i.id()))) continue;
                double sum = 0;
                for (Item i : g) sum += i.item().itemTotal();
                if (!sameAmount(sum, want)) continue;
                AmazonItem first = g.get(0).item();
                LocalDate when = first.shipDate() != null ? first.shipDate() : first.orderDate();
                long gap = ChronoUnit.DAYS.between(when, line.txnDate());
                if (gap < -3 || gap > 14) continue;
                String cardLast4 = line.account().last4();
                String payLast4 = first.paymentLast4();
                int score;
                if (cardLast4 != null && payLast4 != null) {
                    if (!cardLast4.equals(payLast4)) continue;
                    score = 97;
                } else {
                    score = 85;
                }
                if (AmazonItem.storeCard(first.paymentMethod())) continue;
                long absGap = Math.abs(gap);
                if (score > bestScore || (score == bestScore && absGap < bestGap)) {
                    best = g;
                    bestScore = score;
                    bestGap = absGap;
                }
            }
            if (best == null) continue;
            List<Long> itemIds = best.stream().map(Item::id).toList();
            String note = bestScore >= AUTO
                    ? "card last four and amount agree with the order"
                    : "amount agrees with the order; the card's last four is not known";
            Proposal p = new Proposal(Type.AMAZON_CHARGE, bestScore, List.of(line.id()), itemIds, note);
            if (rejected.contains(p.key())) continue;
            usedTxns.add(line.id());
            usedItems.addAll(itemIds);
            out.add(p);
        }
    }

    private static void refunds(List<Txn> txns, Set<String> rejected, List<Proposal> out) {
        Set<Long> usedPurchases = new HashSet<>();
        for (Txn refund : txns) {
            if (refund.kind() != Kind.REFUND || refund.amount() <= 0 || refund.matchId() != null) continue;
            Txn best = null;
            long bestGap = Long.MAX_VALUE;
            for (Txn buy : txns) {
                if (buy.kind() != Kind.PURCHASE || buy.account().id() != refund.account().id()) continue;
                if (usedPurchases.contains(buy.id()) || !sameAmount(-buy.amount(), refund.amount())) continue;
                if (!buy.merchant().equals(refund.merchant())) continue;
                long gap = ChronoUnit.DAYS.between(buy.postedDate(), refund.postedDate());
                if (gap < -5 || gap > 120) continue;
                if (Math.abs(gap) < bestGap) {
                    best = buy;
                    bestGap = Math.abs(gap);
                }
            }
            if (best == null) continue;
            Proposal p = new Proposal(Type.REFUND_OF, 96, List.of(best.id(), refund.id()), List.of(),
                    "same merchant and amount, " + bestGap + " days apart");
            if (rejected.contains(p.key())) continue;
            usedPurchases.add(best.id());
            out.add(p);
        }
    }

    private static void fees(List<Txn> txns, Set<String> rejected, List<Proposal> out) {
        for (Txn fee : txns) {
            if (fee.kind() != Kind.FEE || fee.matchId() != null || !FX_FEE.matcher(fee.description().toUpperCase()).find()) continue;
            Txn best = null;
            double bestDiff = Double.MAX_VALUE;
            for (Txn buy : txns) {
                if (buy.kind() != Kind.PURCHASE || buy.account().id() != fee.account().id()) continue;
                long gap = Math.abs(ChronoUnit.DAYS.between(buy.txnDate(), fee.txnDate()));
                if (gap > 3) continue;
                double expected = Math.round(-buy.amount() * 3) / 100.0;
                double diff = Math.abs(expected + fee.amount());
                if (diff > 0.02) continue;
                if (diff < bestDiff) {
                    best = buy;
                    bestDiff = diff;
                }
            }
            if (best == null) continue;
            Proposal p = new Proposal(Type.FEE_OF, 95, List.of(best.id(), fee.id()), List.of(),
                    "three percent of a purchase on the same day");
            if (rejected.contains(p.key())) continue;
            out.add(p);
        }
    }

    static boolean sameAmount(double a, double b) {
        return Math.abs(a - b) < 0.015;
    }
}
