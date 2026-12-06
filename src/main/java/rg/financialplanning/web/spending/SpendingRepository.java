package rg.financialplanning.web.spending;

import rg.financialplanning.spending.AmazonItem;
import rg.financialplanning.spending.AmazonRefund;
import rg.financialplanning.spending.Categorizer;
import rg.financialplanning.spending.Kind;
import rg.financialplanning.spending.RawTxn;
import rg.financialplanning.spending.Stored;
import rg.financialplanning.spending.Stored.Account;
import rg.financialplanning.spending.Stored.Item;
import rg.financialplanning.spending.Stored.Match;
import rg.financialplanning.spending.Stored.Refund;
import rg.financialplanning.spending.Stored.Txn;
import rg.financialplanning.web.db.Database;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** SQLite access for the spend_* tables. */
public class SpendingRepository {

    public record NewTxn(RawTxn raw, String fingerprint, String merchant, Kind kind, String category,
                         String categorySource, boolean excluded, String note) {}

    public record NewItem(AmazonItem item, String fingerprint, String category, String categorySource, boolean counted) {}

    public record NewRefund(AmazonRefund refund, String fingerprint, boolean counted) {}

    public record ImportRecord(long id, String fileName, String format, String sha256, String importedAt, int rowsRead, int rowsNew) {}

    public record Member(long matchId, Long txnId, Long itemId) {}

    private final Database db;

    public SpendingRepository(Database db) {
        this.db = db;
    }

    // ---- accounts ----

