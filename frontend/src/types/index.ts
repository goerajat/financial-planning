export interface Person {
  name: string;
  yearOfBirth: number;
  currentAge?: number;
  selfEmployed?: boolean;
  /** Benefit at full retirement age, per month, today's dollars. 0 = no record of their own. */
  socialSecurityFraMonthly?: number;
  /** Whole-year claiming age 62..70; 0 = full retirement age. */
  socialSecurityClaimAge?: number;
  /** Health cover before 65, per month, charged in years without wages. */
  preMedicarePremiumMonthly?: number;
  /** Medicare supplement plus Part D plan, per month. */
  medicarePlanPremiumMonthly?: number;
  /** SSA earnings record (taxed Social Security earnings by year); replaces socialSecurityFraMonthly. */
  earnings?: EarningsYear[];
}

export interface EarningsYear {
  year: number;
  amount: number;
}

export interface SsYearRow {
  year: number;
  earnings: number;
  source: 'RECORD' | 'PLAN';
  indexFactor: number;
  indexed: number;
  counted: boolean;
}

export interface SsComputation {
  indexYear: number;
  indexAwi: number;
  recordFirstYear: number;
  recordLastYear: number;
  plannedFirstYear: number;
  plannedLastYear: number;
  years: SsYearRow[];
  countedYears: number;
  indexedTotal: number;
  aime: number;
  bendPoint1: number;
  bendPoint2: number;
  tier1: number;
  tier2: number;
  tier3: number;
  pia: number;
  todaysWageLevel: boolean;
}

export interface SsPersonBenefit {
  name: string;
  yearOfBirth: number;
  fullRetirementAgeMonths: number;
  claimAge: number;
  statementMonthly: number;
  fraMonthly: number;
  fromRecord: boolean;
  computation: SsComputation | null;
  recordOnlyPia: number | null;
  /** Ages 62..70. */
  monthlyByClaimAge: number[];
}

export interface SsClaimScenario {
  claimAges: number[];
  lifetimeBenefits: number;
  lifetimeBenefitsToday: number;
  endNetWorth: number;
  endNetWorthToday: number;
  current: boolean;
}

export interface SocialSecurityReport {
  latestAwiYear: number;
  latestTaxableMax: number;
  persons: SsPersonBenefit[];
  scenarios: SsClaimScenario[];
  endYear: number;
  deflateRatePct: number;
}

export interface FinancialEntry {
  id?: number;
  personName: string;
  itemType: string;
  description: string;
  value: number;
  startYear: number;
  endYear: number;
  source?: string;
  /** Aggregator rows: the ISO date the balance was read. */
  asOf?: string;
  /** MORTGAGE only: fixed yearly payment, principal plus interest. */
  annualPayment?: number;
}

export interface RateConfig {
  itemType: string;
  rate: number;
  displayName: string;
  description: string;
}

export interface StateByYear {
  state: State;
  startYear: number;
  endYear: number;
}

export type State = 'NJ' | 'NY' | 'FL';

export const STATES: { value: State; label: string }[] = [
  { value: 'NJ', label: 'New Jersey' },
  { value: 'NY', label: 'New York' },
  { value: 'FL', label: 'Florida' },
];

export interface FinancialPlan {
  persons: Person[];
  entries: FinancialEntry[];
  rates: { [key: string]: number };
  statesByYear?: StateByYear[];
}

export type PlanTier = 'SILVER' | 'GOLD';

/** A person's latest premium research run; figures are set only when status is DONE. */
export interface HealthPremiumEstimate {
  personName: string;
  status: 'NONE' | 'RUNNING' | 'DONE' | 'ERROR';
  planTier: PlanTier | null;
  requestedAt: string | null;
  completedAt: string | null;
  durationMs: number;
  state: string | null;
  stateName: string | null;
  gapStart: number;
  gapEnd: number;
  medicareYear: number;
  preMedicarePremiumMonthly: number;
  medicarePlanPremiumMonthly: number;
  medicalInflationPct: number;
  notes: string | null;
  sources: string[];
  error: string | null;
}

