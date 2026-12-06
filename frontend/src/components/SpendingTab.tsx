import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { spendingApi } from '../services/api';
import {
  SpendingAccount,
  SpendingImportRecord,
  SpendingImportResult,
  SpendingLine,
  SpendingLinesResponse,
  SpendingMatch,
  SpendingReview,
} from '../types';
import './Tab.css';
import './SpendingTab.css';

type View = 'overview' | 'annual' | 'explore' | 'lines' | 'review' | 'import';
type Status = 'all' | 'counted' | 'out';
type LineSort = 'date' | 'amount';
type Preset = 'last12' | 'ytd' | 'all' | 'custom';
type Dim = 'category' | 'merchant' | 'account' | 'holder';
type ReviewQueue = 'decide' | 'applied' | 'rules';

/** The validated eight-hue categorical order; only the biggest categories get one, the rest stay neutral. */
const PALETTE = ['#257de0', '#f47230', '#00b894', '#f2a600', '#ee7fac', '#008a17', '#6a4ce2', '#ec4647'];
const NEUTRAL = '#a3acb8';
const OTHER_COLOR = '#cbd2d9';
const BAR_COLOR = '#257de0';
const BAR_PARTIAL = '#b6d5f8';
const OTHER_SERIES = 'Everything else';
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

function money(n: number, decimals = 0): string {
  const sign = n < 0 ? '−' : '';
  const v = Math.abs(n);
  return sign + '$' + v.toLocaleString('en-US', { minimumFractionDigits: decimals, maximumFractionDigits: decimals });
}

function compact(n: number): string {
  const v = Math.abs(n);
  const sign = n < 0 ? '−' : '';
  if (v >= 1e6) return sign + '$' + (v / 1e6).toFixed(2) + 'M';
  if (v >= 1e4) return sign + '$' + (v / 1e3).toFixed(1) + 'k';
  return money(n);
}

function ym(date: string): string {
  return date.slice(0, 7);
}

function monthLabel(m: string, withYear = true): string {
  const mm = parseInt(m.slice(5, 7), 10) - 1;
  return withYear ? `${MONTHS[mm]} ${m.slice(2, 4)}` : MONTHS[mm];
}

function monthRange(from: string, to: string): string[] {
  const out: string[] = [];
  let y = parseInt(from.slice(0, 4), 10);
  let m = parseInt(from.slice(5, 7), 10);
  const endY = parseInt(to.slice(0, 4), 10);
  const endM = parseInt(to.slice(5, 7), 10);
  while (y < endY || (y === endY && m <= endM)) {
    out.push(`${y}-${String(m).padStart(2, '0')}`);
    m++;
    if (m > 12) {
      m = 1;
      y++;
    }
    if (out.length > 240) break;
  }
  return out;
}

function shiftMonths(date: string, months: number): string {
  const d = new Date(date + 'T00:00:00');
  d.setMonth(d.getMonth() + months);
  return d.toISOString().slice(0, 10);
}

function prevDay(date: string): string {
  const d = new Date(date + 'T00:00:00');
  d.setDate(d.getDate() - 1);
  return d.toISOString().slice(0, 10);
}

function isRefund(l: SpendingLine): boolean {
  return l.source === 'amazonRefund' || l.kind === 'REFUND' || (l.amount > 0 && l.kind === 'PURCHASE');
}

function dimKey(l: SpendingLine, dim: Dim): string {
  switch (dim) {
    case 'category':
      return l.category;
    case 'merchant':
      return l.source === 'amazon' ? 'Amazon' : l.merchant;
    case 'account':
      return l.account;
    case 'holder':
      return l.holder || 'Unassigned';
    default:
      return '';
  }
}

function matchLabel(type: string | null): string {
  switch (type) {
    case 'CARD_PAYMENT':
      return 'card payment';
    case 'PAYMENT_REVERSAL':
      return 'payment reversed';
    case 'INTERNAL_TRANSFER':
      return 'internal transfer';
    case 'P2P_INTERNAL':
      return 'to own account';
    case 'AMAZON_CHARGE':
      return 'Amazon items';
    case 'REFUND_OF':
      return 'refund';
    case 'FEE_OF':
      return 'fee';
    default:
      return '';
  }
}

function kindLabel(kind: string): string {
  switch (kind) {
    case 'TRANSFER':
      return 'transfer';
    case 'INCOME':
      return 'income';
    case 'INTEREST':
      return 'interest';
    case 'PAYMENT':
      return 'card payment';
    case 'LOAN_PAYMENT':
      return 'loan payment';
    case 'LOAN_INTEREST':
      return 'interest';
    case 'LOAN_PRINCIPAL':
      return 'principal';
    case 'LOAN_ESCROW':
      return 'escrow';
    case 'P2P':
      return 'person';
    case 'FEE':
      return 'fee';
    case 'REFUND':
      return 'refund';
    default:
      return '';
  }
}

interface Reason {
  key: string;
  label: string;
}

const REASON_GROUPS: Record<string, string> = {
  transfer: 'Transfers',
  cardPayment: 'Card payments',
  loan: 'Mortgage',
  amazon: 'Amazon',
  income: 'Income & interest',
  people: 'From people',
  manual: 'By hand',
  other: 'Other',
};

const BY_HAND: Reason = { key: 'manual', label: 'left out by hand' };

/** Why a line is not counted, read from the match that excluded it, else its kind, else the user's own choice. */
function reasonOf(l: SpendingLine): Reason | null {
  if (l.counted) return null;
  switch (l.matchType) {
    case 'CARD_PAYMENT':
      return { key: 'cardPayment', label: 'card payment; the card’s own lines are counted' };
    case 'PAYMENT_REVERSAL':
      return { key: 'cardPayment', label: 'card payment that was reversed' };
    case 'INTERNAL_TRANSFER':
      return { key: 'transfer', label: 'moved between own accounts' };
    case 'P2P_INTERNAL':
      return { key: 'transfer', label: 'sent to an own account' };
    case 'AMAZON_CHARGE':
      return { key: 'amazon', label: 'paid for Amazon items, which are counted one by one' };
    case 'LOAN_PAYMENT':
      return { key: 'loan', label: 'mortgage payment; the servicer’s interest line is counted' };
    default:
      break;
  }
  if (l.source === 'amazon') {
    if (l.manual) return BY_HAND;
    return { key: 'amazon', label: l.note === 'cancelled' ? 'cancelled order' : 'paid with an imported card; the card line counts' };
  }
  if (l.source === 'amazonRefund') return { key: 'amazon', label: 'refund on an order that is not counted' };
  switch (l.kind) {
    case 'TRANSFER':
      return { key: 'transfer', label: 'transfer' };
    case 'INCOME':
      return { key: 'income', label: 'income' };
    case 'INTEREST':
      return { key: 'income', label: 'interest earned' };
    case 'LOAN_PRINCIPAL':
      return { key: 'loan', label: 'loan principal' };
    case 'P2P':
      return l.amount > 0 ? { key: 'people', label: 'received from a person' } : BY_HAND;
    case 'PAYMENT':
      return l.note ? { key: 'cardPayment', label: 'store card payment; the orders it paid for are counted' } : BY_HAND;
    default:
      break;
  }
  return l.manual ? BY_HAND : { key: 'other', label: 'left out' };
}

interface Series {
  name: string;
  color: string;
  values: number[];
}

interface HoverRow {
  label: string;
  value: string;
  color?: string;
  strong?: boolean;
}

interface HoverInfo {
  left: number;
  top: number;
  flip: boolean;
  title: string;
  rows: HoverRow[];
  note?: string;
}

/** Places a hover card beside the pointer, inside the chart's wrapper; flips left in the right part of the chart. */
function hoverAt(e: React.MouseEvent, wrap: HTMLDivElement | null, title: string, rows: HoverRow[], note?: string): HoverInfo | null {
  if (!wrap) return null;
  const b = wrap.getBoundingClientRect();
  const left = e.clientX - b.left;
  return { left, top: e.clientY - b.top, flip: left > b.width * 0.6, title, rows, note };
}

const HoverCard: React.FC<{ info: HoverInfo | null }> = ({ info }) => info ? (
  <div className={`sp-hover ${info.flip ? 'flip' : ''}`} style={{ left: info.left, top: info.top }} role="tooltip">
    <div className="t">{info.title}</div>
    {info.rows.map(r => (
      <div className={`r ${r.strong ? 'b' : ''}`} key={r.label}>
        {r.color ? <i style={{ background: r.color }} /> : <i className="none" />}
        <span>{r.label}</span>
        <span className="v">{r.value}</span>
      </div>
    ))}
    {info.note && <div className="n">{info.note}</div>}
  </div>
) : null;

/** A bar with 4px rounded top corners, square at the baseline. */
function barPath(x: number, y: number, w: number, h: number, r = 4): string {
  const rr = Math.min(r, h, w / 2);
  return `M${x},${y + h}V${y + rr}Q${x},${y} ${x + rr},${y}H${x + w - rr}Q${x + w},${y} ${x + w},${y + rr}V${y + h}Z`;
}

function axis(rawMax: number): { max: number; grid: number[] } {
  const step = niceStep(Math.max(1, rawMax) / 4);
  const max = Math.ceil(Math.max(1, rawMax) / step) * step;
  const grid: number[] = [];
  for (let g = 0; g <= max + 1e-6; g += step) grid.push(g);
  return { max, grid };
}

function monthTick(m: string, months: string[]): string {
  const n = months.length;
  return monthLabel(m, !(n <= 12 && months[0].slice(0, 4) === months[n - 1].slice(0, 4)));
}