    public List<Account> accounts() {
        return db.read(c -> {
            List<Account> out = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT id, key, institution, kind, label, last4, holder FROM spend_accounts ORDER BY institution, kind, label")) {
                while (rs.next()) out.add(account(rs));
            }
            return out;
        });
    }

    private static Account account(ResultSet rs) throws SQLException {
        return new Account(rs.getLong("id"), rs.getString("key"), rs.getString("institution"), rs.getString("kind"),
                rs.getString("label"), rs.getString("last4"), rs.getString("holder"));
    }

    public Account ensureAccount(String key, String institution, String kind, String label, String last4) {
        return db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, key, institution, kind, label, last4, holder FROM spend_accounts WHERE key = ?")) {
                ps.setString(1, key);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) return account(rs);
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO spend_accounts(key, institution, kind, label, last4, holder, created_at) VALUES (?,?,?,?,?,NULL,?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, key);
                ps.setString(2, institution);
                ps.setString(3, kind);
                ps.setString(4, label);
                ps.setString(5, last4);
                ps.setString(6, Instant.now().toString());
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    keys.next();
                    return new Account(keys.getLong(1), key, institution, kind, label, last4, null);
                }
            }
        });
    }

    public void updateAccount(long id, String label, String holder, String last4) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE spend_accounts SET label = ?, holder = ?, last4 = ? WHERE id = ?")) {
                ps.setString(1, label);
                ps.setString(2, blank(holder) ? null : holder);
                ps.setString(3, blank(last4) ? null : last4);
                ps.setLong(4, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void setAccountLast4(long id, String last4) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE spend_accounts SET last4 = ? WHERE id = ? AND last4 IS NULL")) {
                ps.setString(1, last4);
                ps.setLong(2, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** The account that already holds a line with this date, amount and running balance, or null. */
    public Long accountWithRow(LocalDate date, double amount, double balance) {
        return db.read(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT account_id FROM spend_txns WHERE posted_date = ? AND ABS(amount - ?) < 0.005 AND balance IS NOT NULL AND ABS(balance - ?) < 0.005 LIMIT 1")) {
                ps.setString(1, date.toString());
                ps.setDouble(2, amount);
                ps.setDouble(3, balance);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : null;
                }
            }
        });
    }

    public int countAccountsWithPrefix(String prefix) {
        return db.read(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM spend_accounts WHERE key LIKE ?")) {
                ps.setString(1, prefix + "%");
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    // ---- imports ----

    public long insertImport(String fileName, String format, String sha, int rowsRead, int rowsNew) {
        return db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO spend_imports(file_name, format, sha256, imported_at, rows_read, rows_new) VALUES (?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, fileName);
                ps.setString(2, format);
                ps.setString(3, sha);
                ps.setString(4, Instant.now().toString());
                ps.setInt(5, rowsRead);
                ps.setInt(6, rowsNew);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    keys.next();
                    return keys.getLong(1);
                }
            }
        });
    }

    public void updateImportCounts(long id, int rowsRead, int rowsNew) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE spend_imports SET rows_read = ?, rows_new = ? WHERE id = ?")) {
                ps.setInt(1, rowsRead);
                ps.setInt(2, rowsNew);
                ps.setLong(3, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public List<ImportRecord> imports() {
        return db.read(c -> {
            List<ImportRecord> out = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT id, file_name, format, sha256, imported_at, rows_read, rows_new FROM spend_imports ORDER BY id DESC")) {
                while (rs.next()) {
                    out.add(new ImportRecord(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6), rs.getInt(7)));
                }
            }
            return out;
        });
    }

    // ---- transactions ----

    public int insertTxns(long accountId, long importId, List<NewTxn> rows) {
        return db.inTransaction(c -> {
            int inserted = 0;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT OR IGNORE INTO spend_txns(account_id, import_id, posted_date, txn_date, amount, description, merchant, " +
                    "bank_category, bank_type, reference, holder, fingerprint, kind, category, category_source, excluded, balance, note) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
                for (NewTxn n : rows) {
                    RawTxn r = n.raw();
                    ps.setLong(1, accountId);
                    ps.setLong(2, importId);
                    ps.setString(3, r.postedDate().toString());
                    ps.setString(4, r.txnDate().toString());
                    ps.setDouble(5, r.amount());
                    ps.setString(6, r.description());
                    ps.setString(7, n.merchant());
                    ps.setString(8, r.bankCategory());
                    ps.setString(9, r.bankType());
                    ps.setString(10, r.reference());
                    ps.setString(11, r.holder());
                    ps.setString(12, n.fingerprint());
                    ps.setString(13, n.kind().name());
                    ps.setString(14, n.category());
                    ps.setString(15, n.categorySource());
                    ps.setInt(16, n.excluded() ? 1 : 0);
                    if (r.balance() == null) ps.setNull(17, java.sql.Types.REAL); else ps.setDouble(17, r.balance());
                    ps.setString(18, n.note());
                    inserted += ps.executeUpdate();
                }
            }
            return inserted;
        });
    }

    private static final String TXN_SELECT =
            "SELECT t.id, t.posted_date, t.txn_date, t.amount, t.description, t.merchant, t.bank_category, t.bank_type, t.reference, " +
            "t.holder, t.kind, t.category, t.category_source, t.match_id, t.excluded, t.manual, t.balance, t.note, " +
            "a.id, a.key, a.institution, a.kind, a.label, a.last4, a.holder " +
            "FROM spend_txns t JOIN spend_accounts a ON a.id = t.account_id ";

    public List<Txn> txns() {
        return db.read(c -> {
            List<Txn> out = new ArrayList<>();
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(TXN_SELECT + "ORDER BY t.posted_date, t.id")) {
                while (rs.next()) out.add(txn(rs));
            }
            return out;
        });
    }

    private static Txn txn(ResultSet rs) throws SQLException {
        Account a = new Account(rs.getLong(19), rs.getString(20), rs.getString(21), rs.getString(22), rs.getString(23), rs.getString(24), rs.getString(25));
        long matchId = rs.getLong(14);
        boolean noMatch = rs.wasNull();
        double balance = rs.getDouble(17);
        boolean noBalance = rs.wasNull();
        return new Txn(rs.getLong(1), a, LocalDate.parse(rs.getString(2)), LocalDate.parse(rs.getString(3)), rs.getDouble(4),
                rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10),
                Kind.valueOf(rs.getString(11)), rs.getString(12), rs.getString(13), noMatch ? null : matchId,
                rs.getInt(15) == 1, rs.getInt(16) == 1, noBalance ? null : balance, rs.getString(18));
    }

    public void setTxnState(long id, Long matchId, boolean excluded, String note) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE spend_txns SET match_id = ?, excluded = ?, note = ? WHERE id = ?")) {
                if (matchId == null) ps.setNull(1, java.sql.Types.INTEGER); else ps.setLong(1, matchId);
                ps.setInt(2, excluded ? 1 : 0);
                ps.setString(3, note);
                ps.setLong(4, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void setTxnCategory(long id, String category, String source, boolean manual) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE spend_txns SET category = ?, category_source = ?, manual = ? WHERE id = ?")) {
                ps.setString(1, category);
                ps.setString(2, source);
                ps.setInt(3, manual ? 1 : 0);
                ps.setLong(4, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void setTxnExcluded(long id, boolean excluded, boolean manual) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE spend_txns SET excluded = ?, manual = ? WHERE id = ?")) {
                ps.setInt(1, excluded ? 1 : 0);
                ps.setInt(2, manual ? 1 : 0);
                ps.setLong(3, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Recomputed baseline for every line not pinned by hand or by a confirmed match. */
    public void resetTxns(Map<Long, Txn> fresh) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE spend_txns SET kind = ?, category = ?, category_source = ?, excluded = ?, match_id = NULL, note = ? WHERE id = ?")) {
                for (Txn t : fresh.values()) {
                    ps.setString(1, t.kind().name());
                    ps.setString(2, t.category());
                    ps.setString(3, t.categorySource());
                    ps.setInt(4, t.excluded() ? 1 : 0);
                    ps.setString(5, t.note());
                    ps.setLong(6, t.id());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        });
    }

    // ---- amazon ----

    public int insertItems(long importId, List<NewItem> rows) {
        return db.inTransaction(c -> {
            int inserted = 0;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT OR IGNORE INTO spend_amazon_items(import_id, order_id, order_date, ship_date, asin, product, department, quantity, " +
                    "item_total, payment_method, payment_last4, website, status, fingerprint, category, category_source, counted) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
                for (NewItem n : rows) {
                    AmazonItem i = n.item();
                    ps.setLong(1, importId);
                    ps.setString(2, i.orderId());
                    ps.setString(3, i.orderDate().toString());
                    ps.setString(4, i.shipDate() == null ? null : i.shipDate().toString());
                    ps.setString(5, i.asin());
                    ps.setString(6, i.product());
                    ps.setString(7, i.department());
                    ps.setInt(8, i.quantity());
                    ps.setDouble(9, i.itemTotal());
                    ps.setString(10, i.paymentMethod());
                    ps.setString(11, i.paymentLast4());
                    ps.setString(12, i.website());
                    ps.setString(13, i.status());
                    ps.setString(14, n.fingerprint());
                    ps.setString(15, n.category());
                    ps.setString(16, n.categorySource());
                    ps.setInt(17, n.counted() ? 1 : 0);
                    inserted += ps.executeUpdate();
                }
            }
            return inserted;
        });
    }

    public List<Item> items() {
        return db.read(c -> {
            List<Item> out = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT id, order_id, order_date, ship_date, asin, product, department, quantity, item_total, " +
                         "payment_method, payment_last4, website, status, category, category_source, match_id, counted, manual " +
                         "FROM spend_amazon_items ORDER BY order_date, order_id, id")) {
                while (rs.next()) {
                    String ship = rs.getString(4);
                    AmazonItem item = new AmazonItem(rs.getString(2), LocalDate.parse(rs.getString(3)),
                            ship == null ? null : LocalDate.parse(ship), rs.getString(5), rs.getString(6), rs.getString(7),
                            rs.getInt(8), rs.getDouble(9), rs.getString(10), rs.getString(11), rs.getString(12), rs.getString(13));
                    long matchId = rs.getLong(16);
                    boolean noMatch = rs.wasNull();
                    out.add(new Item(rs.getLong(1), item, rs.getString(14), rs.getString(15), noMatch ? null : matchId,
                            rs.getInt(17) == 1, rs.getInt(18) == 1));
                }
            }
            return out;
        });
    }

    public void setItemState(long id, Long matchId, boolean counted) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE spend_amazon_items SET match_id = ?, counted = ? WHERE id = ?")) {
                if (matchId == null) ps.setNull(1, java.sql.Types.INTEGER); else ps.setLong(1, matchId);
                ps.setInt(2, counted ? 1 : 0);
                ps.setLong(3, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void setItemCategory(long id, String category, String source, boolean manual) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE spend_amazon_items SET category = ?, category_source = ?, manual = ? WHERE id = ?")) {
                ps.setString(1, category);
                ps.setString(2, source);
                ps.setInt(3, manual ? 1 : 0);
                ps.setLong(4, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void setItemCounted(long id, boolean counted, boolean manual) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE spend_amazon_items SET counted = ?, manual = ? WHERE id = ?")) {
                ps.setInt(1, counted ? 1 : 0);
                ps.setInt(2, manual ? 1 : 0);
                ps.setLong(3, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void resetItems(Map<Long, Item> fresh) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE spend_amazon_items SET category = ?, category_source = ?, counted = ?, match_id = NULL WHERE id = ?")) {
                for (Item i : fresh.values()) {
                    ps.setString(1, i.category());
                    ps.setString(2, i.categorySource());
                    ps.setInt(3, i.counted() ? 1 : 0);
                    ps.setLong(4, i.id());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        });
    }

    public int insertRefunds(long importId, List<NewRefund> rows) {
        return db.inTransaction(c -> {
            int inserted = 0;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT OR IGNORE INTO spend_amazon_refunds(import_id, order_id, refund_date, amount, fingerprint, counted) VALUES (?,?,?,?,?,?)")) {
                for (NewRefund n : rows) {
                    ps.setLong(1, importId);
                    ps.setString(2, n.refund().orderId());
                    ps.setString(3, n.refund().refundDate().toString());
                    ps.setDouble(4, n.refund().amount());
                    ps.setString(5, n.fingerprint());
                    ps.setInt(6, n.counted() ? 1 : 0);
                    inserted += ps.executeUpdate();
                }
            }
            return inserted;
        });
    }

    public List<Refund> refunds() {
        return db.read(c -> {
            List<Refund> out = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT id, order_id, refund_date, amount, counted FROM spend_amazon_refunds ORDER BY refund_date, id")) {
                while (rs.next()) {
                    out.add(new Refund(rs.getLong(1), new AmazonRefund(rs.getString(2), LocalDate.parse(rs.getString(3)), rs.getDouble(4), null), rs.getInt(5) == 1));
                }
            }
            return out;
        });
    }

    public void setRefundsCounted(Map<Long, Boolean> counted) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE spend_amazon_refunds SET counted = ? WHERE id = ?")) {
                for (Map.Entry<Long, Boolean> e : counted.entrySet()) {
                    ps.setInt(1, e.getValue() ? 1 : 0);
                    ps.setLong(2, e.getKey());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        });
    }

    // ---- matches ----

    public List<Match> matches() {
        return db.read(c -> {
            List<Match> out = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT id, type, confidence, status, note, created_at FROM spend_matches ORDER BY id")) {
                while (rs.next()) out.add(new Match(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5), rs.getString(6)));
            }
            return out;
        });
    }

    public Match match(long id) {
        return db.read(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT id, type, confidence, status, note, created_at FROM spend_matches WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? new Match(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5), rs.getString(6)) : null;
                }
            }
        });
    }

    public long insertMatch(String type, int confidence, String status, String note, List<Long> txnIds, List<Long> itemIds) {
        return db.inTransaction(c -> {
            long id;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO spend_matches(type, confidence, status, note, created_at) VALUES (?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, type);
                ps.setInt(2, confidence);
                ps.setString(3, status);
                ps.setString(4, note);
                ps.setString(5, Instant.now().toString());
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    keys.next();
                    id = keys.getLong(1);
                }
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO spend_match_members(match_id, txn_id, item_id) VALUES (?,?,?)")) {
                for (Long t : txnIds) {
                    ps.setLong(1, id);
                    ps.setLong(2, t);
                    ps.setNull(3, java.sql.Types.INTEGER);
                    ps.addBatch();
                }
                for (Long i : itemIds) {
                    ps.setLong(1, id);
                    ps.setNull(2, java.sql.Types.INTEGER);
                    ps.setLong(3, i);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return id;
        });
    }

    public void setMatchStatus(long id, String status, String note) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE spend_matches SET status = ?, note = COALESCE(?, note) WHERE id = ?")) {
                ps.setString(1, status);
                ps.setString(2, note);
                ps.setLong(3, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Removes every match in these statuses; rows pointing at them lose their match_id (ON DELETE SET NULL). */
    public void deleteMatchesWithStatus(Set<String> statuses) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM spend_matches WHERE status = ?")) {
                for (String s : statuses) {
                    ps.setString(1, s);
                    ps.executeUpdate();
                }
            }
            return null;
        });
    }

    public void deleteMatch(long id) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM spend_matches WHERE id = ?")) {
                ps.setLong(1, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public List<Member> members() {
        return db.read(c -> {
            List<Member> out = new ArrayList<>();
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT match_id, txn_id, item_id FROM spend_match_members")) {
                while (rs.next()) {
                    long t = rs.getLong(2);
                    boolean noT = rs.wasNull();
                    long i = rs.getLong(3);
                    boolean noI = rs.wasNull();
                    out.add(new Member(rs.getLong(1), noT ? null : t, noI ? null : i));
                }
            }
            return out;
        });
    }

    public Map<Long, List<Member>> membersByMatch() {
        Map<Long, List<Member>> out = new HashMap<>();
        for (Member m : members()) out.computeIfAbsent(m.matchId(), k -> new ArrayList<>()).add(m);
        return out;
    }

    /** Keys of pairs the user rejected, so the matcher never proposes them again. */
    public Set<String> rejectedKeys() {
        return db.read(c -> {
            Set<String> out = new HashSet<>();
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT note FROM spend_matches WHERE status = 'REJECTED'")) {
                while (rs.next()) if (rs.getString(1) != null) out.add(rs.getString(1));
            }
            return out;
        });
    }

    // ---- rules ----

    public record RuleRow(long id, String pattern, String category, String kind, String createdAt) {}

    public List<RuleRow> rules() {
        return db.read(c -> {
            List<RuleRow> out = new ArrayList<>();
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, pattern, category, kind, created_at FROM spend_rules ORDER BY id DESC")) {
                while (rs.next()) out.add(new RuleRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)));
            }
            return out;
        });
    }

    public List<Categorizer.Rule> categorizerRules() {
        List<Categorizer.Rule> out = new ArrayList<>();
        for (RuleRow r : rules()) out.add(new Categorizer.Rule(r.pattern(), r.category(), r.kind()));
        return out;
    }

    public long insertRule(String pattern, String category, String kind) {
        return db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO spend_rules(pattern, category, kind, created_at) VALUES (?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, pattern);
                ps.setString(2, category);
                ps.setString(3, kind);
                ps.setString(4, Instant.now().toString());
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    keys.next();
                    return keys.getLong(1);
                }
            }
        });
    }

    public void deleteRule(long id) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM spend_rules WHERE id = ?")) {
                ps.setLong(1, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Everything, for a fresh start. */
    public void deleteAll() {
        db.inTransaction(c -> {
            try (Statement st = c.createStatement()) {
                for (String t : List.of("spend_match_members", "spend_matches", "spend_txns", "spend_amazon_items", "spend_amazon_refunds", "spend_imports", "spend_accounts")) {
                    st.execute("DELETE FROM " + t);
                }
            }
            return null;
        });
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