export interface HealthPremiumEstimateRequest {
  personName: string;
  planTier: PlanTier;
  plan: FinancialPlan;
}

export const ITEM_TYPES = [
  { value: 'INCOME', label: 'Income' },
  { value: 'EXPENSE', label: 'Expense' },
  { value: 'NON_QUALIFIED', label: 'Non-Qualified Assets' },
  { value: 'QUALIFIED', label: 'Qualified Assets (401K/IRA)' },
  { value: 'ROTH', label: 'Roth IRA' },
  { value: 'CASH', label: 'Cash' },
  { value: 'REAL_ESTATE', label: 'Real Estate' },
  { value: 'LIFE_INSURANCE_CASH', label: 'Life Insurance Cash Value' },
  { value: 'SOCIAL_SECURITY_BENEFITS', label: 'Social Security Benefits' },
  { value: 'ROTH_CONTRIBUTION', label: 'Roth Contribution' },
  { value: 'QUALIFIED_CONTRIBUTION', label: 'Qualified Contribution' },
  { value: 'MORTGAGE', label: 'Mortgage' },
  { value: 'MORTGAGE_REPAYMENT', label: 'Mortgage Extra Payment' },
  { value: 'ONE_OFF_PROCEEDS', label: 'One-off Proceeds' },
] as const;

export type ItemType = typeof ITEM_TYPES[number]['value'];

// Sensitivity Analysis Types
export type SensitivityRateType = 'EXPENSE' | 'ALL_ASSETS' | 'QUALIFIED' | 'NON_QUALIFIED' | 'ROTH';

export const SENSITIVITY_RATE_TYPES: { value: SensitivityRateType; label: string; defaultMin: number; defaultMax: number }[] = [
  { value: 'EXPENSE', label: 'Expense Growth', defaultMin: 2, defaultMax: 5 },
  { value: 'ALL_ASSETS', label: 'All Asset Growth (Qualified + Non-Qualified + Roth)', defaultMin: 4, defaultMax: 8 },
  { value: 'QUALIFIED', label: 'Qualified Asset Growth', defaultMin: 4, defaultMax: 8 },
  { value: 'NON_QUALIFIED', label: 'Non-Qualified Asset Growth', defaultMin: 4, defaultMax: 8 },
  { value: 'ROTH', label: 'Roth Asset Growth', defaultMin: 4, defaultMax: 8 },
];

export interface SensitivityAnalysisRequest {
  planData: FinancialPlan;
  rateType: SensitivityRateType;
  minRate: number;
  maxRate: number;
  rateIncrement?: number;
  yearIncrement?: number;
}

export interface SensitivityCell {
  year: number;
  netWorth: number | null;
  hasShortfall: boolean;
  shortfallYear: number | null;
}

export interface SensitivityRow {
  rate: number;
  cells: SensitivityCell[];
}

export interface SensitivityAnalysisResponse {
  rateType: string;
  rateTypeLabel: string;
  firstDataYear: number;
  milestoneYears: number[];
  rows: SensitivityRow[];
}

// Roth Conversion Comparison Types
export type FilingStatus = 'SINGLE' | 'MARRIED_FILING_JOINTLY' | 'MARRIED_FILING_SEPARATELY' | 'HEAD_OF_HOUSEHOLD';

export const FILING_STATUSES: { value: FilingStatus; label: string }[] = [
  { value: 'MARRIED_FILING_JOINTLY', label: 'Married Filing Jointly' },
  { value: 'SINGLE', label: 'Single' },
  { value: 'MARRIED_FILING_SEPARATELY', label: 'Married Filing Separately' },
  { value: 'HEAD_OF_HOUSEHOLD', label: 'Head of Household' },
];

export interface RothComparisonRequest {
  planData: FinancialPlan;
  yearIncrement?: number;
  filingStatus?: FilingStatus;
}

export interface RothComparisonCell {
  year: number;
  netWorth: number;
  netWorthDelta: number;
  cumulativeTaxes: number;
  rothBalance: number;
  hasShortfall: boolean;
  shortfallYear: number | null;
}