/** Stacked monthly bars; values are positive spending per month. Hovering a month lists every series in it. */
const StackedBars: React.FC<{ months: string[]; series: Series[]; height?: number; labels?: boolean }> = ({ months, series, height = 240, labels = true }) => {
  const wrap = useRef<HTMLDivElement>(null);
  const [hover, setHover] = useState<HoverInfo | null>(null);
  const [hi, setHi] = useState(-1);
  const W = 760;
  const H = height;
  const pad = { l: 46, r: 10, t: 16, b: 26 };
  const n = Math.max(1, months.length);
  const totals = months.map((_, i) => series.reduce((s, c) => s + Math.max(0, c.values[i] || 0), 0));
  const { max, grid } = axis(Math.max(...totals, 1));
  const ih = H - pad.t - pad.b;
  const iw = W - pad.l - pad.r;
  const slot = iw / n;
  const bw = Math.min(46, slot * 0.64);
  const every = n > 18 ? Math.ceil(n / 12) : 1;
  const show = (e: React.MouseEvent, i: number) => {
    const rows: HoverRow[] = series
      .map(s => ({ s, v: s.values[i] || 0 }))
      .filter(x => x.v !== 0)
      .sort((a, b) => b.v - a.v)
      .map(x => ({ label: x.s.name, value: money(x.v), color: x.s.color }));
    rows.push({ label: 'Total', value: money(series.reduce((s, c) => s + (c.values[i] || 0), 0)), strong: true });
    setHi(i);
    setHover(hoverAt(e, wrap.current, monthLabel(months[i]), rows));
  };
  return (
    <div className="sp-chart-wrap" ref={wrap} onMouseLeave={() => { setHover(null); setHi(-1); }}>
      <svg className="sp-chart" viewBox={`0 0 ${W} ${H}`} role="img" aria-label="Monthly spending by group">
        {grid.map(g => {
          const y = pad.t + ih - (g / max) * ih;
          return (
            <g key={g}>
              <line x1={pad.l} x2={W - pad.r} y1={y} y2={y} stroke="#e4e7eb" />
              <text x={pad.l - 6} y={y + 4} fontSize="11" textAnchor="end" fill="#6b7280">{g === 0 ? '0' : compact(g)}</text>
            </g>
          );
        })}
        {hi >= 0 && <rect x={pad.l + slot * hi} y={pad.t} width={slot} height={ih} fill="#f5f7fa" />}
        {months.map((m, i) => {
          let y0 = pad.t + ih;
          const x = pad.l + slot * i + (slot - bw) / 2;
          const segs = series.map(s => ({ s, v: Math.max(0, s.values[i] || 0) })).filter(x => x.v > 0);
          return (
            <g key={m}>
              {segs.map((x2, k) => {
                const h = (x2.v / max) * ih;
                y0 -= h;
                const top = k === segs.length - 1;
                // A 2px surface gap between segments: each segment stops 1px short at both ends.
                const gy = y0 + (top ? 0 : 1);
                const gh = Math.max(0, h - (top ? 1 : 2));
                return top ? <path key={x2.s.name} d={barPath(x, gy, bw, gh)} fill={x2.s.color} /> : <rect key={x2.s.name} x={x} y={gy} width={bw} height={gh} fill={x2.s.color} />;
              })}
              {i % every === 0 && <text x={x + bw / 2} y={H - 8} fontSize="11" textAnchor="middle" fill="#4b5563">{monthTick(m, months)}</text>}
              {labels && n <= 14 && totals[i] > 0 && <text x={x + bw / 2} y={y0 - 5} fontSize="11" textAnchor="middle" fill="#4b5563">{compact(totals[i])}</text>}
            </g>
          );
        })}
        {months.map((m, i) => (
          <rect key={`hit-${m}`} x={pad.l + slot * i} y={pad.t} width={slot} height={ih + pad.b} fill="transparent" onMouseMove={e => show(e, i)} />
        ))}
      </svg>
      <HoverCard info={hover} />
    </div>
  );
};

/**
 * One bar per month with a dashed average line. Months whose files are not all loaded are drawn pale and left
 * out of the average, so a half-imported month does not drag it down.
 */
const MonthlyBars: React.FC<{
  months: string[];
  values: number[];
  partial: boolean[];
  avg: number | null;
  detail: (i: number) => { rows: HoverRow[]; note?: string };
  ariaLabel: string;
}> = ({ months, values, partial, avg, detail, ariaLabel }) => {
  const wrap = useRef<HTMLDivElement>(null);
  const [hover, setHover] = useState<HoverInfo | null>(null);
  const [hi, setHi] = useState(-1);
  const W = 1000;
  const H = 280;
  const pad = { l: 52, r: 76, t: 20, b: 28 };
  const n = Math.max(1, months.length);
  const { max, grid } = axis(Math.max(...values, avg ?? 0, 1));
  const ih = H - pad.t - pad.b;
  const iw = W - pad.l - pad.r;
  const slot = iw / n;
  const bw = Math.min(56, slot * 0.62);
  const every = n > 18 ? Math.ceil(n / 12) : 1;
  const yOf = (v: number) => pad.t + ih - (Math.max(0, v) / max) * ih;
  const show = (e: React.MouseEvent, i: number) => {
    const d = detail(i);
    setHi(i);
    setHover(hoverAt(e, wrap.current, monthLabel(months[i]), d.rows, d.note));
  };
  return (
    <div className="sp-chart-wrap" ref={wrap} onMouseLeave={() => { setHover(null); setHi(-1); }}>
      <svg className="sp-chart" viewBox={`0 0 ${W} ${H}`} role="img" aria-label={ariaLabel}>
        {grid.map(g => (
          <g key={g}>
            <line x1={pad.l} x2={W - pad.r} y1={yOf(g)} y2={yOf(g)} stroke="#e4e7eb" />
            <text x={pad.l - 6} y={yOf(g) + 4} fontSize="12" textAnchor="end" fill="#6b7280">{g === 0 ? '0' : compact(g)}</text>
          </g>
        ))}
        {hi >= 0 && <rect x={pad.l + slot * hi} y={pad.t} width={slot} height={ih} fill="#f5f7fa" />}
        {months.map((m, i) => {
          const x = pad.l + slot * i + (slot - bw) / 2;
          const v = Math.max(0, values[i] || 0);
          const y = yOf(v);
          return (
            <g key={m}>
              {v > 0 && <path d={barPath(x, y, bw, pad.t + ih - y)} fill={partial[i] ? BAR_PARTIAL : BAR_COLOR} />}
              {i % every === 0 && <text x={x + bw / 2} y={H - 8} fontSize="12" textAnchor="middle" fill="#4b5563">{monthTick(m, months)}</text>}
            </g>
          );
        })}
        {avg !== null && avg > 0 && (
          <g>
            <line x1={pad.l} x2={W - pad.r} y1={yOf(avg)} y2={yOf(avg)} stroke="#1f2933" strokeWidth="1.5" strokeDasharray="5 4" />
            <text x={W - pad.r + 6} y={yOf(avg) - 2} fontSize="12" fill="#1f2933">average</text>
            <text x={W - pad.r + 6} y={yOf(avg) + 12} fontSize="12" fontWeight="600" fill="#1f2933">{compact(avg)}</text>
          </g>
        )}
        {n <= 14 && months.map((m, i) => {
          const v = Math.max(0, values[i] || 0);
          return v > 0 ? <text key={`v-${m}`} x={pad.l + slot * i + slot / 2} y={yOf(v) - 6} fontSize="12" textAnchor="middle" fill="#4b5563" stroke="#fff" strokeWidth="4" paintOrder="stroke">{compact(v)}</text> : null;
        })}
        {months.map((m, i) => (
          <rect key={`hit-${m}`} x={pad.l + slot * i} y={pad.t} width={slot} height={ih + pad.b} fill="transparent" onMouseMove={e => show(e, i)} />
        ))}
      </svg>
      <HoverCard info={hover} />
    </div>
  );
};

interface YearRow {
  category: string;
  total: number;
  share: number | null;
  lines: number;
  merchants: [string, number][];
}

/** Horizontal bars, largest first: one per category, labelled with dollars and share of the year. */
const AnnualBars: React.FC<{ rows: YearRow[]; onPick: (category: string) => void }> = ({ rows, onPick }) => {
  const wrap = useRef<HTMLDivElement>(null);
  const [hover, setHover] = useState<HoverInfo | null>(null);
  const max = Math.max(1, ...rows.map(r => r.total));
  const show = (e: React.MouseEvent, r: YearRow) => {
    const out: HoverRow[] = [
      { label: 'Spent', value: money(r.total), strong: true },
      { label: 'Share of the year', value: r.share === null ? '—' : pct(r.share) },
      { label: 'Lines', value: String(r.lines) },
      ...r.merchants.map(([m, v]) => ({ label: m, value: money(v) })),
    ];
    setHover(hoverAt(e, wrap.current, r.category, out, r.merchants.length > 0 ? 'Biggest merchants shown above · click to explore its lines' : 'Click to explore its lines'));
  };
  return (
    <div className="sp-chart-wrap sp-hbars" ref={wrap} onMouseLeave={() => setHover(null)}>
      {rows.map(r => (
        <button type="button" className="sp-hbar" key={r.category} onClick={() => onPick(r.category)} onMouseMove={e => show(e, r)}>
          <span className="name">{r.category}</span>
          <span className="track"><i style={{ width: `${(Math.max(0, r.total) / max) * 100}%` }} /></span>
          <span className="amt">{money(r.total)}</span>
          <span className="pct">{r.share === null || r.total <= 0 ? '—' : pct(r.share)}</span>
        </button>
      ))}
      <HoverCard info={hover} />
    </div>
  );
};

function pct(share: number): string {
  const v = share * 100;
  return (v > 0 && v < 0.1 ? '<0.1' : v.toFixed(v < 10 ? 1 : 0)) + '%';
}


function niceStep(raw: number): number {
  if (raw <= 0) return 1;
  const p = Math.pow(10, Math.floor(Math.log10(raw)));
  const r = raw / p;
  const m = r <= 1 ? 1 : r <= 2 ? 2 : r <= 2.5 ? 2.5 : r <= 5 ? 5 : 10;
  return m * p;
}

