package rg.financialplanning.web.spending;

import rg.financialplanning.spending.AmazonItem;
import rg.financialplanning.spending.Categories;
import rg.financialplanning.spending.Categorizer;
import rg.financialplanning.spending.Kind;
import rg.financialplanning.spending.KindDetector;
import rg.financialplanning.spending.Matcher;
import rg.financialplanning.spending.MerchantNormalizer;
import rg.financialplanning.spending.ParsedFile;
import rg.financialplanning.spending.RawTxn;
import rg.financialplanning.spending.StatementFormat;
import rg.financialplanning.spending.StatementParsers;
import rg.financialplanning.spending.Stored.Account;
import rg.financialplanning.spending.Stored.Item;
import rg.financialplanning.spending.Stored.Match;
import rg.financialplanning.spending.Stored.Refund;
import rg.financialplanning.spending.Stored.Txn;
import rg.financialplanning.web.spending.SpendingRepository.Member;
import rg.financialplanning.web.spending.SpendingRepository.NewItem;
import rg.financialplanning.web.spending.SpendingRepository.NewRefund;
import rg.financialplanning.web.spending.SpendingRepository.NewTxn;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The import pipeline and the views over it: files in, categorised and
 * matched lines out. Every derived decision can be recomputed from the stored
 * rows, so a better rule or a confirmed match only needs {@link #rematch()}.
 */
public class SpendingService {

    public record Upload(String name, byte[] content) {}

    public record FileResult(String file, String format, String account, int rowsRead, int rowsNew, String warning) {}

    public record ImportResult(List<FileResult> files, int rowsRead, int rowsNew) {}

    public record Line(String id, String source, String date, double amount, String category, String categorySource,
                       String merchant, String description, Long accountId, String account, String holder, String kind,
                       boolean counted, boolean excluded, Long matchId, String matchType, String note,
                       String orderId, String product, String paymentMethod, boolean manual) {}

    public record AccountView(long id, String key, String institution, String kind, String label, String last4, String holder,
                              int lines, String firstDate, String lastDate, Map<String, Integer> months) {}

    public record Stats(double storeCardPayments, double storeCardOrders, double storeCardRefunds,
                        int proposedMatches, int uncategorised, int unmatchedPayments, int lines) {}

    public record LinesResponse(List<Line> lines, List<AccountView> accounts, List<String> categories, Stats stats) {}

    public record MatchView(long id, String type, int confidence, String status, String note, List<Line> lines) {}

    public record ReviewResponse(List<MatchView> proposed, List<MatchView> applied, List<Line> uncategorised,
                                 List<Line> unmatchedPayments, List<SpendingRepository.RuleRow> rules) {}

    public record LineUpdate(String category, Boolean counted, String rulePattern) {}

    static final String STATUS_AUTO = "AUTO";
    static final String STATUS_PROPOSED = "PROPOSED";
    static final String STATUS_CONFIRMED = "CONFIRMED";
    static final String STATUS_REJECTED = "REJECTED";
    static final String SOURCE_MATCH = "match";
    static final String STORE_CARD_NOTE = "Amazon store card payment; the orders it paid for are counted instead";

    private final SpendingRepository repo;
    private final Categorizer categorizer = new Categorizer();

    public SpendingService(SpendingRepository repo) {
        this.repo = repo;
    }

    // ---- import ----

    public synchronized ImportResult importFiles(List<Upload> uploads) {
        List<FileResult> results = new ArrayList<>();
        for (Upload u : uploads) expand(u, results);
        rematch();
        int read = 0;
        int added = 0;
        for (FileResult r : results) {
            read += r.rowsRead();
            added += r.rowsNew();
        }
        return new ImportResult(results, read, added);
    }

    private void expand(Upload u, List<FileResult> results) {
        String lower = u.name().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".zip")) {
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(u.content()))) {
                ZipEntry e;
                while ((e = zip.getNextEntry()) != null) {
                    if (e.isDirectory()) continue;
                    String name = e.getName();
                    String ln = name.toLowerCase(Locale.ROOT);
                    if (!(ln.endsWith(".csv") || ln.endsWith(".txt"))) continue;
                    if (ln.contains("/media/")) continue;
                    byte[] bytes = zip.readAllBytes();
                    FileResult r = importOne(new Upload(name, bytes));
                    if (r != null) results.add(r);
                }
            } catch (IOException ex) {
                results.add(new FileResult(u.name(), "zip", null, 0, 0, "could not read the zip: " + ex.getMessage()));
            }
            return;
        }
        if (!(lower.endsWith(".csv") || lower.endsWith(".txt"))) {
            return;
        }
        FileResult r = importOne(u);
        if (r != null) results.add(r);
    }

    private FileResult importOne(Upload u) {
        ParsedFile parsed;
        try {
            parsed = StatementParsers.parse(baseName(u.name()), u.content());
        } catch (RuntimeException ex) {
            return new FileResult(u.name(), StatementFormat.UNKNOWN.label, null, 0, 0, "could not parse: " + ex.getMessage());
        }
        if (parsed.format == StatementFormat.UNKNOWN) {
            // Amazon's export has many CSVs that are not orders; those are silently skipped.
            boolean amazonSideFile = u.name().contains("Your Orders") || u.name().contains("Additional Data");
            return amazonSideFile ? null : new FileResult(u.name(), parsed.format.label, null, 0, 0, "layout not recognised");
        }
        String sha = sha256(u.content());
        List<Categorizer.Rule> rules = repo.categorizerRules();
        switch (parsed.format) {
            case AMAZON_ORDERS -> {
                Set<String> imported = importedCardLast4s();
                long importId = repo.insertImport(u.name(), parsed.format.name(), sha, parsed.items.size(), 0);
                List<NewItem> rows = new ArrayList<>();
                Map<String, Integer> seen = new HashMap<>();
                for (AmazonItem i : parsed.items) {
                    String base = i.orderId() + "|" + i.asin() + "|" + money(i.itemTotal()) + "|" + i.product();
                    int n = seen.merge(base, 1, Integer::sum);
                    Categorizer.Result cat = categorizer.categorizeItem(i, rules);
                    rows.add(new NewItem(i, sha256((base + "|" + n).getBytes(StandardCharsets.UTF_8)), cat.category(), cat.source(),
                            baseCounted(i, imported)));
                }
                int added = repo.insertItems(importId, rows);
                repo.updateImportCounts(importId, rows.size(), added);
                return new FileResult(u.name(), parsed.format.label, "Amazon", rows.size(), added, null);
            }
            case AMAZON_REFUNDS -> {
                long importId = repo.insertImport(u.name(), parsed.format.name(), sha, parsed.refunds.size(), 0);
                List<NewRefund> rows = new ArrayList<>();
                Map<String, Integer> seen = new HashMap<>();
                for (var r : parsed.refunds) {
                    String base = r.orderId() + "|" + r.refundDate() + "|" + money(r.amount());
                    int n = seen.merge(base, 1, Integer::sum);
                    rows.add(new NewRefund(r, sha256((base + "|" + n).getBytes(StandardCharsets.UTF_8)), false));
                }
                int added = repo.insertRefunds(importId, rows);
                repo.updateImportCounts(importId, rows.size(), added);
                return new FileResult(u.name(), parsed.format.label, "Amazon", rows.size(), added, null);
            }
            default -> {
                Account account = resolveAccount(parsed);
                long importId = repo.insertImport(u.name(), parsed.format.name(), sha, parsed.txns.size(), 0);
                List<NewTxn> rows = new ArrayList<>();
                Map<String, Integer> seen = new HashMap<>();
                ParsedFile.AccountKind kind = ParsedFile.AccountKind.valueOf(account.kind());
                for (RawTxn r : parsed.txns) {
                    String base = account.key() + "|" + r.postedDate() + "|" + money(r.amount()) + "|"
                            + r.description().toUpperCase(Locale.ROOT).replaceAll("\\s+", " ") + "|" + (r.reference() == null ? "" : r.reference());
                    int n = seen.merge(base, 1, Integer::sum);
                    rows.add(newTxn(r, kind, sha256((base + "|" + n).getBytes(StandardCharsets.UTF_8)), rules));
                }
                int added = repo.insertTxns(account.id(), importId, rows);
                repo.updateImportCounts(importId, rows.size(), added);
                String warning = parsed.warnings.isEmpty() ? null : String.join("; ", parsed.warnings);
                return new FileResult(u.name(), parsed.format.label, account.label(), rows.size(), added, warning);
            }
        }
    }

    private NewTxn newTxn(RawTxn r, ParsedFile.AccountKind accountKind, String fingerprint, List<Categorizer.Rule> rules) {
        Kind kind = KindDetector.detect(r, accountKind);
        String merchant = merchantOf(r, kind);
        Categorizer.Result cat = categorizer.categorize(kind, merchant, r.description(), r.bankCategory(), rules);
        boolean storeCard = storeCardPayment(r.description());
        return new NewTxn(r, fingerprint, merchant, kind, cat.category(), cat.source(),
                baseExcluded(kind, r.amount(), storeCard), storeCard ? STORE_CARD_NOTE : null);
    }

    static String merchantOf(RawTxn r, Kind kind) {
        if (kind == Kind.P2P) {
            String who = MerchantNormalizer.p2pCounterparty(r.description());
            if (who != null) return (r.amount() < 0 ? "To " : "From ") + who;
        }
        return MerchantNormalizer.normalize(r.description());
    }

    static boolean storeCardPayment(String description) {
        String d = description.toUpperCase(Locale.ROOT);
        return d.contains("STORECRD") || d.contains("STORE CARD") || d.contains("SYNCHRONY") || d.contains("AMAZON") && d.contains("PMT");
    }

    static boolean baseExcluded(Kind kind, double amount, boolean storeCardPayment) {
        return switch (kind) {
            case TRANSFER, INCOME, INTEREST, LOAN_PRINCIPAL -> true;
            case P2P -> amount > 0;
            case PAYMENT -> storeCardPayment;
            case PURCHASE, REFUND, FEE, LOAN_PAYMENT, LOAN_INTEREST, LOAN_ESCROW -> false;
        };
    }

    /** Items count as spending unless the card that paid them is itself imported, in which case the card line counts until a match says otherwise. */
    static boolean baseCounted(AmazonItem i, Set<String> importedCardLast4s) {
        if (i.cancelled() || i.itemTotal() <= 0) return false;
        if (AmazonItem.storeCard(i.paymentMethod())) return true;
        String last4 = i.paymentLast4();
        return last4 == null || !importedCardLast4s.contains(last4);
    }

    private Set<String> importedCardLast4s() {
        Set<String> out = new HashSet<>();
        for (Account a : repo.accounts()) if (a.card() && a.last4() != null) out.add(a.last4());
        return out;
    }

    private Account resolveAccount(ParsedFile parsed) {
        String kind = parsed.accountKind.name();
        if (parsed.format == StatementFormat.BOFA_TEXT_STATEMENT) {
            for (RawTxn r : parsed.txns) {
                if (r.balance() == null) continue;
                Long id = repo.accountWithRow(r.postedDate(), r.amount(), r.balance());
                if (id != null) {
                    for (Account a : repo.accounts()) if (a.id() == id) return a;
                }
            }
            int n = repo.countAccountsWithPrefix("bankofamerica-statement-") + 1;
            String label = "Bank of America " + (parsed.accountKind == ParsedFile.AccountKind.SAVINGS ? "savings" : "checking") + " (statement " + n + ")";
            return repo.ensureAccount("bankofamerica-statement-" + n, parsed.institution, kind, label, null);
        }
        return repo.ensureAccount(parsed.accountKey(), parsed.institution, kind, parsed.accountLabel(), parsed.last4);
    }

    // ---- matching ----

    public synchronized void rematch() {
        rematch(true);
    }

    private void rematch(boolean mayLearn) {
        List<Categorizer.Rule> rules = repo.categorizerRules();
        Set<Long> confirmed = new HashSet<>();
        for (Match m : repo.matches()) if (STATUS_CONFIRMED.equals(m.status())) confirmed.add(m.id());
        repo.deleteMatchesWithStatus(Set.of(STATUS_AUTO, STATUS_PROPOSED));

        Set<String> imported = importedCardLast4s();
        Map<Long, Txn> fresh = new LinkedHashMap<>();
        List<Txn> txns = new ArrayList<>();
        for (Txn t : repo.txns()) {
            if (t.matchId() != null && confirmed.contains(t.matchId())) {
                txns.add(t);
                continue;
            }
            RawTxn raw = new RawTxn(t.postedDate(), t.txnDate(), t.amount(), t.description(), t.bankCategory(), t.bankType(), t.reference(), t.holder(), t.balance());
            Kind kind = KindDetector.detect(raw, ParsedFile.AccountKind.valueOf(t.account().kind()));
            boolean storeCard = storeCardPayment(t.description());
            String category = Categories.current(t.category());
            String source = t.categorySource();
            boolean excluded = t.excluded();
            if (!t.manual()) {
                Categorizer.Result cat = categorizer.categorize(kind, t.merchant(), t.description(), t.bankCategory(), rules);
                category = cat.category();
                source = cat.source();
                excluded = baseExcluded(kind, t.amount(), storeCard);
            }
            Txn f = new Txn(t.id(), t.account(), t.postedDate(), t.txnDate(), t.amount(), t.description(), t.merchant(), t.bankCategory(),
                    t.bankType(), t.reference(), t.holder(), kind, category, source, null, excluded, t.manual(), t.balance(),
                    storeCard ? STORE_CARD_NOTE : null);
            fresh.put(f.id(), f);
            txns.add(f);
        }
        repo.resetTxns(fresh);

        Map<Long, Item> freshItems = new LinkedHashMap<>();
        List<Item> items = new ArrayList<>();
        for (Item i : repo.items()) {
            if (i.matchId() != null && confirmed.contains(i.matchId())) {
                items.add(i);
                continue;
            }
            String category = Categories.current(i.category());
            String source = i.categorySource();
            boolean counted = i.counted();
            if (!i.manual()) {
                Categorizer.Result cat = categorizer.categorizeItem(i.item(), rules);
                category = cat.category();
                source = cat.source();
                counted = baseCounted(i.item(), imported);
            }
            Item f = new Item(i.id(), i.item(), category, source, null, counted, i.manual());
            freshItems.put(f.id(), f);
            items.add(f);
        }
        repo.resetItems(freshItems);

        List<Matcher.Proposal> proposals = Matcher.run(txns, items, repo.rejectedKeys());
        Map<Long, Txn> byId = new HashMap<>();
        for (Txn t : txns) byId.put(t.id(), t);
        Map<Long, Item> itemById = new HashMap<>();
        for (Item i : items) itemById.put(i.id(), i);

        Map<Long, Map<String, Integer>> last4Votes = new HashMap<>();
        for (Matcher.Proposal p : proposals) {
            boolean auto = p.confidence() >= Matcher.AUTO;
            long id = repo.insertMatch(p.type().name(), p.confidence(), auto ? STATUS_AUTO : STATUS_PROPOSED, p.note(), p.txnIds(), p.itemIds());
            if (auto) {
                apply(p.type(), id, p.txnIds(), p.itemIds(), byId, itemById);
            } else if (p.type() == Matcher.Type.AMAZON_CHARGE) {
                Txn line = byId.get(p.txnIds().get(0));
                Item first = itemById.get(p.itemIds().get(0));
                if (line != null && line.account().last4() == null && first != null && first.item().paymentLast4() != null) {
                    last4Votes.computeIfAbsent(line.account().id(), k -> new HashMap<>()).merge(first.item().paymentLast4(), 1, Integer::sum);
                }
            }
        }

        // A card file that does not say its own last four is identified by the Amazon orders its charges fit.
        boolean learned = false;
        if (mayLearn) {
            for (Map.Entry<Long, Map<String, Integer>> e : last4Votes.entrySet()) {
                Map<String, Integer> votes = e.getValue();
                String best = null;
                int bestN = 0;
                int total = 0;
                for (Map.Entry<String, Integer> v : votes.entrySet()) {
                    total += v.getValue();
                    if (v.getValue() > bestN) {
                        bestN = v.getValue();
                        best = v.getKey();
                    }
                }
                if (best != null && bestN >= 2 && bestN * 2 > total) {
                    repo.setAccountLast4(e.getKey(), best);
                    learned = true;
                }
            }
        }
        if (learned) {
            rematch(false);
            return;
        }

        // Amazon refunds count when the order they reverse counts.
        Map<String, Boolean> orderCounted = new HashMap<>();
        for (Item i : repo.items()) orderCounted.merge(i.item().orderId(), i.counted(), Boolean::logicalOr);
        Map<Long, Boolean> refundCounted = new HashMap<>();
        for (Refund r : repo.refunds()) refundCounted.put(r.id(), orderCounted.getOrDefault(r.refund().orderId(), false));
        repo.setRefundsCounted(refundCounted);
    }

    private void apply(Matcher.Type type, long matchId, List<Long> txnIds, List<Long> itemIds, Map<Long, Txn> byId, Map<Long, Item> itemById) {
        switch (type) {
            case CARD_PAYMENT, PAYMENT_REVERSAL, INTERNAL_TRANSFER, P2P_INTERNAL -> {
                String note = switch (type) {
                    case CARD_PAYMENT -> "pays a card that is imported; the card's own lines are counted";
                    case PAYMENT_REVERSAL -> "a card payment and its return cancel out";
                    case INTERNAL_TRANSFER -> "moved between two imported accounts";
                    default -> "paid to another imported account";
                };
                for (Long id : txnIds) repo.setTxnState(id, matchId, true, note);
            }
            case LOAN_PAYMENT -> {
                for (Long id : txnIds) {
                    Txn t = byId.get(id);
                    boolean loanSide = t != null && t.account().loan();
                    repo.setTxnState(id, matchId, loanSide ? t.excluded() : true,
                            loanSide ? "part of a payment seen in checking" : "pays the mortgage; the servicer's own lines are counted");
                }
            }
            case AMAZON_CHARGE -> {
                Txn line = byId.get(txnIds.get(0));
                repo.setTxnState(txnIds.get(0), matchId, true, "paid for " + itemIds.size() + " Amazon item" + (itemIds.size() == 1 ? "" : "s") + ", counted by item instead");
                for (Long id : itemIds) repo.setItemState(id, matchId, true);
                Item first = itemById.get(itemIds.get(0));
                if (line != null && line.account().last4() == null && first != null && first.item().paymentLast4() != null) {
                    repo.setAccountLast4(line.account().id(), first.item().paymentLast4());
                }
            }
            case REFUND_OF, FEE_OF -> {
                Txn from = byId.get(txnIds.get(0));
                Txn to = byId.get(txnIds.get(1));
                if (from == null || to == null) return;
                if (!to.manual()) repo.setTxnCategory(to.id(), from.category(), SOURCE_MATCH, false);
                repo.setTxnState(to.id(), matchId, false, (type == Matcher.Type.REFUND_OF ? "refund of " : "fee on ") + from.merchant() + " " + from.postedDate());
            }
        }
    }

    public synchronized void decide(long matchId, boolean confirm) {
        Match m = repo.match(matchId);
        if (m == null) throw new IllegalArgumentException("No match " + matchId);
        List<Member> members = repo.membersByMatch().getOrDefault(matchId, List.of());
        List<Long> txnIds = new ArrayList<>();
        List<Long> itemIds = new ArrayList<>();
        for (Member mem : members) {
            if (mem.txnId() != null) txnIds.add(mem.txnId());
            if (mem.itemId() != null) itemIds.add(mem.itemId());
        }
        if (confirm) {
            Map<Long, Txn> byId = new HashMap<>();
            for (Txn t : repo.txns()) byId.put(t.id(), t);
            Map<Long, Item> itemById = new HashMap<>();
            for (Item i : repo.items()) itemById.put(i.id(), i);
            apply(Matcher.Type.valueOf(m.type()), matchId, txnIds, itemIds, byId, itemById);
            repo.setMatchStatus(matchId, STATUS_CONFIRMED, null);
        } else {
            String key = new Matcher.Proposal(Matcher.Type.valueOf(m.type()), m.confidence(), txnIds, itemIds, "").key();
            repo.setMatchStatus(matchId, STATUS_REJECTED, key);
        }
        rematch();
    }

    /** Drops a confirmation or rejection so the matcher decides again. */
    public synchronized void forget(long matchId) {
        repo.deleteMatch(matchId);
        rematch();
    }

    // ---- edits ----

    public synchronized void updateLine(String lineId, LineUpdate u) {
        char type = lineId.charAt(0);
        long id = Long.parseLong(lineId.substring(1));
        boolean madeRule = false;
        if (u.rulePattern() != null && !u.rulePattern().isBlank() && u.category() != null) {
            repo.insertRule(u.rulePattern().trim(), u.category(), null);
            madeRule = true;
        }
        switch (type) {
            case 't' -> {
                if (u.category() != null) repo.setTxnCategory(id, u.category(), Categorizer.SOURCE_MANUAL, true);
                if (u.counted() != null) repo.setTxnExcluded(id, !u.counted(), true);
            }
            case 'i' -> {
                if (u.category() != null) repo.setItemCategory(id, u.category(), Categorizer.SOURCE_MANUAL, true);
                if (u.counted() != null) repo.setItemCounted(id, u.counted(), true);
            }
            default -> throw new IllegalArgumentException("Cannot edit " + lineId);
        }
        if (madeRule) rematch();
    }

    public synchronized void deleteRule(long id) {
        repo.deleteRule(id);
        rematch();
    }

    public synchronized void reset() {
        repo.deleteAll();
    }

    // ---- views ----

    public LinesResponse lines(LocalDate from, LocalDate to, boolean all) {
        Map<Long, Match> matches = new HashMap<>();
        for (Match m : repo.matches()) matches.put(m.id(), m);
        List<Txn> txns = repo.txns();
        List<Item> items = repo.items();
        List<Refund> refunds = repo.refunds();

        List<Line> out = new ArrayList<>();
        Map<Long, int[]> accountLines = new HashMap<>();
        Map<Long, String[]> accountRange = new HashMap<>();
        Map<Long, Map<String, Integer>> accountMonths = new HashMap<>();
        double storeCardPayments = 0;
        int unmatchedPayments = 0;
        int uncategorised = 0;
        for (Txn t : txns) {
            long aid = t.account().id();
            accountLines.computeIfAbsent(aid, k -> new int[1])[0]++;
            accountMonths.computeIfAbsent(aid, k -> new TreeMap<>()).merge(t.postedDate().toString().substring(0, 7), 1, Integer::sum);
            String[] range = accountRange.computeIfAbsent(aid, k -> new String[2]);
            String d = t.postedDate().toString();
            if (range[0] == null || d.compareTo(range[0]) < 0) range[0] = d;
            if (range[1] == null || d.compareTo(range[1]) > 0) range[1] = d;
            if (t.kind() == Kind.PAYMENT && STORE_CARD_NOTE.equals(t.note()) && t.amount() < 0) storeCardPayments += -t.amount();
            boolean counted = countedTxn(t);
            if (counted && (t.kind() == Kind.PAYMENT || t.kind() == Kind.LOAN_PAYMENT)) unmatchedPayments++;
            if (counted && Categories.OTHER.equals(t.category())) uncategorised++;
            if (!inRange(t.postedDate(), from, to)) continue;
            if (!all && !counted) continue;
            out.add(txnLine(t, counted, matches));
        }
        Map<String, List<Item>> byOrder = new HashMap<>();
        double storeCardOrders = 0;
        for (Item i : items) {
            byOrder.computeIfAbsent(i.item().orderId(), k -> new ArrayList<>()).add(i);
            if (AmazonItem.storeCard(i.item().paymentMethod()) && !i.item().cancelled()) storeCardOrders += i.item().itemTotal();
            if (i.counted() && Categories.OTHER.equals(i.category())) uncategorised++;
            if (!inRange(i.item().orderDate(), from, to)) continue;
            if (!all && !i.counted()) continue;
            out.add(itemLine(i, matches));
        }
        double storeCardRefunds = 0;
        for (Refund r : refunds) {
            List<Item> order = byOrder.getOrDefault(r.refund().orderId(), List.of());
            boolean storeCard = order.stream().anyMatch(i -> AmazonItem.storeCard(i.item().paymentMethod()));
            if (storeCard) storeCardRefunds += r.refund().amount();
            if (!inRange(r.refund().refundDate(), from, to)) continue;
            if (!all && !r.counted()) continue;
            Item biggest = order.stream().max(Comparator.comparingDouble(i -> i.item().itemTotal())).orElse(null);
            String category = biggest == null ? Categories.SHOPPING : biggest.category();
            String product = biggest == null ? null : biggest.item().product();
            out.add(new Line("r" + r.id(), "amazonRefund", r.refund().refundDate().toString(), r.refund().amount(), category,
                    biggest == null ? Categorizer.SOURCE_NONE : biggest.categorySource(), "AMAZON REFUND", "Amazon refund on order " + r.refund().orderId(),
                    null, "Amazon", null, Kind.REFUND.name(), r.counted(), !r.counted(), null, null, null, r.refund().orderId(), product, null, false));
        }
        out.sort(Comparator.comparing(Line::date).reversed().thenComparing(Line::id));

        List<AccountView> accounts = new ArrayList<>();
        for (Account a : repo.accounts()) {
            String[] range = accountRange.getOrDefault(a.id(), new String[2]);
            accounts.add(new AccountView(a.id(), a.key(), a.institution(), a.kind(), a.label(), a.last4(), a.holder(),
                    accountLines.getOrDefault(a.id(), new int[1])[0], range[0], range[1], accountMonths.getOrDefault(a.id(), Map.of())));
        }
        int proposed = 0;
        for (Match m : matches.values()) if (STATUS_PROPOSED.equals(m.status())) proposed++;
        return new LinesResponse(out, accounts, Categories.ALL,
                new Stats(round(storeCardPayments), round(storeCardOrders), round(storeCardRefunds), proposed, uncategorised, unmatchedPayments, out.size()));
    }

    static boolean countedTxn(Txn t) {
        if (t.excluded()) return false;
        return switch (t.kind()) {
            case PURCHASE, REFUND, FEE, PAYMENT, LOAN_PAYMENT, LOAN_INTEREST, LOAN_ESCROW -> true;
            case P2P -> t.amount() < 0;
            case TRANSFER, INCOME, INTEREST, LOAN_PRINCIPAL -> false;
        };
    }

    private static boolean inRange(LocalDate d, LocalDate from, LocalDate to) {
        return (from == null || !d.isBefore(from)) && (to == null || !d.isAfter(to));
    }

    private static Line txnLine(Txn t, boolean counted, Map<Long, Match> matches) {
        Match m = t.matchId() == null ? null : matches.get(t.matchId());
        String holder = t.holder() != null ? t.holder() : t.account().holder();
        return new Line("t" + t.id(), "txn", t.postedDate().toString(), t.amount(), t.category(), t.categorySource(), t.merchant(),
                t.description(), t.account().id(), t.account().label(), holder, t.kind().name(), counted, t.excluded(),
                t.matchId(), m == null ? null : m.type(), t.note(), null, null, null, t.manual());
    }

    private static Line itemLine(Item i, Map<Long, Match> matches) {
        Match m = i.matchId() == null ? null : matches.get(i.matchId());
        AmazonItem a = i.item();
        String product = a.product().length() > 90 ? a.product().substring(0, 88).trim() + "…" : a.product();
        return new Line("i" + i.id(), "amazon", a.orderDate().toString(), -a.itemTotal(), i.category(), i.categorySource(), "AMAZON",
                product, null, "Amazon", null, Kind.PURCHASE.name(), i.counted(), !i.counted(), i.matchId(), m == null ? null : m.type(),
                i.counted() ? null : (a.cancelled() ? "cancelled" : "paid with an imported card; the card line counts"),
                a.orderId(), a.product(), a.paymentMethod(), i.manual());
    }

    public ReviewResponse review() {
        Map<Long, Match> matches = new HashMap<>();
        for (Match m : repo.matches()) matches.put(m.id(), m);
        Map<Long, Txn> txns = new LinkedHashMap<>();
        for (Txn t : repo.txns()) txns.put(t.id(), t);
        Map<Long, Item> items = new LinkedHashMap<>();
        for (Item i : repo.items()) items.put(i.id(), i);
        Map<Long, List<Member>> members = repo.membersByMatch();

        List<MatchView> proposed = new ArrayList<>();
        List<MatchView> applied = new ArrayList<>();
        for (Match m : matches.values()) {
            if (STATUS_REJECTED.equals(m.status())) continue;
            List<Line> lines = new ArrayList<>();
            for (Member mem : members.getOrDefault(m.id(), List.of())) {
                if (mem.txnId() != null && txns.containsKey(mem.txnId())) {
                    Txn t = txns.get(mem.txnId());
                    lines.add(txnLine(t, countedTxn(t), matches));
                }
                if (mem.itemId() != null && items.containsKey(mem.itemId())) lines.add(itemLine(items.get(mem.itemId()), matches));
            }
            MatchView v = new MatchView(m.id(), m.type(), m.confidence(), m.status(), m.note(), lines);
            (STATUS_PROPOSED.equals(m.status()) ? proposed : applied).add(v);
        }
        proposed.sort(Comparator.comparing((MatchView v) -> v.lines().isEmpty() ? "" : v.lines().get(0).date()).reversed());
        applied.sort(Comparator.comparing((MatchView v) -> v.lines().isEmpty() ? "" : v.lines().get(0).date()).reversed());

        // A payment to a card whose statements start later is not a question: the card is simply not imported for that
        // period, so the payment stands in for its spending and stays out of the queue.
        Map<Long, LocalDate> cardFirstDate = new HashMap<>();
        LocalDate loanFirstDate = null;
        for (Txn t : txns.values()) {
            if (t.account().card()) cardFirstDate.merge(t.account().id(), t.postedDate(), (a, b) -> a.isBefore(b) ? a : b);
            if (t.account().loan() && (loanFirstDate == null || t.postedDate().isBefore(loanFirstDate))) loanFirstDate = t.postedDate();
        }
        List<Account> cards = new ArrayList<>();
        for (Account a : repo.accounts()) if (a.card() && cardFirstDate.containsKey(a.id())) cards.add(a);

        List<Line> uncategorised = new ArrayList<>();
        List<Line> unmatchedPayments = new ArrayList<>();
        for (Txn t : txns.values()) {
            boolean counted = countedTxn(t);
            if (!counted) continue;
            if (t.kind() == Kind.PAYMENT) {
                if (!beforeCardCoverage(t, cards, cardFirstDate)) unmatchedPayments.add(txnLine(t, true, matches));
            } else if (t.kind() == Kind.LOAN_PAYMENT) {
                if (loanFirstDate == null || !t.postedDate().isBefore(loanFirstDate.minusDays(7))) unmatchedPayments.add(txnLine(t, true, matches));
            } else if (Categories.OTHER.equals(t.category())) {
                uncategorised.add(txnLine(t, true, matches));
            }
        }
        for (Item i : items.values()) if (i.counted() && Categories.OTHER.equals(i.category())) uncategorised.add(itemLine(i, matches));
        uncategorised.sort(Comparator.comparing(Line::amount));
        unmatchedPayments.sort(Comparator.comparing(Line::date).reversed());
        return new ReviewResponse(proposed, applied, uncategorised, unmatchedPayments, repo.rules());
    }

    /** True when the payment names an imported card (by bank or last four) whose lines begin more than a week after it. */
    static boolean beforeCardCoverage(Txn payment, List<Account> cards, Map<Long, LocalDate> cardFirstDate) {
        String d = payment.description().toUpperCase(Locale.ROOT);
        for (Account card : cards) {
            boolean named = (card.last4() != null && d.contains(card.last4()))
                    || d.contains(card.institution().toUpperCase(Locale.ROOT).split(" ")[0])
                    || (card.institution().contains("Bank of America") && (d.contains("BOFA") || d.contains("BK OF AMER")))
                    || card.institution().equals(payment.account().institution());
            if (!named) continue;
            LocalDate first = cardFirstDate.get(card.id());
            if (first != null && payment.postedDate().isBefore(first.minusDays(7))) return true;
        }
        return false;
    }

    public List<SpendingRepository.ImportRecord> imports() {
        return repo.imports();
    }

    public List<Account> accounts() {
        return repo.accounts();
    }

    public synchronized void updateAccount(long id, String label, String holder, String last4) {
        repo.updateAccount(id, label, holder, last4);
        rematch();
    }

    // ---- helpers ----

    private static String baseName(String path) {
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return slash < 0 ? path : path.substring(slash + 1);
    }

    private static String money(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    static String sha256(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(bytes);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