export interface RothComparisonRow {
  scenarioName: string;
  bracketThreshold: number | null;
  cells: RothComparisonCell[];
}

export interface RothComparisonResponse {
  firstDataYear: number;
  milestoneYears: number[];
  rows: RothComparisonRow[];
}

// State Scenario Analysis Types
/** A change of home in a scenario; prices in today's dollars. */
export interface HomeMove {
  year: number;
  sellHome: boolean;
  soldEntryDescription: string | null;
  costBasis: number;
  sellingCostPct: number;
  newHomePriceToday: number;
  rentYearly: number;
  excessTo: 'NON_QUALIFIED' | 'CASH';
  expenseChangeYearly: number;
}

export interface StateScenario {
  name: string;
  statesByYear: StateByYear[];
  homeMoves?: HomeMove[];
}

export interface StateScenarioRequest {
  planData: FinancialPlan;
  scenarios: StateScenario[];
  yearIncrement?: number;
  filingStatus?: FilingStatus;
}

export interface StateScenarioCell {
  year: number;
  netWorth: number;
  netWorthDelta: number;
  cumulativeTaxes: number;
  cumulativeStateTaxes: number;
  stateTaxSavings: number;
  activeState: string;
  hasShortfall: boolean;
  shortfallYear: number | null;
}

export interface StateScenarioRow {
  scenarioName: string;
  scenarioDescription: string;
  cells: StateScenarioCell[];
  /** What each home move did in its year, in the engine's words. */
  homeMoveNotes?: string[];
}

export interface StateScenarioResponse {
  firstDataYear: number;
  milestoneYears: number[];
  rows: StateScenarioRow[];
}

// Scenario PDF Generation Request
export interface ScenarioPdfRequest {
  planData: FinancialPlan;
  filingStatus?: FilingStatus;
  rothConversionThreshold?: number;
  rateType?: string;
  rateValue?: number;
  scenarioStatesByYear?: StateByYear[];
  homeMoves?: HomeMove[];
  scenarioName?: string;
}

export interface RefreshImportedRow {
  accountId: number;
  personName: string;
  itemType: string;
  description: string;
  value: number;
  actual: number;
  asOf: string;
  stale: boolean;
}

export interface RefreshSkippedRow {
  account: string;
  reason: string;
}

export interface RefreshReport {
  year: number;
  imported: RefreshImportedRow[];
  skipped: RefreshSkippedRow[];
  unknownPersons: string[];
  handEnteredAssetRows: FinancialEntry[];
}

export interface RefreshBalancesResponse {
  plan: FinancialPlan;
  report: RefreshReport;
}

export interface RefreshRunBalance {
  accountId: number;
  personName: string;
  itemType: string;
  description: string;
  actual: number;
  asOf: string;
  stale: boolean;
  projected: number;
}

export interface RefreshRun {
  id: number;
  refreshedAt: string;
  planYear: number;
  importedCount: number;
  skippedCount: number;
  actualTotal: number;
  projectedTotal: number;
  netWorthPlanYear: number | null;
  balances?: RefreshRunBalance[];
  projection?: YearSummary[];
}

export interface YearSummary {
  year: number;
  totalIncome: number;
  totalExpenses: number;
  totalSocialSecurity: number;
  totalTaxes: number;
  totalWithdrawals: number;
  rmdWithdrawals: number;
  deficit: number;
  qualifiedAssets: number;
  nonQualifiedAssets: number;
  rothAssets: number;
  cash: number;
  realEstate: number;
  lifeInsuranceCash: number;
  mortgageBalance: number;
  mortgagePayment: number;
  mortgageInterest: number;
  mortgagePrincipal: number;
  mortgageRepayment: number;
  healthPremiums: number;
  irmaaSurcharge: number;
  totalAssets: number;
  netWorth: number;
  /** Per insured person: death benefit in force and the cash value of their policies. */
  deathBenefit: Record<string, number>;
  insuredCashValue: Record<string, number>;
  /** Every death benefit together, and what the heirs would inherit if both insured people died that year. */
  totalDeathBenefit: number;
  estateNetWorth: number;
}

