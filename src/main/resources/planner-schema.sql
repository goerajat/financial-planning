-- Financial planner store, SQLite. One plan per row of plans; every other
-- table hangs off it. Refresh history keeps what the aggregator reported and
-- what the plan projected at that moment, for a plan-vs-actual view later.

CREATE TABLE IF NOT EXISTS schema_meta (
    version     INTEGER PRIMARY KEY,
    applied_at  TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS plans (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    name        TEXT NOT NULL UNIQUE,
    created_at  TEXT NOT NULL,
    updated_at  TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS persons (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    plan_id       INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    position      INTEGER NOT NULL,
    name          TEXT NOT NULL,
    year_of_birth INTEGER NOT NULL,
    self_employed INTEGER NOT NULL DEFAULT 0,
    ss_fra_monthly               REAL NOT NULL DEFAULT 0,
    ss_claim_age                 INTEGER NOT NULL DEFAULT 0,
    pre_medicare_premium_monthly REAL NOT NULL DEFAULT 0,
    medicare_plan_premium_monthly REAL NOT NULL DEFAULT 0
);

-- Social Security earnings record per person, as SSA reports it (taxed
-- Social Security earnings, already capped at each year's taxable maximum).
CREATE TABLE IF NOT EXISTS person_earnings (
    plan_id      INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    person_name  TEXT NOT NULL,
    year         INTEGER NOT NULL,
    amount       REAL NOT NULL,
    PRIMARY KEY (plan_id, person_name, year)
);

-- id is the entry id the UI works with; it is assigned by the client (or by
-- a refresh) and kept as given so an open edit form never loses its row.
CREATE TABLE IF NOT EXISTS entries (
    plan_id      INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    id           INTEGER NOT NULL,
    position     INTEGER NOT NULL,
    person_name  TEXT NOT NULL,
    item_type    TEXT NOT NULL,
    description  TEXT NOT NULL,
    value        INTEGER NOT NULL,
    start_year   INTEGER NOT NULL,
    end_year     INTEGER NOT NULL,
    source       TEXT,
    annual_payment REAL NOT NULL DEFAULT 0,
    as_of        TEXT,
    PRIMARY KEY (plan_id, id)
);

CREATE TABLE IF NOT EXISTS rates (
    plan_id    INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    item_type  TEXT NOT NULL,
    rate       REAL NOT NULL,
    PRIMARY KEY (plan_id, item_type)
);

CREATE TABLE IF NOT EXISTS states_by_year (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    plan_id     INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    position    INTEGER NOT NULL,
    state       TEXT NOT NULL,
    start_year  INTEGER NOT NULL,
    end_year    INTEGER NOT NULL
);

-- One row per pull from the aggregator.
CREATE TABLE IF NOT EXISTS refresh_runs (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    plan_id         INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    refreshed_at    TEXT NOT NULL,
    plan_year       INTEGER NOT NULL,
    imported_count  INTEGER NOT NULL,
    skipped_count   INTEGER NOT NULL
);

-- What the aggregator reported, per account and person share: the balance as
-- captured (actual) and what the plan grew it to for 31 December (projected).
CREATE TABLE IF NOT EXISTS refresh_balances (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    run_id       INTEGER NOT NULL REFERENCES refresh_runs(id) ON DELETE CASCADE,
    account_id   INTEGER NOT NULL,
    person_name  TEXT NOT NULL,
    item_type    TEXT NOT NULL,
    description  TEXT NOT NULL,
    actual       REAL NOT NULL,
    as_of        TEXT NOT NULL,
    stale        INTEGER NOT NULL,
    projected    REAL NOT NULL
);

-- The yearly projection the plan produced right after the refresh.
CREATE TABLE IF NOT EXISTS projection_history (
    run_id                  INTEGER NOT NULL REFERENCES refresh_runs(id) ON DELETE CASCADE,
    year                    INTEGER NOT NULL,
    net_worth               REAL NOT NULL,
    total_assets            REAL NOT NULL,
    qualified               REAL NOT NULL,
    non_qualified           REAL NOT NULL,
    roth                    REAL NOT NULL,
    cash                    REAL NOT NULL,
    real_estate             REAL NOT NULL,
    life_insurance_cash     REAL NOT NULL,
    life_insurance_benefits REAL NOT NULL,
    mortgage                REAL NOT NULL,
    mortgage_interest       REAL NOT NULL DEFAULT 0,
    mortgage_principal      REAL NOT NULL DEFAULT 0,
    mortgage_extra          REAL NOT NULL DEFAULT 0,
    health_premiums         REAL NOT NULL DEFAULT 0,
    irmaa                   REAL NOT NULL DEFAULT 0,
    income                  REAL NOT NULL,
    social_security         REAL NOT NULL,
    expenses                REAL NOT NULL,
    taxes                   REAL NOT NULL,
    withdrawals             REAL NOT NULL,
    rmd                     REAL NOT NULL,
    deficit                 REAL NOT NULL,
    PRIMARY KEY (run_id, year)
);

CREATE INDEX IF NOT EXISTS idx_refresh_balances_account ON refresh_balances(account_id, run_id);

-- Premium research runs, newest per person is what the UI shows. The prompt is
-- kept so a figure in the plan can be traced to what was asked and found.
CREATE TABLE IF NOT EXISTS premium_estimates (
    id                    INTEGER PRIMARY KEY AUTOINCREMENT,
    plan_id               INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    person_key            TEXT NOT NULL,
    person_name           TEXT NOT NULL,
    plan_tier             TEXT NOT NULL,
    requested_at          TEXT NOT NULL,
    completed_at          TEXT,
    status                TEXT NOT NULL,
    state                 TEXT,
    gap_start             INTEGER NOT NULL DEFAULT 0,
    gap_end               INTEGER NOT NULL DEFAULT 0,
    medicare_year         INTEGER NOT NULL DEFAULT 0,
    pre_medicare_monthly  REAL NOT NULL DEFAULT 0,
    medicare_plan_monthly REAL NOT NULL DEFAULT 0,
    medical_inflation_pct REAL NOT NULL DEFAULT 0,
    notes                 TEXT,
    sources               TEXT,
    prompt                TEXT,
    error                 TEXT,
    duration_ms           INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_premium_estimates_person ON premium_estimates(plan_id, person_key, id);

-- Questions asked about a projection and the answers given, kept per plan
-- version (plan_hash) so a changed plan starts a fresh thread.
CREATE TABLE IF NOT EXISTS explanations (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    plan_id      INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    plan_hash    TEXT NOT NULL,
    question_key TEXT NOT NULL,
    question     TEXT NOT NULL,
    answer       TEXT,
    prompt       TEXT,
    status       TEXT NOT NULL,
    error        TEXT,
    asked_at     TEXT NOT NULL,
    answered_at  TEXT,
    duration_ms  INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_explanations_plan ON explanations(plan_id, plan_hash, id);

-- The written pages of a PDF, one row per projection (keyed on the projection's own figures and dollar basis),
-- so a second download of the same plan does not run the model again.
CREATE TABLE IF NOT EXISTS pdf_narratives (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    key          TEXT NOT NULL UNIQUE,
    narrative    TEXT NOT NULL,
    prompt       TEXT,
    source       TEXT NOT NULL,
    created_at   TEXT NOT NULL,
    duration_ms  INTEGER NOT NULL DEFAULT 0
);

-- Life insurance. A policy is on one person's life; a whole-life policy holds
-- one or more forecasts (an insurer's illustration by calendar year), one of
-- them active, which the projection reads for cash value and death benefit.
CREATE TABLE IF NOT EXISTS life_policies (
    plan_id      INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    id           INTEGER NOT NULL,
    position     INTEGER NOT NULL,
    person_name  TEXT NOT NULL,
    name         TEXT NOT NULL,
    kind         TEXT NOT NULL,
    face_amount  REAL NOT NULL DEFAULT 0,
    start_year   INTEGER NOT NULL DEFAULT 0,
    end_year     INTEGER NOT NULL DEFAULT 0,
    source       TEXT,
    PRIMARY KEY (plan_id, id)
);

CREATE TABLE IF NOT EXISTS life_forecasts (
    plan_id      INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    policy_id    INTEGER NOT NULL,
    id           INTEGER NOT NULL,
    position     INTEGER NOT NULL,
    name         TEXT NOT NULL,
    note         TEXT,
    active       INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (plan_id, id)
);

CREATE TABLE IF NOT EXISTS life_forecast_years (
    plan_id        INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    forecast_id    INTEGER NOT NULL,
    year           INTEGER NOT NULL,
    cash_value     REAL NOT NULL DEFAULT 0,
    death_benefit  REAL NOT NULL DEFAULT 0,
    PRIMARY KEY (plan_id, forecast_id, year)
);

-- The State Scenarios tab's list, one JSON document per scenario in display order.
CREATE TABLE IF NOT EXISTS state_scenarios (
    id        INTEGER PRIMARY KEY AUTOINCREMENT,
    plan_id   INTEGER NOT NULL REFERENCES plans(id) ON DELETE CASCADE,
    position  INTEGER NOT NULL,
    name      TEXT NOT NULL,
    json      TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_state_scenarios_plan ON state_scenarios(plan_id, position);

-- Spending: bank, card and Amazon activity imported from downloaded files.
-- Accounts are discovered from the files; a row in spend_txns is one bank or
-- card line, a row in spend_amazon_items one item of an Amazon order.
CREATE TABLE IF NOT EXISTS spend_accounts (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    key          TEXT NOT NULL UNIQUE,
    institution  TEXT NOT NULL,
    kind         TEXT NOT NULL,
    label        TEXT NOT NULL,
    last4        TEXT,
    holder       TEXT,
    created_at   TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS spend_imports (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    file_name    TEXT NOT NULL,
    format       TEXT NOT NULL,
    sha256       TEXT NOT NULL,
    imported_at  TEXT NOT NULL,
    rows_read    INTEGER NOT NULL,
    rows_new     INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS spend_txns (
    id             INTEGER PRIMARY KEY AUTOINCREMENT,
    account_id     INTEGER NOT NULL REFERENCES spend_accounts(id) ON DELETE CASCADE,
    import_id      INTEGER REFERENCES spend_imports(id) ON DELETE SET NULL,
    posted_date    TEXT NOT NULL,
    txn_date       TEXT NOT NULL,
    amount         REAL NOT NULL,
    description    TEXT NOT NULL,
    merchant       TEXT NOT NULL,
    bank_category  TEXT,
    bank_type      TEXT,
    reference      TEXT,
    holder         TEXT,
    fingerprint    TEXT NOT NULL UNIQUE,
    kind           TEXT NOT NULL,
    category       TEXT NOT NULL,
    category_source TEXT NOT NULL,
    match_id       INTEGER REFERENCES spend_matches(id) ON DELETE SET NULL,
    excluded       INTEGER NOT NULL DEFAULT 0,
    manual         INTEGER NOT NULL DEFAULT 0,
    balance        REAL,
    note           TEXT
);

CREATE INDEX IF NOT EXISTS idx_spend_txns_date ON spend_txns(posted_date);
CREATE INDEX IF NOT EXISTS idx_spend_txns_account ON spend_txns(account_id, posted_date);

CREATE TABLE IF NOT EXISTS spend_amazon_items (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    import_id       INTEGER REFERENCES spend_imports(id) ON DELETE SET NULL,
    order_id        TEXT NOT NULL,
    order_date      TEXT NOT NULL,
    ship_date       TEXT,
    asin            TEXT,
    product         TEXT NOT NULL,
    department      TEXT,
    quantity        INTEGER NOT NULL DEFAULT 1,
    item_total      REAL NOT NULL,
    payment_method  TEXT,
    payment_last4   TEXT,
    website         TEXT,
    status          TEXT,
    fingerprint     TEXT NOT NULL UNIQUE,
    category        TEXT NOT NULL,
    category_source TEXT NOT NULL,
    match_id        INTEGER REFERENCES spend_matches(id) ON DELETE SET NULL,
    counted         INTEGER NOT NULL DEFAULT 0,
    manual          INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_spend_amazon_items_order ON spend_amazon_items(order_id);
CREATE INDEX IF NOT EXISTS idx_spend_amazon_items_date ON spend_amazon_items(order_date);

CREATE TABLE IF NOT EXISTS spend_amazon_refunds (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    import_id    INTEGER REFERENCES spend_imports(id) ON DELETE SET NULL,
    order_id     TEXT NOT NULL,
    refund_date  TEXT NOT NULL,
    amount       REAL NOT NULL,
    fingerprint  TEXT NOT NULL UNIQUE,
    counted      INTEGER NOT NULL DEFAULT 0
);

-- A decision the matcher made: which lines belong together and why.
CREATE TABLE IF NOT EXISTS spend_matches (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    type        TEXT NOT NULL,
    confidence  INTEGER NOT NULL,
    status      TEXT NOT NULL,
    note        TEXT,
    created_at  TEXT NOT NULL
);

-- Rules the user taught the categoriser; applied before the built-in dictionary.
CREATE TABLE IF NOT EXISTS spend_rules (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    pattern     TEXT NOT NULL,
    category    TEXT,
    kind        TEXT,
    created_at  TEXT NOT NULL
);

-- Which lines a match binds together; a line's own match_id names the match
-- that governs its state, members also list the lines a match merely refers to.
CREATE TABLE IF NOT EXISTS spend_match_members (
    match_id  INTEGER NOT NULL REFERENCES spend_matches(id) ON DELETE CASCADE,
    txn_id    INTEGER REFERENCES spend_txns(id) ON DELETE CASCADE,
    item_id   INTEGER REFERENCES spend_amazon_items(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_spend_match_members_match ON spend_match_members(match_id);