const SpendingTab: React.FC = () => {
  const [view, setView] = useState<View>('overview');
  const [data, setData] = useState<SpendingLinesResponse | null>(null);
  const [review, setReview] = useState<SpendingReview | null>(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [preset, setPreset] = useState<Preset>('last12');
  const [customFrom, setCustomFrom] = useState('');
  const [customTo, setCustomTo] = useState('');
  const [netRefunds, setNetRefunds] = useState(true);
  const [showExcluded, setShowExcluded] = useState(false);
  const [catFilter, setCatFilter] = useState<string[]>([]);
  const [accountFilter, setAccountFilter] = useState<string[]>([]);
  const [holderFilter, setHolderFilter] = useState<string[]>([]);
  const [search, setSearch] = useState('');
  const [dim, setDim] = useState<Dim>('category');
  const [selectedRow, setSelectedRow] = useState<string | null>(null);
  const [ruleFor, setRuleFor] = useState<string | null>(null);
  const [rulePattern, setRulePattern] = useState('');
  const [ruleCategory, setRuleCategory] = useState('');
  const [listLimit, setListLimit] = useState(100);
  const [chartCat, setChartCat] = useState('');
  const [year, setYear] = useState('');

  const [queue, setQueue] = useState<ReviewQueue>('decide');
  const [status, setStatus] = useState<Status>('all');
  const [reasonFilter, setReasonFilter] = useState<string[]>([]);
  const [lineSort, setLineSort] = useState<LineSort>('date');
  const [lineAccount, setLineAccount] = useState('');
  const [lineHolder, setLineHolder] = useState('');
  const [lineCategory, setLineCategory] = useState('');
  const [lineKind, setLineKind] = useState('');
  const [lineSearch, setLineSearch] = useState('');
  const [importResult, setImportResult] = useState<SpendingImportResult | null>(null);
  const [imports, setImports] = useState<SpendingImportRecord[]>([]);
  const [dragOver, setDragOver] = useState(false);
  const fileRef = useRef<HTMLInputElement>(null);
  const folderRef = useRef<HTMLInputElement>(null);

  const load = useCallback(async () => {
    try {
      const [lines, rev] = await Promise.all([spendingApi.lines(true), spendingApi.review()]);
      setData(lines);
      setReview(rev);
      setError(null);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not load spending data');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  useEffect(() => {
    if (view === 'import') spendingApi.imports().then(setImports).catch(() => undefined);
  }, [view, importResult]);

  useEffect(() => {
    const el = folderRef.current;
    if (el) el.setAttribute('webkitdirectory', '');
  }, [view]);

  const act = useCallback(async (work: () => Promise<unknown>) => {
    setBusy(true);
    try {
      await work();
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'The change did not save');
    } finally {
      setBusy(false);
    }
  }, [load]);

  const lines = useMemo(() => data?.lines ?? [], [data]);
  const categories = data?.categories ?? [];
  const accounts = data?.accounts ?? [];

  const lastDate = useMemo(() => {
    let last = '';
    for (const l of lines) if (l.counted && l.date > last) last = l.date;
    return last || new Date().toISOString().slice(0, 10);
  }, [lines]);

  /** The newest month with most of its days loaded; a month with a few days of data is not compared against full ones. */
  const headlineMonth = useMemo(() => {
    const day = parseInt(lastDate.slice(8, 10), 10);
    return day >= 25 ? ym(lastDate) : ym(shiftMonths(lastDate.slice(0, 7) + '-01', -1));
  }, [lastDate]);

  const period = useMemo((): { from: string | null; to: string | null } => {
    const to = headlineMonth === ym(lastDate) ? lastDate : prevDay(shiftMonths(headlineMonth + '-01', 1));
    if (preset === 'all') return { from: null, to: null };
    if (preset === 'ytd') return { from: headlineMonth.slice(0, 4) + '-01-01', to };
    if (preset === 'custom') return { from: customFrom || null, to: customTo || null };
    return { from: shiftMonths(headlineMonth + '-01', -11), to };
  }, [preset, lastDate, headlineMonth, customFrom, customTo]);

  const inPeriod = useCallback((l: SpendingLine) => (!period.from || l.date >= period.from) && (!period.to || l.date <= period.to), [period]);

  const holders = useMemo(() => Array.from(new Set(lines.map(l => l.holder || 'Unassigned'))).sort(), [lines]);

  /** Counted lines in the period, before the rail filters. */
  const periodLines = useMemo(() => lines.filter(l => l.counted && inPeriod(l) && (netRefunds || !isRefund(l))), [lines, inPeriod, netRefunds]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    return periodLines.filter(l =>
      (catFilter.length === 0 || catFilter.includes(l.category))
      && (accountFilter.length === 0 || accountFilter.includes(l.account))
      && (holderFilter.length === 0 || holderFilter.includes(l.holder || 'Unassigned'))
      && (!q || l.merchant.toLowerCase().includes(q) || l.description.toLowerCase().includes(q) || (l.product || '').toLowerCase().includes(q)));
  }, [periodLines, catFilter, accountFilter, holderFilter, search]);

  const months = useMemo(() => {
    const src = filtered.length > 0 ? filtered : periodLines;
    if (src.length === 0) return [] as string[];
    let lo = src[0].date;
    let hi = src[0].date;
    for (const l of src) {
      if (l.date < lo) lo = l.date;
      if (l.date > hi) hi = l.date;
    }
    return monthRange(period.from ? ym(period.from) : ym(lo), period.to ? ym(period.to) : ym(hi));
  }, [filtered, periodLines, period]);

  /**
   * Fixed colours for the eight biggest categories over all the data, so a category keeps its colour whatever the
   * period or filter; every other category is neutral and folds into "Everything else" in a chart.
   */
  const categoryColors = useMemo(() => {
    const totals = new Map<string, number>();
    for (const l of lines) if (l.counted) totals.set(l.category, (totals.get(l.category) || 0) - l.amount);
    const ranked = Array.from(totals.entries()).filter(e => e[1] > 0).sort((a, b) => b[1] - a[1]).slice(0, PALETTE.length);
    return new Map(ranked.map(([c], i) => [c, PALETTE[i]]));
  }, [lines]);

  const colorFor = useCallback((key: string, by: Dim): string => (by === 'category' ? categoryColors.get(key) : undefined) ?? NEUTRAL, [categoryColors]);

  /**
   * Stacked series for a chart. Categories: those with a fixed colour, the rest as "Everything else". Other groupings
   * (merchant, account, holder) have no lasting identity, so the biggest ones in this chart take the palette in order.
   */
  const seriesFor = useCallback((src: SpendingLine[], by: Dim, top = 8): Series[] => {
    const totals = new Map<string, number>();
    const perMonth = new Map<string, number[]>();
    const idx = new Map<string, number>();
    months.forEach((m, i) => idx.set(m, i));
    for (const l of src) {
      const k = dimKey(l, by);
      const i = idx.get(ym(l.date));
      if (i === undefined) continue;
      totals.set(k, (totals.get(k) || 0) - l.amount);
      if (!perMonth.has(k)) perMonth.set(k, new Array(months.length).fill(0));
      perMonth.get(k)![i] -= l.amount;
    }
    const ranked = Array.from(totals.entries()).sort((a, b) => b[1] - a[1]).map(e => e[0]);
    const keep = by === 'category' ? ranked.filter(k => categoryColors.has(k)) : ranked.slice(0, Math.min(top, PALETTE.length));
    const kept = new Set(keep);
    const rest = ranked.filter(k => !kept.has(k));
    const out: Series[] = keep.map((k, i) => ({ name: k, color: by === 'category' ? categoryColors.get(k)! : PALETTE[i], values: perMonth.get(k)! }));
    if (rest.length > 0) {
      const sum = new Array(months.length).fill(0);
      for (const k of rest) perMonth.get(k)!.forEach((v, i) => { sum[i] += v; });
      out.push({ name: OTHER_SERIES, color: OTHER_COLOR, values: sum });
    }
    return out;
  }, [months, categoryColors]);

  /**
   * How much of a month the imported files cover: the share of accounts whose statements span it. Amazon orders are
   * not an account, so a month with only Amazon orders has no coverage. Three quarters or more counts as a full month.
   */
  const coverage = useMemo(() => {
    const spans = accounts.filter(a => a.firstDate && a.lastDate).map(a => [ym(a.firstDate!), ym(a.lastDate!)] as const);
    const of = (m: string) => spans.filter(([lo, hi]) => lo <= m && m <= hi).length;
    return { accounts: spans.length, of, full: (m: string) => spans.length > 0 && of(m) / spans.length >= 0.75 };
  }, [accounts]);

  /** Counted lines over all time, with or without refunds as the toggle says. */
  const allCounted = useMemo(() => lines.filter(l => l.counted && (netRefunds || !isRefund(l))), [lines, netRefunds]);

  const reviewCount = (review?.proposed.length ?? 0) + (review?.unmatchedPayments.length ?? 0) + (review?.uncategorised.length ?? 0);

  // ---- line edits ----

  const setCategory = (l: SpendingLine, category: string) => act(() => spendingApi.updateLine(l.id, { category }));
  const setCounted = (l: SpendingLine, counted: boolean) => act(() => spendingApi.updateLine(l.id, { counted }));
  const openRule = (l: SpendingLine) => {
    setRuleFor(l.id);
    setRulePattern(l.source === 'amazon' ? (l.product || '').split(/[,|(]/)[0].trim().slice(0, 40) : l.merchant);
    setRuleCategory(l.category);
  };
  const saveRule = (l: SpendingLine) => {
    const pattern = rulePattern.trim();
    if (!pattern) return;
    setRuleFor(null);
    act(() => spendingApi.updateLine(l.id, { category: ruleCategory, rulePattern: pattern }));
  };

  const categorySelect = (l: SpendingLine) => (
    <select value={l.category} onChange={e => setCategory(l, e.target.value)} disabled={busy} aria-label="Category">
      {categories.map(c => <option key={c} value={c}>{c}</option>)}
    </select>
  );

  const ruleEditor = (l: SpendingLine) => ruleFor === l.id ? (
    <div className="sp-toolbar" style={{ marginTop: 6, marginBottom: 0 }}>
      <span className="sp-muted" style={{ fontSize: 12 }}>Whenever the text contains</span>
      <input type="text" value={rulePattern} onChange={e => setRulePattern(e.target.value)} aria-label="Rule pattern" style={{ minWidth: 160 }} />
      <span className="sp-muted" style={{ fontSize: 12 }}>file it under</span>
      <select value={ruleCategory} onChange={e => setRuleCategory(e.target.value)} aria-label="Rule category">
        {categories.map(c => <option key={c} value={c}>{c}</option>)}
      </select>
      <button type="button" className="sp-btn p sm" onClick={() => saveRule(l)} disabled={busy}>Save rule</button>
      <button type="button" className="sp-btn sm" onClick={() => setRuleFor(null)}>Cancel</button>
    </div>
  ) : null;

  const statusCell = (l: SpendingLine) => {
    const r = reasonOf(l);
    return (
      <td className="status">
        {r ? <span className="sp-tag xfer">{REASON_GROUPS[r.key]}</span> : <span className="sp-tag ref">counted</span>}
        {l.manual && r?.key !== 'manual' && <span className="sp-tag hand">edited by hand</span>}
        <small>{r ? r.label : l.amount > 0 ? 'a credit, netted against spending' : l.kind !== 'PURCHASE' && kindLabel(l.kind) ? `counted as a ${kindLabel(l.kind)}` : ''}</small>
      </td>
    );
  };

  const lineRows = (src: SpendingLine[], opts: { editable?: boolean; limit?: number; status?: boolean } = {}) => {
    const shown = opts.limit ? src.slice(0, opts.limit) : src;
    const cols = 5 + (opts.status ? 1 : 0) + (opts.editable ? 1 : 0);
    return (
      <div className="sp-scroll">
        <table className="sp-table sp-lines">
          <thead>
            <tr>
              <th>Date</th>
              <th>Merchant</th>
              <th>Account</th>
              <th>Category</th>
              {opts.status && <th>Status</th>}
              <th className="num">Amount</th>
              {opts.editable && <th></th>}
            </tr>
          </thead>
          <tbody>
            {shown.map(l => (
              <React.Fragment key={l.id}>
                <tr className={l.counted ? '' : 'sp-muted'}>
                  <td style={{ whiteSpace: 'nowrap' }}>{l.date}</td>
                  <td className="desc" title={l.description}>
                    {l.source === 'amazon' ? 'Amazon' : l.merchant}
                    {' '}
                    {l.matchType && <span className={`sp-tag ${l.counted ? 'ref' : 'xfer'}`}>{matchLabel(l.matchType)}</span>}
                    {!l.matchType && kindLabel(l.kind) && l.kind !== 'PURCHASE' && <span className="sp-tag">{kindLabel(l.kind)}</span>}
                    <small>{l.source === 'amazon' ? l.product : l.description}{l.note ? ` · ${l.note}` : ''}</small>
                  </td>
                  <td>{l.account}{l.holder ? <small className="sp-muted"> · {l.holder}</small> : null}</td>
                  <td>{opts.editable && l.source !== 'amazonRefund' ? categorySelect(l) : l.category}</td>
                  {opts.status && statusCell(l)}
                  <td className={`num ${l.amount > 0 ? 'sp-pos' : ''}`}>{money(l.amount, 2)}</td>
                  {opts.editable && (
                    <td style={{ whiteSpace: 'nowrap' }}>
                      {l.source !== 'amazonRefund' && <button type="button" className="sp-btn sm" onClick={() => openRule(l)} disabled={busy}>Rule</button>}
                      {' '}
                      {l.source !== 'amazonRefund' && (
                        <button type="button" className="sp-btn sm" onClick={() => setCounted(l, !l.counted)} disabled={busy} title={l.counted ? 'Leave this line out of spending' : 'Count this line as spending'}>
                          {l.counted ? 'Exclude' : 'Count'}
                        </button>
                      )}
                    </td>
                  )}
                </tr>
                {ruleFor === l.id && <tr><td colSpan={cols}>{ruleEditor(l)}</td></tr>}
              </React.Fragment>
            ))}
            {shown.length === 0 && <tr><td colSpan={cols} className="sp-empty">Nothing here.</td></tr>}
          </tbody>
        </table>
        {opts.limit && src.length > opts.limit && (
          <p className="sp-note">{src.length - opts.limit} more. <button type="button" className="sp-btn sm" onClick={() => setListLimit(listLimit + 200)}>Show more</button></p>
        )}
      </div>
    );
  };

  // ---- views ----

  const periodBarFor = (withRefunds: boolean) => (
    <div className="sp-toolbar">
      <div className="sp-seg" role="group" aria-label="Period">
        <button type="button" className={preset === 'last12' ? 'on' : ''} onClick={() => setPreset('last12')}>Last 12 months</button>
        <button type="button" className={preset === 'ytd' ? 'on' : ''} onClick={() => setPreset('ytd')}>Year to date</button>
        <button type="button" className={preset === 'all' ? 'on' : ''} onClick={() => setPreset('all')}>Everything</button>
        <button type="button" className={preset === 'custom' ? 'on' : ''} onClick={() => setPreset('custom')}>Custom</button>
      </div>
      {preset === 'custom' && (
        <>
          <input type="date" value={customFrom} onChange={e => setCustomFrom(e.target.value)} aria-label="From" />
          <input type="date" value={customTo} onChange={e => setCustomTo(e.target.value)} aria-label="To" />
        </>
      )}
      {withRefunds && <label className="sp-check"><input type="checkbox" checked={netRefunds} onChange={e => setNetRefunds(e.target.checked)} /> Net of refunds</label>}
      <span className="sp-muted" style={{ fontSize: 12, marginLeft: 'auto' }}>Data through {lastDate}</span>
    </div>
  );
  const periodBar = periodBarFor(true);

  const renderOverview = () => {
    if (periodLines.length === 0) {
      return <div className="sp-empty">No spending in this period yet. Import your bank, card and Amazon files under Import.</div>;
    }
    const spent = -periodLines.reduce((s, l) => s + l.amount, 0);
    const lastMonth = headlineMonth;
    const byMonth = new Map<string, number>();
    for (const l of periodLines) byMonth.set(ym(l.date), (byMonth.get(ym(l.date)) || 0) - l.amount);
    const thisMonth = byMonth.get(lastMonth) || 0;
    const monthCount = months.length || 1;
    const avg = spent / monthCount;
    const refunds = periodLines.filter(l => l.amount > 0).reduce((s, l) => s + l.amount, 0);
    const excluded = lines.filter(l => !l.counted && inPeriod(l) && l.amount < 0 && (l.kind === 'TRANSFER' || l.kind === 'PAYMENT' || l.kind === 'LOAN_PAYMENT' || l.kind === 'LOAN_PRINCIPAL' || l.matchType === 'P2P_INTERNAL')).reduce((s, l) => s - l.amount, 0);
    const diff = avg > 0 ? Math.round(((thisMonth - avg) / avg) * 100) : 0;

    // The table: the headline month against the average of the fully loaded months in the year before it.
    const avgMonths = Array.from({ length: 12 }, (_, k) => ym(shiftMonths(lastMonth + '-01', -(k + 1)))).filter(m => coverage.full(m));
    const avgSet = new Set(avgMonths);
    const catNow = new Map<string, number>();
    const catSum = new Map<string, number>();
    for (const l of allCounted) {
      const m = ym(l.date);
      if (m === lastMonth) catNow.set(l.category, (catNow.get(l.category) || 0) - l.amount);
      else if (avgSet.has(m)) catSum.set(l.category, (catSum.get(l.category) || 0) - l.amount);
    }
    const catRows = Array.from(new Set([...Array.from(catNow.keys()), ...Array.from(catSum.keys())]))
      .map(c => ({ c, now: catNow.get(c) || 0, avg: avgMonths.length ? (catSum.get(c) || 0) / avgMonths.length : null }))
      .sort((a, b) => b.now - a.now || (b.avg ?? 0) - (a.avg ?? 0));
    const catMax = Math.max(1, ...catRows.map(r => Math.max(r.now, r.avg ?? 0)));

    // The chart: monthly totals for everything or one category, with the average of the fully loaded months.
    const chartLines = chartCat ? periodLines.filter(l => l.category === chartCat) : periodLines;
    const idx = new Map<string, number>();
    months.forEach((m, i) => idx.set(m, i));
    const values = new Array(months.length).fill(0);
    for (const l of chartLines) {
      const i = idx.get(ym(l.date));
      if (i !== undefined) values[i] -= l.amount;
    }
    const partial = months.map(m => !coverage.full(m));
    const fullIdx = months.map((_, i) => i).filter(i => !partial[i]);
    const chartAvg = fullIdx.length ? fullIdx.reduce((s, i) => s + values[i], 0) / fullIdx.length : null;
    const detail = (i: number) => {
      const m = months[i];
      const by = new Map<string, number>();
      for (const l of chartLines) {
        if (ym(l.date) !== m) continue;
        const k = chartCat ? dimKey(l, 'merchant') : l.category;
        by.set(k, (by.get(k) || 0) - l.amount);
      }
      const ranked = Array.from(by.entries()).sort((a, b) => b[1] - a[1]);
      const shown = ranked.slice(0, 6);
      const rest = ranked.slice(6);
      const rows: HoverRow[] = shown.map(([k, v]) => ({ label: k, value: money(v), color: chartCat ? undefined : colorFor(k, 'category') }));
      if (rest.length) rows.push({ label: `${rest.length} more`, value: money(rest.reduce((s, e) => s + e[1], 0)) });
      rows.push({ label: 'Total', value: money(values[i]), strong: true });
      return {
        rows,
        note: partial[i] ? `Only ${coverage.of(m)} of ${coverage.accounts} accounts loaded for this month, so it is left out of the average.` : undefined,
      };
    };
    const chartCats = categories.filter(c => periodLines.some(l => l.category === c));
    return (
      <>
        {periodBar}
        <div className="sp-tiles">
          <div className="sp-tile"><div className="lab">Spent, {monthLabel(lastMonth)}</div><div className="val">{compact(thisMonth)}</div><div className="sub">{avg > 0 ? <><b className={diff < 0 ? 'down' : ''}>{diff >= 0 ? '+' : ''}{diff}%</b> vs the period's monthly average</> : ' '}</div></div>
          <div className="sp-tile"><div className="lab">Spent in period</div><div className="val">{compact(spent)}</div><div className="sub">{compact(avg)} a month over {monthCount} month{monthCount === 1 ? '' : 's'}</div></div>
          <div className="sp-tile"><div className="lab">Refunds and credits</div><div className="val">{compact(refunds)}</div><div className="sub">{netRefunds ? 'already netted out above' : 'shown separately'}</div></div>
          <div className="sp-tile" style={{ cursor: 'pointer' }} onClick={() => { setStatus('out'); setReasonFilter([]); setView('lines'); }} role="button" tabIndex={0}><div className="lab">Left out as transfers</div><div className="val">{compact(excluded)}</div><div className="sub">card payments and moves between accounts · see every line left out</div></div>
          <div className="sp-tile" style={{ cursor: 'pointer' }} onClick={() => setView('review')} role="button" tabIndex={0}><div className="lab">Needs a look</div><div className="val">{reviewCount}</div><div className="sub">{review?.proposed.length ?? 0} pairs, {review?.unmatchedPayments.length ?? 0} payments, {review?.uncategorised.length ?? 0} uncategorised</div></div>
        </div>
        <div className="sp-card">
          <h3>{chartCat || 'All spending'} by month<small>{netRefunds ? 'net of refunds' : 'refunds not netted'} · hover a month for its breakdown</small></h3>
          <div className="sp-toolbar">
            <select value={chartCat} onChange={e => setChartCat(e.target.value)} aria-label="Category to chart">
              <option value="">All categories</option>
              {chartCats.map(c => <option key={c} value={c}>{c}</option>)}
            </select>
            {chartCat && <button type="button" className="sp-btn sm" onClick={() => { setCatFilter([chartCat]); setSelectedRow(null); setView('explore'); }}>See its lines</button>}
            {chartCat && <button type="button" className="sp-btn sm" onClick={() => setChartCat('')}>Back to all</button>}
          </div>
          <MonthlyBars months={months} values={values} partial={partial} avg={chartAvg} detail={detail} ariaLabel={`${chartCat || 'All spending'} by month`} />
          <div className="sp-legend">
            <span><i style={{ background: BAR_COLOR }} />Month fully loaded</span>
            {partial.some(Boolean) && <span><i style={{ background: BAR_PARTIAL }} />Some account files missing</span>}
            {chartAvg !== null && <span><i className="dash" />Average of the {fullIdx.length} fully loaded month{fullIdx.length === 1 ? '' : 's'}</span>}
          </div>
        </div>
        <div className="sp-card">
          <h3>Categories, {monthLabel(lastMonth)}<small>{avgMonths.length ? `against each category's average over the ${avgMonths.length} fully loaded month${avgMonths.length === 1 ? '' : 's'} before it` : 'no fully loaded months before it to compare with'} · click one to chart it above</small></h3>
          <div className="sp-scroll">
            <table className="sp-table sp-cat-table">
              <thead><tr><th>Category</th><th className="num">{monthLabel(lastMonth, false)}</th><th className="num">Monthly average</th><th className="num">vs average</th></tr></thead>
              <tbody>
                {catRows.map(r => {
                  const d = r.avg === null ? null : r.now - r.avg;
                  return (
                    <tr key={r.c} className={`clickable ${chartCat === r.c ? 'sel' : ''}`} onClick={() => { setChartCat(chartCat === r.c ? '' : r.c); window.scrollTo({ top: 0, behavior: 'smooth' }); }}>
                      <td>
                        <span className="sp-swatch" style={{ background: colorFor(r.c, 'category') }} />{r.c}
                        <div className="sp-bar">
                          <i style={{ width: `${(Math.max(0, r.now) / catMax) * 100}%`, background: BAR_COLOR }} />
                          {r.avg !== null && r.avg > 0 && <b style={{ left: `${(r.avg / catMax) * 100}%` }} title={`average ${money(r.avg)}`} />}
                        </div>
                      </td>
                      <td className="num">{money(r.now)}</td>
                      <td className="num sp-muted">{r.avg === null ? '—' : money(r.avg)}</td>
                      <td className={`num ${d !== null && d <= 0 ? 'sp-pos' : ''}`}>{d === null || Math.round(d) === 0 ? '—' : (d > 0 ? '+' : '−') + money(Math.abs(d))}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
          <p className="sp-note">The bar is {monthLabel(lastMonth)}; the dark tick is the category's monthly average.</p>
        </div>
      </>
    );
  };

  const renderAnnual = () => {
    const lastYm = ym(lastDate);
    const thisYear = lastDate.slice(0, 4);
    const yearsAll = Array.from(new Set(allCounted.map(l => l.date.slice(0, 4)))).sort().reverse();
    if (yearsAll.length === 0) {
      return <div className="sp-empty">No spending yet. Import your bank, card and Amazon files under Import.</div>;
    }
    const monthsOf = (y: string) => Array.from({ length: 12 }, (_, k) => `${y}-${String(k + 1).padStart(2, '0')}`).filter(m => m <= lastYm);
    const infoOf = (y: string) => {
      const ms = monthsOf(y);
      const full = ms.filter(m => coverage.full(m)).length;
      const accts = Math.max(0, ...ms.map(m => coverage.of(m)));
      const complete = full === 12;
      const through = `${MONTHS[parseInt(lastDate.slice(5, 7), 10) - 1]} ${parseInt(lastDate.slice(8, 10), 10)}`;
      const label = accts === 0 ? 'Amazon orders only'
        : complete ? 'every month fully loaded'
        : y === thisYear ? `through ${through} · ${full} of ${ms.length} months fully loaded`
        : `${full} of 12 months fully loaded · up to ${accts} of ${coverage.accounts} accounts`;
      // The year in progress is not short of anything when only its current month is still open.
      const loaded = complete || (y === thisYear && full >= ms.length - 1 && ms.length > 0 && coverage.full(ms[ms.length - 2] ?? ms[0]));
      return { full, accts, complete, loaded, label };
    };
    const covered = yearsAll.filter(y => infoOf(y).accts > 0);
    const y = year && yearsAll.includes(year) ? year : (covered[0] ?? yearsAll[0]);
    const info = infoOf(y);

    const yearRows = (yy: string) => {
      const by = new Map<string, { total: number; lines: number; merchants: Map<string, number> }>();
      for (const l of allCounted) {
        if (!l.date.startsWith(yy)) continue;
        const e = by.get(l.category) || { total: 0, lines: 0, merchants: new Map<string, number>() };
        e.total -= l.amount;
        e.lines++;
        const mk = dimKey(l, 'merchant');
        e.merchants.set(mk, (e.merchants.get(mk) || 0) - l.amount);
        by.set(l.category, e);
      }
      const total = Array.from(by.values()).reduce((s, e) => s + e.total, 0);
      const rows: YearRow[] = Array.from(by.entries()).map(([category, e]) => ({
        category,
        total: e.total,
        share: total > 0 ? e.total / total : null,
        lines: e.lines,
        merchants: Array.from(e.merchants.entries()).filter(x => x[1] > 0).sort((a, b) => b[1] - a[1]).slice(0, 3),
      })).sort((a, b) => b.total - a.total);
      return { rows, total };
    };
    const sel = yearRows(y);
    const fullMonths = monthsOf(y).filter(m => coverage.full(m));
    const fullSpend = allCounted.filter(l => l.date.startsWith(y) && coverage.full(ym(l.date))).reduce((s, l) => s - l.amount, 0);
    const perMonth = fullMonths.length ? fullSpend / fullMonths.length : null;

    const tableYears = Array.from(new Set([...covered.slice(0, 4), y])).sort().reverse();
    const tables = new Map(tableYears.map(yy => [yy, yearRows(yy)]));
    const byCat = (yy: string, c: string) => tables.get(yy)!.rows.find(r => r.category === c);
    const tableCats = Array.from(new Set(tableYears.flatMap(yy => tables.get(yy)!.rows.map(r => r.category))))
      .sort((a, b) => (byCat(y, b)?.total ?? 0) - (byCat(y, a)?.total ?? 0) || (byCat(tableYears[0], b)?.total ?? 0) - (byCat(tableYears[0], a)?.total ?? 0));
    const pick = (c: string) => {
      setPreset('custom');
      setCustomFrom(`${y}-01-01`);
      setCustomTo(`${y}-12-31`);
      setCatFilter([c]);
      setSelectedRow(null);
      setDim('merchant');
      setView('explore');
    };
    const older = yearsAll.filter(yy => !covered.includes(yy));
    return (
      <>
        <div className="sp-toolbar">
          <div className="sp-seg" role="group" aria-label="Year">
            {covered.map(yy => <button type="button" key={yy} className={y === yy ? 'on' : ''} onClick={() => setYear(yy)}>{yy}</button>)}
          </div>
          {older.length > 0 && (
            <select value={older.includes(y) ? y : ''} onChange={e => e.target.value && setYear(e.target.value)} aria-label="Earlier years">
              <option value="">Earlier years (Amazon only)</option>
              {older.map(yy => <option key={yy} value={yy}>{yy}</option>)}
            </select>
          )}
          <label className="sp-check"><input type="checkbox" checked={netRefunds} onChange={e => setNetRefunds(e.target.checked)} /> Net of refunds</label>
        </div>
        <div className="sp-tiles">
          <div className="sp-tile"><div className="lab">Spent in {y}</div><div className="val">{compact(sel.total)}</div><div className="sub">{info.label}</div></div>
          <div className="sp-tile"><div className="lab">A month</div><div className="val">{perMonth === null ? '—' : compact(perMonth)}</div><div className="sub">{perMonth === null ? 'no fully loaded month this year' : `average of the ${fullMonths.length} fully loaded month${fullMonths.length === 1 ? '' : 's'}`}</div></div>
          <div className="sp-tile"><div className="lab">Biggest category</div><div className="val">{sel.rows[0] && sel.rows[0].share !== null ? pct(sel.rows[0].share) : '—'}</div><div className="sub">{sel.rows[0]?.category ?? ''}</div></div>
          <div className="sp-tile"><div className="lab">Top five categories</div><div className="val">{sel.total > 0 ? pct(sel.rows.slice(0, 5).reduce((s, r) => s + Math.max(0, r.total), 0) / sel.total) : '—'}</div><div className="sub">of the year's spending, out of {sel.rows.length} categories</div></div>
        </div>
        {!info.loaded && (
          <p className="sp-note sp-warn">{info.accts === 0
            ? `${y} has only Amazon orders: no bank or card statements reach back this far, so the total and the shares are Amazon's alone.`
            : `${y} is not fully loaded (${info.label}), so its total is understated; the shares are still a fair split of what is loaded.`}</p>
        )}
        <div className="sp-card">
          <h3>Where the money went in {y}<small>dollars and share of the year · hover for the biggest merchants · click a category to explore its lines</small></h3>
          <AnnualBars rows={sel.rows} onPick={pick} />
        </div>
        <div className="sp-card">
          <h3>Categories by year<small>{tableYears.length > 1 ? 'the same split across the years with bank or card files' : ''}</small></h3>
          <div className="sp-scroll">
            <table className="sp-table sp-year-table">
              <thead>
                <tr>
                  <th rowSpan={2}>Category</th>
                  {tableYears.map(yy => <th key={yy} colSpan={2} className={`num ${yy === y ? 'cur' : ''}`}>{yy}{infoOf(yy).complete ? '' : ' *'}</th>)}
                </tr>
                <tr>{tableYears.map(yy => <React.Fragment key={yy}><th className="num">$</th><th className="num">%</th></React.Fragment>)}</tr>
              </thead>
              <tbody>
                {tableCats.map(c => (
                  <tr key={c} className="clickable" onClick={() => pick(c)}>
                    <td style={{ whiteSpace: 'nowrap' }}>{c}</td>
                    {tableYears.map(yy => {
                      const r = byCat(yy, c);
                      return (
                        <React.Fragment key={yy}>
                          <td className={`num ${yy === y ? 'cur' : ''} ${r ? '' : 'sp-muted'}`}>{r ? money(r.total) : '·'}</td>
                          <td className={`num sp-muted ${yy === y ? 'cur' : ''}`}>{r && r.share !== null && r.total > 0 ? pct(r.share) : ''}</td>
                        </React.Fragment>
                      );
                    })}
                  </tr>
                ))}
                <tr>
                  <td><b>Total</b></td>
                  {tableYears.map(yy => <React.Fragment key={yy}><td className={`num ${yy === y ? 'cur' : ''}`}><b>{money(tables.get(yy)!.total)}</b></td><td className={`num ${yy === y ? 'cur' : ''}`}><b>100%</b></td></React.Fragment>)}
                </tr>
              </tbody>
            </table>
          </div>
          {tableYears.some(yy => !infoOf(yy).complete) && (
            <p className="sp-note">* {tableYears.filter(yy => !infoOf(yy).complete).map(yy => `${yy}: ${infoOf(yy).label}`).join(' · ')}. A year that is not fully loaded has an understated total; compare its percentages, not its dollars.</p>
          )}
        </div>
      </>
    );
  };

  const toggle = (list: string[], v: string, set: (l: string[]) => void) => set(list.includes(v) ? list.filter(x => x !== v) : [...list, v]);

  const renderExplore = () => {
    const catCounts = new Map<string, number>();
    const accCounts = new Map<string, number>();
    for (const l of periodLines) {
      catCounts.set(l.category, (catCounts.get(l.category) || 0) + 1);
      accCounts.set(l.account, (accCounts.get(l.account) || 0) + 1);
    }
    const series = seriesFor(filtered, dim, 8);
    const seriesColor = new Map(series.filter(x => x.name !== OTHER_SERIES).map(x => [x.name, x.color]));
    const rowTotals = new Map<string, number[]>();
    const idx = new Map<string, number>();
    months.forEach((m, i) => idx.set(m, i));
    for (const l of filtered) {
      const k = dimKey(l, dim);
      const i = idx.get(ym(l.date));
      if (i === undefined) continue;
      if (!rowTotals.has(k)) rowTotals.set(k, new Array(months.length + 1).fill(0));
      const arr = rowTotals.get(k)!;
      arr[i] -= l.amount;
      arr[months.length] -= l.amount;
    }
    const rows = Array.from(rowTotals.entries()).sort((a, b) => b[1][months.length] - a[1][months.length]);
    const colTotals = new Array(months.length + 1).fill(0);
    rows.forEach(([, arr]) => arr.forEach((v, i) => { colTotals[i] += v; }));
    const listSource = (selectedRow ? filtered.filter(l => dimKey(l, dim) === selectedRow) : filtered)
      .concat(showExcluded ? lines.filter(l => !l.counted && inPeriod(l) && (!selectedRow || dimKey(l, dim) === selectedRow)) : [])
      .sort((a, b) => (a.date < b.date ? 1 : a.date > b.date ? -1 : 0));
    const total = -filtered.reduce((s, l) => s + l.amount, 0);
    return (
      <>
        {periodBar}
        <div className="sp-rail">
          <div>
            <h4>Category</h4>
            {categories.filter(c => catCounts.has(c)).map(c => (
              <label className="row" key={c}><input type="checkbox" checked={catFilter.includes(c)} onChange={() => toggle(catFilter, c, setCatFilter)} />{c}<span className="count">{catCounts.get(c)}</span></label>
            ))}
            {catFilter.length > 0 && <button type="button" className="link" onClick={() => setCatFilter([])}>Clear</button>}
            <h4>Account</h4>
            {Array.from(accCounts.keys()).sort().map(a => (
              <label className="row" key={a}><input type="checkbox" checked={accountFilter.includes(a)} onChange={() => toggle(accountFilter, a, setAccountFilter)} />{a}<span className="count">{accCounts.get(a)}</span></label>
            ))}
            {accountFilter.length > 0 && <button type="button" className="link" onClick={() => setAccountFilter([])}>Clear</button>}
            {holders.length > 1 && (
              <>
                <h4>Holder</h4>
                {holders.map(h => (
                  <label className="row" key={h}><input type="checkbox" checked={holderFilter.includes(h)} onChange={() => toggle(holderFilter, h, setHolderFilter)} />{h}</label>
                ))}
              </>
            )}
            <h4>Options</h4>
            <label className="row"><input type="checkbox" checked={showExcluded} onChange={e => setShowExcluded(e.target.checked)} />Show excluded lines in the list</label>
          </div>
          <div>
            <div className="sp-toolbar">
              <span className="sp-muted" style={{ fontSize: 13 }}>Group by</span>
              {(['category', 'merchant', 'account', 'holder'] as Dim[]).map(d => (
                <button type="button" key={d} className={`sp-chip ${dim === d ? 'on' : ''}`} onClick={() => { setDim(d); setSelectedRow(null); }}>{d[0].toUpperCase() + d.slice(1)}</button>
              ))}
              <input type="search" placeholder="Search merchant or description" value={search} onChange={e => setSearch(e.target.value)} aria-label="Search" style={{ marginLeft: 'auto' }} />
            </div>
            <div className="sp-card">
              <h3>{filtered.length} lines · {money(total)}<small>{catFilter.length > 0 ? catFilter.join(', ') : 'all categories'}{selectedRow ? ` · ${selectedRow}` : ''}</small></h3>
              {months.length > 0 ? <StackedBars months={months} series={series} height={220} /> : <div className="sp-empty">No lines match.</div>}
              <div className="sp-legend">{series.map(s => <span key={s.name}><i style={{ background: s.color }} />{s.name}</span>)}</div>
            </div>
            <div className="sp-card">
              <h3>By {dim}<small>rows: {dim} · columns: month · click a row to list its lines</small></h3>
              <div className="sp-scroll">
                <table className="sp-table">
                  <thead>
                    <tr><th>{dim[0].toUpperCase() + dim.slice(1)}</th>{months.map(m => <th key={m} className="num">{monthLabel(m)}</th>)}<th className="num">Total</th></tr>
                  </thead>
                  <tbody>
                    {rows.slice(0, 60).map(([k, arr]) => (
                      <tr key={k} className={`clickable ${selectedRow === k ? 'sel' : ''}`} onClick={() => setSelectedRow(selectedRow === k ? null : k)}>
                        <td style={{ whiteSpace: 'nowrap' }}><span className="sp-swatch" style={{ background: seriesColor.get(k) ?? NEUTRAL }} />{k}</td>
                        {arr.slice(0, months.length).map((v, i) => <td key={months[i]} className={`num ${v === 0 ? 'sp-muted' : v < 0 ? 'sp-pos' : ''}`}>{v === 0 ? '·' : money(v)}</td>)}
                        <td className="num"><b>{money(arr[months.length])}</b></td>
                      </tr>
                    ))}
                    {rows.length > 1 && (
                      <tr><td><b>Total</b></td>{colTotals.slice(0, months.length).map((v, i) => <td key={months[i]} className="num"><b>{money(v)}</b></td>)}<td className="num"><b>{money(colTotals[months.length])}</b></td></tr>
                    )}
                  </tbody>
                </table>
              </div>
              {rows.length > 60 && <p className="sp-note">Showing the 60 largest of {rows.length}. Narrow the filters or search to see the rest.</p>}
            </div>
            <div className="sp-card">
              <h3>Lines<small>{selectedRow ? `${selectedRow} · ` : ''}{listSource.length} shown newest first · change a category here, or make a rule so it sticks</small></h3>
              {lineRows(listSource, { editable: true, limit: listLimit })}
            </div>
          </div>
        </div>
      </>
    );
  };

  const renderLines = () => {
    const inPeriodLines = lines.filter(inPeriod);
    const q = lineSearch.trim().toLowerCase();
    const matchesText = (l: SpendingLine) => !q || l.merchant.toLowerCase().includes(q) || l.description.toLowerCase().includes(q) || (l.product || '').toLowerCase().includes(q) || (l.note || '').toLowerCase().includes(q);
    const narrowed = inPeriodLines.filter(l =>
      (!lineAccount || l.account === lineAccount)
      && (!lineHolder || (l.holder || 'Unassigned') === lineHolder)
      && (!lineCategory || l.category === lineCategory)
      && (!lineKind || l.kind === lineKind)
      && matchesText(l));
    const counted = narrowed.filter(l => l.counted);
    const out = narrowed.filter(l => !l.counted);
    const sum = (src: SpendingLine[], sign: 1 | -1) => src.reduce((s, l) => (sign < 0 ? l.amount < 0 : l.amount > 0) ? s + Math.abs(l.amount) : s, 0);
    const reasons = new Map<string, { n: number; total: number }>();
    for (const l of out) {
      const r = reasonOf(l)!;
      const e = reasons.get(r.key) || { n: 0, total: 0 };
      e.n++;
      e.total += Math.abs(l.amount);
      reasons.set(r.key, e);
    }
    // Category chips count the counted lines before the category filter, so picking one keeps the others visible.
    const cats = new Map<string, { n: number; total: number }>();
    for (const l of inPeriodLines) {
      if (!l.counted) continue;
      if ((lineAccount && l.account !== lineAccount) || (lineHolder && (l.holder || 'Unassigned') !== lineHolder) || (lineKind && l.kind !== lineKind) || !matchesText(l)) continue;
      const e = cats.get(l.category) || { n: 0, total: 0 };
      e.n++;
      e.total -= l.amount;
      cats.set(l.category, e);
    }
    const catTotals = Array.from(cats.entries()).sort((a, b) => b[1].total - a[1].total);
    const byStatus = status === 'counted' ? counted : status === 'out' ? out : narrowed;
    const shown = (status === 'counted' || reasonFilter.length === 0 ? byStatus : byStatus.filter(l => { const r = reasonOf(l); return !r || reasonFilter.includes(r.key); }))
      .slice()
      .sort((a, b) => lineSort === 'amount' ? Math.abs(b.amount) - Math.abs(a.amount) : (a.date < b.date ? 1 : a.date > b.date ? -1 : 0));
    const accountNames = Array.from(new Set(inPeriodLines.map(l => l.account))).sort();
    const kinds = Array.from(new Set(inPeriodLines.map(l => l.kind))).sort();
    const anyFilter = lineAccount || lineHolder || lineCategory || lineKind || q || reasonFilter.length > 0;
    return (
      <>
        {periodBarFor(false)}
        <div className="sp-tiles">
          <div className={`sp-tile ${status === 'all' ? 'sel' : ''}`} style={{ cursor: 'pointer' }} onClick={() => setStatus('all')} role="button" tabIndex={0}><div className="lab">Every line</div><div className="val">{narrowed.length}</div><div className="sub">{compact(sum(narrowed, -1))} out · {compact(sum(narrowed, 1))} in</div></div>
          <div className={`sp-tile ${status === 'counted' ? 'sel' : ''}`} style={{ cursor: 'pointer' }} onClick={() => setStatus('counted')} role="button" tabIndex={0}><div className="lab">Counted as spending</div><div className="val">{counted.length}</div><div className="sub">{compact(sum(counted, -1))} out · {compact(sum(counted, 1))} credits</div></div>
          <div className={`sp-tile ${status === 'out' ? 'sel' : ''}`} style={{ cursor: 'pointer' }} onClick={() => setStatus('out')} role="button" tabIndex={0}><div className="lab">Left out</div><div className="val">{out.length}</div><div className="sub">{compact(sum(out, -1))} out · {compact(sum(out, 1))} in</div></div>
        </div>
        <div className="sp-toolbar">
          <select value={lineAccount} onChange={e => setLineAccount(e.target.value)} aria-label="Account">
            <option value="">All accounts</option>
            {accountNames.map(a => <option key={a} value={a}>{a}</option>)}
          </select>
          {holders.length > 1 && (
            <select value={lineHolder} onChange={e => setLineHolder(e.target.value)} aria-label="Holder">
              <option value="">All holders</option>
              {holders.map(h => <option key={h} value={h}>{h}</option>)}
            </select>
          )}
          <select value={lineCategory} onChange={e => setLineCategory(e.target.value)} aria-label="Category filter">
            <option value="">All categories</option>
            {categories.map(c => <option key={c} value={c}>{c}</option>)}
          </select>
          <select value={lineKind} onChange={e => setLineKind(e.target.value)} aria-label="Kind">
            <option value="">All kinds</option>
            {kinds.map(k => <option key={k} value={k}>{kindLabel(k) || k.toLowerCase()}</option>)}
          </select>
          <input type="search" placeholder="Search merchant, description or note" value={lineSearch} onChange={e => setLineSearch(e.target.value)} aria-label="Search lines" />
          <div className="sp-seg" role="group" aria-label="Order" style={{ marginLeft: 'auto' }}>
            <button type="button" className={lineSort === 'date' ? 'on' : ''} onClick={() => setLineSort('date')}>Newest first</button>
            <button type="button" className={lineSort === 'amount' ? 'on' : ''} onClick={() => setLineSort('amount')}>Largest first</button>
          </div>
        </div>
        {status !== 'out' && catTotals.length > 0 && (
          <div className="sp-toolbar sp-reasons">
            <span className="sp-muted" style={{ fontSize: 13 }}>Counted as</span>
            {catTotals.map(([c, e]) => (
              <button type="button" key={c} className={`sp-chip ${lineCategory === c ? 'on' : ''}`} onClick={() => { setLineCategory(lineCategory === c ? '' : c); if (status === 'all') setStatus('counted'); }}>
                <span className="sp-swatch" style={{ background: colorFor(c, 'category') }} />{c} <span className="x">{e.n} · {compact(e.total)}</span>
              </button>
            ))}
            {lineCategory && <button type="button" className="sp-chip" onClick={() => setLineCategory('')}>Clear</button>}
          </div>
        )}
        {status !== 'counted' && reasons.size > 0 && (
          <div className="sp-toolbar sp-reasons">
            <span className="sp-muted" style={{ fontSize: 13 }}>Left out because</span>
            {Object.keys(REASON_GROUPS).filter(k => reasons.has(k)).map(k => (
              <button type="button" key={k} className={`sp-chip ${reasonFilter.includes(k) ? 'on' : ''}`} onClick={() => { toggle(reasonFilter, k, setReasonFilter); if (status === 'all') setStatus('out'); }}>
                {REASON_GROUPS[k]} <span className="x">{reasons.get(k)!.n} · {compact(reasons.get(k)!.total)}</span>
              </button>
            ))}
            {reasonFilter.length > 0 && <button type="button" className="sp-chip" onClick={() => setReasonFilter([])}>Clear</button>}
          </div>
        )}
        <div className="sp-card">
          <h3>
            {shown.length} line{shown.length === 1 ? '' : 's'} · {money(sum(shown, -1))} out{sum(shown, 1) > 0 ? ` · ${money(sum(shown, 1))} in` : ''}
            <small>{status === 'counted' ? 'counted as spending' : status === 'out' ? 'left out of spending' : 'counted and left out'}{anyFilter ? ', after the filters' : ''} · the Status column says why; Count or Exclude overrides it</small>
          </h3>
          {lineRows(shown, { editable: true, status: true, limit: listLimit })}
        </div>
      </>
    );
  };

  const pair = (m: SpendingMatch, actions: React.ReactNode) => {
    const [a, ...rest] = m.lines;
    const side = (l: SpendingLine | undefined) => l ? (
      <div className="side">
        <div className="a">{money(l.amount, 2)} {l.source === 'amazon' && <span className="sp-tag">Amazon item</span>}</div>
        <div className="d" title={l.description}>{l.account} · {l.date} · {l.source === 'amazon' ? l.product : l.description}</div>
      </div>
    ) : <div className="side sp-muted">(line removed)</div>;
    const right = rest.length <= 1 ? side(rest[0]) : (
      <div className="side">
        <div className="a">{rest.length} Amazon items · {money(rest.reduce((s, l) => s + Math.abs(l.amount), 0), 2)}</div>
        <div className="d">{rest.map(l => l.product).join(' · ')}</div>
      </div>
    );
    return (
      <div className="sp-pair" key={m.id}>
        {side(a)}
        <div className="link">{m.type === 'REFUND_OF' || m.type === 'FEE_OF' ? '→' : '⇄'}</div>
        <div>
          {right}
          <div className="conf">{matchLabel(m.type)} · {m.note} · confidence {m.confidence}%</div>
        </div>
        <div className="btns">{actions}</div>
      </div>
    );
  };

  const renderReview = () => {
    if (!review) return null;
    const decide = review.proposed.length + review.unmatchedPayments.length + review.uncategorised.length;
    return (
      <>
        <div className="sp-toolbar">
          <div className="sp-seg" role="group" aria-label="Queue">
            <button type="button" className={queue === 'decide' ? 'on' : ''} onClick={() => setQueue('decide')}>Needs a decision · {decide}</button>
            <button type="button" className={queue === 'applied' ? 'on' : ''} onClick={() => setQueue('applied')}>Matched automatically · {review.applied.length}</button>
            <button type="button" className={queue === 'rules' ? 'on' : ''} onClick={() => setQueue('rules')}>Rules · {review.rules.length}</button>
          </div>
          <button type="button" className="sp-btn" style={{ marginLeft: 'auto' }} onClick={() => act(() => spendingApi.rematch())} disabled={busy}>Run matching again</button>
        </div>
        {queue === 'decide' && (
          <>
            <div className="sp-card">
              <h3>Possible pairs<small>the matcher is not sure; confirm or keep them apart</small></h3>
              {review.proposed.length === 0 && <div className="sp-empty">No pairs waiting.</div>}
              {review.proposed.map(m => pair(m, (
                <>
                  <button type="button" className="sp-btn sm" onClick={() => act(() => spendingApi.rejectMatch(m.id))} disabled={busy}>Not a pair</button>
                  <button type="button" className="sp-btn p sm" onClick={() => act(() => spendingApi.confirmMatch(m.id))} disabled={busy}>Confirm</button>
                </>
              )))}
            </div>
            <div className="sp-card">
              <h3>Card and loan payments with the other side not imported<small>counted as spending, since the card's or loan's own lines are not here; exclude one if the other side is imported under another name</small></h3>
              {lineRows(review.unmatchedPayments, { editable: true })}
            </div>
            <div className="sp-card">
              <h3>Uncategorised<small>largest first; a rule files every line with the same text</small></h3>
              {lineRows(review.uncategorised, { editable: true, limit: listLimit })}
            </div>
          </>
        )}
        {queue === 'applied' && (
          <div className="sp-card">
            <h3>Matched automatically<small>each pair is counted once; undo any that is wrong</small></h3>
            {review.applied.length === 0 && <div className="sp-empty">Nothing matched yet.</div>}
            {review.applied.map(m => pair(m, (
              <button type="button" className="sp-btn sm" onClick={() => act(() => spendingApi.rejectMatch(m.id))} disabled={busy}>{m.status === 'CONFIRMED' ? 'Undo' : 'Not a pair'}</button>
            )))}
          </div>
        )}
        {queue === 'rules' && (
          <div className="sp-card">
            <h3>Rules you taught<small>applied before the built-in dictionary, newest first</small></h3>
            {review.rules.length === 0 && <div className="sp-empty">No rules yet. Use Rule next to a line in Explore or the queues above.</div>}
            {review.rules.length > 0 && (
              <table className="sp-table">
                <thead><tr><th>When the text contains</th><th>File under</th><th></th></tr></thead>
                <tbody>
                  {review.rules.map(r => (
                    <tr key={r.id}><td>{r.pattern}</td><td>{r.category}</td><td className="num"><button type="button" className="sp-btn sm danger" onClick={() => act(() => spendingApi.deleteRule(r.id))} disabled={busy}>Delete</button></td></tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        )}
      </>
    );
  };

  const importFiles = async (files: FileList | File[]) => {
    const list = Array.from(files);
    if (list.length === 0) return;
    setBusy(true);
    setError(null);
    try {
      const result = await spendingApi.importFiles(list);
      setImportResult(result);
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Import failed');
    } finally {
      setBusy(false);
    }
  };

  const renderImport = () => {
    const allMonths = Array.from(new Set(accounts.flatMap(a => Object.keys(a.months)))).sort();
    const covMonths = allMonths.length > 0 ? monthRange(allMonths[0], allMonths[allMonths.length - 1]).slice(-24) : [];
    return (
      <>
        <div
          className={`sp-drop ${dragOver ? 'over' : ''}`}
          onDragOver={e => { e.preventDefault(); setDragOver(true); }}
          onDragLeave={() => setDragOver(false)}
          onDrop={e => { e.preventDefault(); setDragOver(false); importFiles(e.dataTransfer.files); }}
        >
          <b>Drop the downloaded files here</b>
          <div style={{ marginTop: 4, fontSize: 13 }}>Citi CHK_*.csv and the card's "Year to date" file · Chase *_Activity_*.csv · Bank of America stmt*.txt and the card's monthly files · Amazon's "Your Orders" export as a zip or folder</div>
          <button type="button" className="sp-btn p" onClick={() => fileRef.current?.click()} disabled={busy}>{busy ? 'Importing…' : 'Choose files'}</button>
          <button type="button" className="sp-btn" onClick={() => folderRef.current?.click()} disabled={busy}>Choose a folder</button>
          <input ref={fileRef} type="file" multiple accept=".csv,.txt,.zip,.CSV,.TXT,.ZIP" style={{ display: 'none' }} onChange={e => { if (e.target.files) importFiles(e.target.files); e.target.value = ''; }} />
          <input ref={folderRef} type="file" multiple style={{ display: 'none' }} onChange={e => { if (e.target.files) importFiles(e.target.files); e.target.value = ''; }} />
          <p className="sp-note">Files already loaded are recognised and skipped line by line, so re-downloading a year-to-date file only adds what is new. Nothing in these files is sent anywhere; they stay in the planner's own database.</p>
        </div>
        {importResult && (
          <div className="sp-card" style={{ marginTop: 16 }}>
            <h3>Last import<small>{importResult.files.length} files · {importResult.rowsRead} lines read · {importResult.rowsNew} new</small></h3>
            <div className="sp-scroll">
              <table className="sp-table">
                <thead><tr><th>File</th><th>Recognised as</th><th>Account</th><th className="num">Lines</th><th className="num">New</th></tr></thead>
                <tbody>
                  {importResult.files.map((f, i) => (
                    <tr key={i}><td>{f.file.split('/').pop()}</td><td>{f.format}{f.warning ? <span className="sp-tag q" style={{ marginLeft: 6 }}>{f.warning}</span> : null}</td><td>{f.account || '—'}</td><td className="num">{f.rowsRead}</td><td className="num">{f.rowsNew}</td></tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        )}
        <div className="sp-card sp-accounts" style={{ marginTop: 16 }}>
          <h3>Accounts<small>names, holders and last four digits can be edited; the last four lets Amazon orders be tied to a card</small></h3>
          {accounts.length === 0 && <div className="sp-empty">No accounts yet.</div>}
          {accounts.length > 0 && (
            <div className="sp-scroll">
              <table className="sp-table">
                <thead><tr><th>Name</th><th>Kind</th><th>Holder</th><th>Last four</th><th className="num">Lines</th><th>Covers</th></tr></thead>
                <tbody>
                  {accounts.map(a => <AccountRow key={a.id} account={a} busy={busy} onSave={(label, holder, last4) => act(() => spendingApi.updateAccount(a.id, { label, holder, last4 }))} />)}
                </tbody>
              </table>
            </div>
          )}
        </div>
        {covMonths.length > 0 && (
          <div className="sp-card" style={{ marginTop: 16 }}>
            <h3>Coverage by month<small>a pale cell has fewer than three lines; a grey one has none, so a statement may be missing</small></h3>
            <div className="sp-cov">
              {accounts.map(a => (
                <React.Fragment key={a.id}>
                  <span>{a.label}</span>
                  <div className="months">{covMonths.map(m => { const n = a.months[m] || 0; return <div key={m} className={`m ${n >= 3 ? 'has' : n > 0 ? 'thin' : ''}`} title={`${monthLabel(m)}: ${n} lines`} />; })}</div>
                </React.Fragment>
              ))}
              <span></span>
              <div className="axis">{covMonths.map(m => <span key={m}>{m.endsWith('-01') || m === covMonths[0] ? monthLabel(m) : monthLabel(m, false).slice(0, 1)}</span>)}</div>
            </div>
            {data && data.stats.storeCardOrders > 0 && (
              <p className="sp-note">Amazon store card: {money(data.stats.storeCardOrders)} of orders and {money(data.stats.storeCardRefunds)} of refunds in the export, against {money(data.stats.storeCardPayments)} of bill payments seen in checking. The orders are what is counted; the payments are left out.</p>
            )}
          </div>
        )}
        {imports.length > 0 && (
          <div className="sp-card" style={{ marginTop: 16 }}>
            <h3>Import history<small>newest first</small></h3>
            <div className="sp-scroll">
              <table className="sp-table">
                <thead><tr><th>When</th><th>File</th><th>Recognised as</th><th className="num">Lines</th><th className="num">New</th></tr></thead>
                <tbody>
                  {imports.slice(0, 30).map(r => (
                    <tr key={r.id}><td style={{ whiteSpace: 'nowrap' }}>{r.importedAt.slice(0, 16).replace('T', ' ')}</td><td>{r.fileName.split('/').pop()}</td><td>{r.format.toLowerCase().replace(/_/g, ' ')}</td><td className="num">{r.rowsRead}</td><td className="num">{r.rowsNew}</td></tr>
                  ))}
                </tbody>
              </table>
            </div>
            <p className="sp-note">
              <button type="button" className="sp-btn sm danger" disabled={busy} onClick={() => { if (window.confirm('Remove every imported line, account, match and rule? The files on disk are untouched and can be imported again.')) act(() => spendingApi.reset()); }}>Remove all imported data</button>
            </p>
          </div>
        )}
      </>
    );
  };

  return (
    <div className="tab-content spending">
      <h2>Spending</h2>
      <p className="tab-description">What the household actually spends, from downloaded bank, card and Amazon files. Transfers, card payments and refunds are recognised so nothing is counted twice.</p>
      <nav className="sp-subnav" aria-label="Spending views">
        <button type="button" className={view === 'overview' ? 'on' : ''} onClick={() => setView('overview')}>Overview</button>
        <button type="button" className={view === 'annual' ? 'on' : ''} onClick={() => setView('annual')}>By year</button>
        <button type="button" className={view === 'explore' ? 'on' : ''} onClick={() => setView('explore')}>Explore</button>
        <button type="button" className={view === 'lines' ? 'on' : ''} onClick={() => setView('lines')}>All lines</button>
        <button type="button" className={view === 'review' ? 'on' : ''} onClick={() => setView('review')}>Review{reviewCount > 0 && <span className="sp-badge">{reviewCount}</span>}</button>
        <button type="button" className={view === 'import' ? 'on' : ''} onClick={() => setView('import')}>Import</button>
      </nav>
      {error && <div className="sp-error" role="alert">{error}</div>}
      {loading && <div className="sp-empty">Loading…</div>}
      {!loading && view === 'overview' && renderOverview()}
      {!loading && view === 'annual' && renderAnnual()}
      {!loading && view === 'explore' && renderExplore()}
      {!loading && view === 'lines' && renderLines()}
      {!loading && view === 'review' && renderReview()}
      {!loading && view === 'import' && renderImport()}
    </div>
  );
};

const AccountRow: React.FC<{ account: SpendingAccount; busy: boolean; onSave: (label: string, holder: string | null, last4: string | null) => void }> = ({ account, busy, onSave }) => {
  const [label, setLabel] = useState(account.label);
  const [holder, setHolder] = useState(account.holder || '');
  const [last4, setLast4] = useState(account.last4 || '');
  useEffect(() => {
    setLabel(account.label);
    setHolder(account.holder || '');
    setLast4(account.last4 || '');
  }, [account]);
  const dirty = label !== account.label || holder !== (account.holder || '') || last4 !== (account.last4 || '');
  const save = () => { if (dirty) onSave(label.trim() || account.label, holder.trim() || null, last4.trim() || null); };
  return (
    <tr>
      <td><input type="text" value={label} onChange={e => setLabel(e.target.value)} onBlur={save} aria-label="Account name" /></td>
      <td>{account.kind.toLowerCase()}</td>
      <td><input type="text" value={holder} onChange={e => setHolder(e.target.value)} onBlur={save} placeholder="whose" aria-label="Holder" style={{ maxWidth: 120 }} /></td>
      <td><input type="text" value={last4} onChange={e => setLast4(e.target.value.replace(/\D/g, '').slice(0, 4))} onBlur={save} placeholder="0000" aria-label="Last four digits" style={{ maxWidth: 70 }} disabled={busy} /></td>
      <td className="num">{account.lines}</td>
      <td style={{ whiteSpace: 'nowrap' }}>{account.firstDate && account.lastDate ? `${account.firstDate} to ${account.lastDate}` : '—'}</td>
    </tr>
  );
};

export default SpendingTab;