// Life insurance
export type LifePolicyKind = 'WHOLE' | 'TERM' | 'GROUP';

export const LIFE_POLICY_KINDS: { value: LifePolicyKind; label: string }[] = [
  { value: 'WHOLE', label: 'Whole life (illustration)' },
  { value: 'TERM', label: 'Term' },
  { value: 'GROUP', label: 'Group cover while working' },
];

export interface LifeForecastYear {
  year: number;
  cashValue: number;
  deathBenefit: number;
}

export interface LifeForecast {
  id: number;
  name: string;
  note: string | null;
  active: boolean;
  years: LifeForecastYear[];
}

export interface LifePolicy {
  id: number;
  personName: string;
  name: string;
  kind: LifePolicyKind;
  faceAmount: number;
  startYear: number;
  endYear: number;
  source: string | null;
  forecasts: LifeForecast[];
}

export interface LifeSummary {
  assumptions: string[];
  years: YearSummary[];
}

/** One question about the projection and its answer. */
export interface Explanation {
  id: number;
  question: string;
  answer: string | null;
  status: 'RUNNING' | 'DONE' | 'ERROR';
  askedAt: string;
  answeredAt: string | null;
  durationMs: number;
  error: string | null;
}

/** The conversation about the plan as it stands; suggestions are null on a status poll. */
export interface ExplainThread {
  planHash: string;
  running: boolean;
  messages: Explanation[];
  suggestions: string[] | null;
  earlier: Explanation[];
}

// ---- Spending tab ----

export type SpendingLineSource = 'txn' | 'amazon' | 'amazonRefund';

/** One bank, card or Amazon line as the server classifies it. amount is signed: negative is money out. */
export interface SpendingLine {
  id: string;
  source: SpendingLineSource;
  date: string;
  amount: number;
  category: string;
  categorySource: string;
  merchant: string;
  description: string;
  accountId: number | null;
  account: string;
  holder: string | null;
  kind: string;
  counted: boolean;
  excluded: boolean;
  matchId: number | null;
  matchType: string | null;
  note: string | null;
  orderId: string | null;
  product: string | null;
  paymentMethod: string | null;
  /** The category or the counted flag was set by hand. */
  manual: boolean;
}

export interface SpendingAccount {
  id: number;
  key: string;
  institution: string;
  kind: string;
  label: string;
  last4: string | null;
  holder: string | null;
  lines: number;
  firstDate: string | null;
  lastDate: string | null;
  months: Record<string, number>;
}

export interface SpendingStats {
  storeCardPayments: number;
  storeCardOrders: number;
  storeCardRefunds: number;
  proposedMatches: number;
  uncategorised: number;
  unmatchedPayments: number;
  lines: number;
}

export interface SpendingLinesResponse {
  lines: SpendingLine[];
  accounts: SpendingAccount[];
  categories: string[];
  stats: SpendingStats;
}

export interface SpendingMatch {
  id: number;
  type: string;
  confidence: number;
  status: string;
  note: string | null;
  lines: SpendingLine[];
}

export interface SpendingRule {
  id: number;
  pattern: string;
  category: string | null;
  kind: string | null;
  createdAt: string;
}

export interface SpendingReview {
  proposed: SpendingMatch[];
  applied: SpendingMatch[];
  uncategorised: SpendingLine[];
  unmatchedPayments: SpendingLine[];
  rules: SpendingRule[];
}

export interface SpendingFileResult {
  file: string;
  format: string;
  account: string | null;
  rowsRead: number;
  rowsNew: number;
  warning: string | null;
}

export interface SpendingImportResult {
  files: SpendingFileResult[];
  rowsRead: number;
  rowsNew: number;
}

export interface SpendingImportRecord {
  id: number;
  fileName: string;
  format: string;
  sha256: string;
  importedAt: string;
  rowsRead: number;
  rowsNew: number;
}
