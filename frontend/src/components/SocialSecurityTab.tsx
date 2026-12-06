import React, { useEffect, useMemo, useRef, useState } from 'react';
import { usePlan } from '../context/PlanContext';
import { planApi } from '../services/api';
import { Person, SocialSecurityReport, SsClaimScenario, SsPersonBenefit } from '../types';
import { CLAIM_AGES, fullRetirementAgeLabel } from '../lib/socialSecurity';
import './Tab.css';
import './SocialSecurityTab.css';

const money = (v: number) => `$${Math.round(v).toLocaleString()}`;
const cents = (v: number) => `$${v.toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
const short = (v: number) => {
  const a = Math.abs(v);
  if (a >= 1e6) return `$${(v / 1e6).toFixed(a >= 1e7 ? 1 : 2)}M`;
  if (a >= 1e3) return `$${Math.round(v / 1e3)}k`;
  return `$${Math.round(v)}`;
};
const signed = (v: number) => (Math.round(v) === 0 ? '±$0' : `${v > 0 ? '+' : '−'}${short(Math.abs(v))}`);

type Metric = 'netWorth' | 'benefits';

/** One person's record: upload, the figures, and the worked computation. */
const PersonRecord: React.FC<{
  person: Person;
  benefit: SsPersonBenefit | undefined;
  report: SocialSecurityReport | null;
  onRecord: (earnings: Person['earnings']) => void;
}> = ({ person, benefit, report, onRecord }) => {
  const fileRef = useRef<HTMLInputElement>(null);
  const [pasting, setPasting] = useState(false);
  const [text, setText] = useState('');
  const [error, setError] = useState<string | null>(null);
  const record = person.earnings ?? [];
  const c = benefit?.computation ?? null;

  const load = async (raw: string) => {
    setError(null);
    try {
      const years = await planApi.parseEarnings(raw);
      onRecord(years);
      setPasting(false);
      setText('');
    } catch (e: any) {
      setError(e?.response?.data?.error ?? 'Could not read that record.');
    }
  };

  const onFile = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const f = e.target.files?.[0];
    e.target.value = '';
    if (f) load(await f.text());
  };

  const first = record.length ? Math.min(...record.map(r => r.year)) : 0;
  const last = record.length ? Math.max(...record.map(r => r.year)) : 0;

  return (
    <section className="ss-person">
      <header className="ss-person-head">
        <h3>{person.name}</h3>
        <span className="muted">
          Born {person.yearOfBirth} · full retirement age {fullRetirementAgeLabel(person.yearOfBirth)}
        </span>
      </header>

      <div className="ss-record-row">
        {record.length > 0 ? (
          <span>
            Earnings record: <strong>{record.length} years</strong>, {first} to {last}
          </span>
        ) : (
          <span className="muted">
            No earnings record. {person.socialSecurityFraMonthly
              ? `Using the statement figure, ${money(person.socialSecurityFraMonthly)}/mo.`
              : 'No benefit of their own; a spousal benefit applies if the other person has one.'}
          </span>
        )}
        <div className="ss-record-actions">
          <button type="button" onClick={() => fileRef.current?.click()}>
            {record.length ? 'Replace record' : 'Upload record'}
          </button>
          <button type="button" onClick={() => setPasting(p => !p)}>Paste</button>
          {record.length > 0 && (
            <button type="button" className="danger-outline" onClick={() => onRecord([])}>Remove</button>
          )}
          <input ref={fileRef} type="file" accept=".txt,.csv,.tsv,text/plain" hidden onChange={onFile}
                 aria-label={`Upload ${person.name}'s earnings record`} />
        </div>
      </div>

      {pasting && (
        <div className="ss-paste">
          <textarea
            rows={6}
            value={text}
            onChange={e => setText(e.target.value)}
            placeholder={'Copy the table from my Social Security → Earnings Record:\n2025\t$100,000\t$120,000\n2024\t$95,000\t$110,000'}
            aria-label={`Paste ${person.name}'s earnings record`}
          />
          <div className="form-actions">
            <button type="button" onClick={() => load(text)} disabled={!text.trim()}>Use this record</button>
            <button type="button" onClick={() => setPasting(false)}>Cancel</button>
          </div>
        </div>
      )}
      {error && <p className="error-message">{error}</p>}

      {benefit && benefit.fraMonthly > 0 && (
        <>
          <dl className="ss-figures">
            <div>
              <dt>Benefit at full retirement age</dt>
              <dd>{money(benefit.fraMonthly)}<span className="muted">/mo</span></dd>
              <span className="form-hint">{benefit.fromRecord ? 'From the earnings record and the plan' : 'Statement figure (Persons tab)'}</span>
            </div>
            {benefit.fromRecord && benefit.recordOnlyPia != null && c && c.plannedFirstYear > 0 && (
              <div>
                <dt>If no more wages after {c.recordLastYear}</dt>
                <dd>{money(benefit.recordOnlyPia)}<span className="muted">/mo</span></dd>
                <span className="form-hint">
                  Working {c.plannedFirstYear} to {c.plannedLastYear} adds {money(benefit.fraMonthly - benefit.recordOnlyPia)}
                </span>
              </div>
            )}
            {benefit.fromRecord && benefit.statementMonthly > 0 && (
              <div>
                <dt>Statement figure, not used</dt>
                <dd>{money(benefit.statementMonthly)}<span className="muted">/mo</span></dd>
                <span className="form-hint">SSA assumes work until claiming</span>
              </div>
            )}
          </dl>

          <div className="table-container">
          <table className="ss-ages" aria-label={`${person.name}'s monthly benefit by claiming age`}>
            <thead>
              <tr>
                <th scope="row">Claim at</th>
                {CLAIM_AGES.map(a => (
                  <th key={a} className={a === benefit.claimAge ? 'ss-current' : undefined}>{a}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              <tr>
                <th scope="row">Per month</th>
                {benefit.monthlyByClaimAge.map((m, i) => (
                  <td key={i} className={CLAIM_AGES[i] === benefit.claimAge ? 'ss-current' : undefined}>{money(m)}</td>
                ))}
              </tr>
              <tr>
                <th scope="row">Starts</th>
                {CLAIM_AGES.map(a => (
                  <td key={a} className={a === benefit.claimAge ? 'ss-current muted' : 'muted'}>{person.yearOfBirth + a}</td>
                ))}
              </tr>
            </tbody>
          </table>
          </div>
          <p className="form-hint">
            Own benefit in today's dollars; the projection adds the COLA rate each year from now. The highlighted
            column is the claiming age on the Persons tab.
          </p>
        </>
      )}

      {c && report && <Computation c={c} report={report} />}
    </section>
  );
};

/** The worked steps for one person, with every year of the record. */
const Computation: React.FC<{ c: NonNullable<SsPersonBenefit['computation']>; report: SocialSecurityReport }> = ({ c, report }) => {
  const zeros = Math.max(0, 35 - c.countedYears);
  return (
    <details className="ss-how">
      <summary>How this is calculated</summary>
      <ol className="ss-steps">
        <li>
          <strong>Index each year's earnings to today's wage level.</strong> Each year's taxed Social Security
          earnings are multiplied by the national average wage index for {c.indexYear} ({cents(c.indexAwi)})
          divided by that year's index, so a 2001 dollar counts like a {c.indexYear} dollar. Earnings in {c.indexYear}
          {' '}and later count at face value.
          {c.plannedFirstYear > 0 && (
            <> Years {c.plannedFirstYear} to {c.plannedLastYear} come from this person's Income rows on the Entries
            tab, each capped at the taxable maximum of {money(report.latestTaxableMax)}.</>
          )}
        </li>
        <li>
          <strong>Keep the 35 highest years.</strong> {c.countedYears} years count
          {zeros > 0 ? ` and ${zeros} zero year${zeros > 1 ? 's' : ''} fill the rest` : ''}; their indexed total
          is {money(c.indexedTotal)}.
        </li>
        <li>
          <strong>Average indexed monthly earnings (AIME).</strong> {money(c.indexedTotal)} ÷ 420 months
          = <strong>{money(c.aime)}</strong>, rounded down to the dollar.
        </li>
        <li>
          <strong>Apply the benefit formula.</strong> 90% of the first {money(c.bendPoint1)}, 32% of the AIME
          between {money(c.bendPoint1)} and {money(c.bendPoint2)}, and 15% above:
          <table className="ss-formula">
            <tbody>
              <tr><td>90% × {money(Math.min(c.aime, c.bendPoint1))}</td><td className="num">{cents(c.tier1)}</td></tr>
              <tr><td>32% × {money(Math.max(0, Math.min(c.aime, c.bendPoint2) - c.bendPoint1))}</td><td className="num">{cents(c.tier2)}</td></tr>
              <tr><td>15% × {money(Math.max(0, c.aime - c.bendPoint2))}</td><td className="num">{cents(c.tier3)}</td></tr>
              <tr className="ss-total"><td>Benefit at full retirement age, rounded down to the dime</td><td className="num">{cents(c.pia)}</td></tr>
            </tbody>
          </table>
        </li>
        <li>
          <strong>Adjust for the claiming age.</strong> Claiming before full retirement age takes off 5/9 of 1% a month for
          the first 36 months and 5/12 of 1% after that. Each month of delay past full retirement age, up to 70, adds 2/3 of 1%.
        </li>
      </ol>
      <p className="form-hint">
        {c.todaysWageLevel
          ? `Today's wage level means the ${report.latestAwiYear} index and the bend points set from it. Future wage growth is left out, as SSA's own statement does, so the figure is in today's dollars.`
          : `This person is past 60, so earnings are indexed to ${c.indexYear} as SSA does; cost-of-living raises since eligibility are not added. The SSA statement figure is more exact.`}
      </p>
      <div className="table-container">
        <table className="data-table ss-years">
          <thead>
            <tr>
              <th>Year</th>
              <th className="num">Earnings</th>
              <th className="num">Index factor</th>
              <th className="num">Indexed</th>
              <th>Counted</th>
            </tr>
          </thead>
          <tbody>
            {c.years.slice().reverse().map(y => (
              <tr key={y.year} className={y.counted ? undefined : 'ss-dropped'}>
                <td data-label="Year">{y.year}{y.source === 'PLAN' && <span className="tag">plan</span>}</td>
                <td data-label="Earnings" className="num">{money(y.earnings)}</td>
                <td data-label="Index factor" className="num">{y.indexFactor.toFixed(4)}</td>
                <td data-label="Indexed" className="num">{money(y.indexed)}</td>
                <td data-label="Counted">{y.counted ? 'Top 35' : <span className="muted">Not counted</span>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </details>
  );
};

/** Every combination of claiming ages, coloured by how the plan ends. */
const ClaimGrid: React.FC<{
  report: SocialSecurityReport;
  onApply: (ages: number[]) => void;
}> = ({ report, onApply }) => {
  const [metric, setMetric] = useState<Metric>('netWorth');
  const [picked, setPicked] = useState<number[] | null>(null);
  const two = report.persons.length >= 2;
  const value = (s: SsClaimScenario) => (metric === 'netWorth' ? s.endNetWorthToday : s.lifetimeBenefitsToday);
  const current = report.scenarios.find(s => s.current);
  const best = report.scenarios.reduce<SsClaimScenario | null>((b, s) => (!b || value(s) > value(b) ? s : b), null);
  const vals = report.scenarios.map(value);
  const lo = Math.min(...vals);
  const hi = Math.max(...vals);
  const find = (a: number, b?: number) =>
    report.scenarios.find(s => s.claimAges[0] === a && (b === undefined || s.claimAges[1] === b));
  const shade = (v: number) => (hi > lo ? (v - lo) / (hi - lo) : 1);
  const [p0, p1] = report.persons;
  const sameAges = (x: number[] | null, y: number[] | undefined) => !!x && !!y && x.join() === y.join();

  const cell = (s: SsClaimScenario | undefined, key: React.Key) => {
    if (!s) return <td key={key} />;
    const v = value(s);
    const d = current ? v - value(current) : 0;
    const t = shade(v);
    const label = `${s.claimAges.map((a, i) => `${report.persons[i].name} ${a}`).join(', ')}: `
      + `${money(v)} (${signed(d)} vs. current)`;
    return (
      <td key={key} className="ss-cell-td">
        <button
          type="button"
          className={`ss-cell${s.current ? ' is-current' : ''}${s === best ? ' is-best' : ''}${sameAges(picked, s.claimAges) ? ' is-picked' : ''}`}
          style={{ '--t': t.toFixed(3) } as React.CSSProperties}
          title={label}
          aria-label={label}
          onClick={() => setPicked(s.claimAges)}
        >
          {s.current ? 'now' : signed(d)}
        </button>
      </td>
    );
  };

  const metricLabel = metric === 'netWorth' ? `Net worth in ${report.endYear}` : 'Benefits received to ' + report.endYear;

  return (
    <section className="ss-grid-section">
      <h3>When to claim</h3>
      <p className="tab-description">
        The whole projection is run once for each {two ? 'pair of claiming ages' : 'claiming age'}, so taxes,
        withdrawals and investment growth are all counted, not only the benefit checks. Figures are in today's dollars
        (deflated at {report.deflateRatePct}% a year). Each cell shows the difference from the current choice; hover for the total.
      </p>
      <div className="ss-grid-controls" role="radiogroup" aria-label="Compare by">
        <label className="checkbox-label">
          <input type="radio" checked={metric === 'netWorth'} onChange={() => setMetric('netWorth')} />
          Net worth at the end of the plan
        </label>
        <label className="checkbox-label">
          <input type="radio" checked={metric === 'benefits'} onChange={() => setMetric('benefits')} />
          Total benefits received
        </label>
      </div>

      <div className="table-container">
        <table className="ss-grid" aria-label={`${metricLabel} by claiming age`}>
          <thead>
            {two && (
              <tr>
                <th />
                <th colSpan={CLAIM_AGES.length} className="ss-axis">{p1.name} claims at</th>
              </tr>
            )}
            <tr>
              <th className="ss-axis">{two ? `${p0.name} claims at` : ''}</th>
              {two ? CLAIM_AGES.map(a => <th key={a}>{a}</th>) : CLAIM_AGES.map(a => <th key={a}>{a}</th>)}
            </tr>
          </thead>
          <tbody>
            {two
              ? CLAIM_AGES.map(a => (
                <tr key={a}>
                  <th scope="row">{a}</th>
                  {CLAIM_AGES.map(b => cell(find(a, b), b))}
                </tr>
              ))
              : (
                <tr>
                  <th scope="row">{p0.name}</th>
                  {CLAIM_AGES.map(a => cell(find(a), a))}
                </tr>
              )}
          </tbody>
        </table>
      </div>

      <div className="ss-grid-legend">
        <span className="ss-ramp" aria-hidden="true" />
        <span className="muted">{short(lo)} to {short(hi)}, {metricLabel.toLowerCase()}</span>
        <span className="ss-key is-best" aria-hidden="true" /> <span className="muted">highest</span>
        <span className="ss-key is-current" aria-hidden="true" /> <span className="muted">current choice</span>
      </div>

      {best && current && (
        <p className="ss-reading">
          Highest: {best.claimAges.map((a, i) => `${report.persons[i].name} at ${a}`).join(', ')}, {money(value(best))},
          {' '}{signed(value(best) - value(current))} against the current choice
          ({current.claimAges.map((a, i) => `${report.persons[i].name} at ${a}`).join(', ')}).
          {metric === 'benefits' && ' Total benefits assume both live to the end of the plan; at shorter lifespans earlier claiming does better.'}
        </p>
      )}

      {picked && !sameAges(picked, current?.claimAges) && (
        <div className="form-actions">
          <button type="button" onClick={() => { onApply(picked); setPicked(null); }}>
            Use {picked.map((a, i) => `${report.persons[i].name} at ${a}`).join(', ')}
          </button>
          <button type="button" onClick={() => setPicked(null)}>Cancel</button>
        </div>
      )}
    </section>
  );
};

const SocialSecurityTab: React.FC = () => {
  const { persons, entries, rates, statesByYear, updatePerson } = usePlan();
  const [report, setReport] = useState<SocialSecurityReport | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const planKey = useMemo(() => JSON.stringify({ persons, entries, rates, statesByYear }), [persons, entries, rates, statesByYear]);

  useEffect(() => {
    if (persons.length === 0) return;
    let live = true;
    const t = window.setTimeout(async () => {
      setLoading(true);
      try {
        const r = await planApi.socialSecurity({ persons, entries, rates, statesByYear });
        if (live) { setReport(r); setError(null); }
      } catch {
        if (live) setError('Could not compute Social Security for this plan.');
      } finally {
        if (live) setLoading(false);
      }
    }, 300);
    return () => { live = false; window.clearTimeout(t); };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [planKey]);

  const apply = (ages: number[]) => ages.forEach((age, i) => updatePerson(i, { ...persons[i], socialSecurityClaimAge: age }));

  return (
    <div className="tab-content ss-tab">
      <h2>Social Security</h2>
      <p className="tab-description">
        Load each person's earnings record from my Social Security (ssa.gov/myaccount → Earnings Record; copy the table
        into a text file or paste it here). The benefit is then worked out the way SSA does, from the record plus the wages
        the plan expects, and replaces the statement figure on the Persons tab. Changing when wages end on the Entries tab
        changes the benefit.
      </p>
      {persons.length === 0 && <p className="empty-message">Add persons first.</p>}
      {error && <p className="error-message">{error}</p>}

      {persons.map((p, i) => (
        <PersonRecord
          key={p.name}
          person={p}
          benefit={report?.persons.find(b => b.name === p.name)}
          report={report}
          onRecord={earnings => updatePerson(i, { ...p, earnings })}
        />
      ))}

      {report && report.scenarios.length > 0 && <ClaimGrid report={report} onApply={apply} />}
      {loading && !report && <p className="loading">Running the projection for each claiming age…</p>}
    </div>
  );
};

export default SocialSecurityTab;
