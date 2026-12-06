import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { usePlan } from '../context/PlanContext';
import { planApi } from '../services/api';
import { FinancialPlan, LifeForecast, LifeForecastYear, LifePolicy, LifePolicyKind, LifeSummary, LIFE_POLICY_KINDS } from '../types';
import { insuredNames } from './ResultsTab';
import './Tab.css';
import './LifeInsuranceTab.css';

const SAVE_DEBOUNCE_MS = 500;

const money = (v: number): string => {
  const a = Math.abs(v);
  const sign = v < 0 ? '-' : '';
  if (a >= 1_000_000) return `${sign}$${(a / 1_000_000).toFixed(2)}M`;
  if (a >= 1_000) return `${sign}$${Math.round(a / 1000).toLocaleString()}k`;
  return `${sign}$${Math.round(a).toLocaleString()}`;
};

const thousands = (v: number) => {
  const k = Math.round(v / 1000);
  return k === 0 ? '0' : k.toLocaleString();
};

const kindLabel = (k: LifePolicyKind) => LIFE_POLICY_KINDS.find(x => x.value === k)?.label ?? k;

const activeForecast = (p: LifePolicy): LifeForecast | undefined =>
  p.forecasts.find(f => f.active && f.years.length > 0) ?? p.forecasts.find(f => f.years.length > 0);

const coverText = (p: LifePolicy): string => {
  if (p.kind === 'WHOLE') {
    const f = activeForecast(p);
    if (!f) return 'no illustration yet';
    const first = f.years[0];
    const last = f.years[f.years.length - 1];
    return `${money(first.deathBenefit)} in ${first.year}, ${money(last.deathBenefit)} in ${last.year}`;
  }
  return money(p.faceAmount);
};

const yearsText = (p: LifePolicy): string => {
  if (p.kind === 'GROUP') return 'years with wages';
  if (p.kind === 'WHOLE') {
    const f = activeForecast(p);
    return f ? `${f.years[0].year} to ${f.years[f.years.length - 1].year}` : '';
  }
  const from = p.startYear > 0 ? `from ${p.startYear} ` : '';
  return p.endYear > 0 ? `${from}through ${p.endYear}` : `${from}no end year`;
};

interface PolicyForm {
  personName: string;
  name: string;
  kind: LifePolicyKind;
  faceAmount: number;
  startYear: number;
  endYear: number;
  source: string;
}

const emptyForm = (person: string): PolicyForm => ({
  personName: person, name: '', kind: 'TERM', faceAmount: 1_000_000, startYear: 0, endYear: 0, source: '',
});

const LifeInsuranceTab: React.FC = () => {
  const { persons, entries, rates, statesByYear } = usePlan();
  const [policies, setPolicies] = useState<LifePolicy[]>([]);
  const [loaded, setLoaded] = useState(false);
  const [saveState, setSaveState] = useState<'idle' | 'saving' | 'saved' | 'error'>('idle');
  const [error, setError] = useState<string | null>(null);
  const [editingId, setEditingId] = useState<number | null>(null);
  const [form, setForm] = useState<PolicyForm>(emptyForm(persons[0]?.name ?? ''));
  const [selectedId, setSelectedId] = useState<number | null>(null);
  const [selectedForecastId, setSelectedForecastId] = useState<number | null>(null);
  const [pasteText, setPasteText] = useState('');
  const [pasteName, setPasteName] = useState('');
  const [pasteNote, setPasteNote] = useState('');
  const [parsed, setParsed] = useState<LifeForecastYear[] | null>(null);
  const [parsing, setParsing] = useState(false);
  const [summary, setSummary] = useState<LifeSummary | null>(null);
  const [summaryLoading, setSummaryLoading] = useState(false);
  const skipSaveRef = useRef(true);
  const saveTimer = useRef<number | null>(null);

  const planData: FinancialPlan = useMemo(() => ({ persons, entries, rates, statesByYear }), [persons, entries, rates, statesByYear]);

  // Aggregator rows a whole-life policy can stand in for.
  const linkable = useMemo(() => entries
    .filter(e => e.itemType === 'LIFE_INSURANCE_CASH' && e.source)
    .map(e => ({ source: e.source as string, label: `${e.personName}: ${e.description}` })), [entries]);

  useEffect(() => {
    planApi.getLifePolicies()
      .then(list => { skipSaveRef.current = true; setPolicies(list); setLoaded(true); })
      .catch(err => { setError(err?.message || 'Could not load the policies'); setLoaded(true); });
  }, []);

  // Save the list half a second after the last change, as the other tabs do.
  useEffect(() => {
    if (!loaded) return;
    if (skipSaveRef.current) { skipSaveRef.current = false; return; }
    if (saveTimer.current) window.clearTimeout(saveTimer.current);
    setSaveState('saving');
    saveTimer.current = window.setTimeout(async () => {
      saveTimer.current = null;
      try {
        const stored = await planApi.saveLifePolicies(policies);
        skipSaveRef.current = true;
        setPolicies(stored);
        setSaveState('saved');
        setSummary(null);
      } catch (err: any) {
        setSaveState('error');
        setError(err?.message || 'Could not save the policies');
      }
    }, SAVE_DEBOUNCE_MS);
  }, [policies, loaded]);

  const selected = policies.find(p => p.id === selectedId) ?? null;
  const selectedForecast = selected?.forecasts.find(f => f.id === selectedForecastId)
    ?? (selected ? activeForecast(selected) ?? selected.forecasts[0] : undefined) ?? null;

  const update = (fn: (list: LifePolicy[]) => LifePolicy[]) => setPolicies(prev => fn(prev));

  const submitPolicy = (e: React.FormEvent) => {
    e.preventDefault();
    if (!form.personName || !form.name.trim()) return;
    const base = {
      personName: form.personName,
      name: form.name.trim(),
      kind: form.kind,
      faceAmount: form.kind === 'WHOLE' ? 0 : form.faceAmount,
      startYear: form.kind === 'GROUP' ? 0 : form.startYear,
      endYear: form.kind === 'GROUP' ? 0 : form.endYear,
      source: form.kind === 'WHOLE' && form.source ? form.source : null,
    };
    if (editingId !== null) {
      update(list => list.map(p => (p.id === editingId ? { ...p, ...base } : p)));
    } else {
      const id = -Date.now();
      update(list => [...list, { id, ...base, forecasts: [] }]);
      if (form.kind === 'WHOLE') setSelectedId(id);
    }
    setEditingId(null);
    setForm(emptyForm(persons[0]?.name ?? ''));
  };

  const startEdit = (p: LifePolicy) => {
    setEditingId(p.id);
    setForm({ personName: p.personName, name: p.name, kind: p.kind, faceAmount: p.faceAmount,
      startYear: p.startYear, endYear: p.endYear, source: p.source ?? '' });
  };

  const removePolicy = (id: number) => {
    update(list => list.filter(p => p.id !== id));
    if (selectedId === id) setSelectedId(null);
    if (editingId === id) { setEditingId(null); setForm(emptyForm(persons[0]?.name ?? '')); }
  };

  const updateForecasts = (policyId: number, fn: (fs: LifeForecast[]) => LifeForecast[]) =>
    update(list => list.map(p => (p.id === policyId ? { ...p, forecasts: fn(p.forecasts) } : p)));

  const setActive = (policyId: number, forecastId: number) =>
    updateForecasts(policyId, fs => fs.map(f => ({ ...f, active: f.id === forecastId })));

  const duplicateForecast = (policyId: number, f: LifeForecast) => {
    const id = -Date.now();
    updateForecasts(policyId, fs => [...fs, { ...f, id, name: `${f.name} (copy)`, active: false, years: f.years.map(y => ({ ...y })) }]);
    setSelectedForecastId(id);
  };

  const removeForecast = (policyId: number, forecastId: number) => {
    updateForecasts(policyId, fs => fs.filter(f => f.id !== forecastId));
    if (selectedForecastId === forecastId) setSelectedForecastId(null);
  };

  const editYear = (policyId: number, forecastId: number, index: number, patch: Partial<LifeForecastYear>) =>
    updateForecasts(policyId, fs => fs.map(f => f.id !== forecastId ? f
      : { ...f, years: f.years.map((y, i) => (i === index ? { ...y, ...patch } : y)) }));

  const addYear = (policyId: number, f: LifeForecast) => {
    const last = f.years[f.years.length - 1];
    const next: LifeForecastYear = last
      ? { year: last.year + 1, cashValue: last.cashValue, deathBenefit: last.deathBenefit }
      : { year: new Date().getFullYear(), cashValue: 0, deathBenefit: 0 };
    updateForecasts(policyId, fs => fs.map(x => (x.id === f.id ? { ...x, years: [...x.years, next] } : x)));
  };

  const removeYear = (policyId: number, forecastId: number, index: number) =>
    updateForecasts(policyId, fs => fs.map(f => f.id !== forecastId ? f : { ...f, years: f.years.filter((_, i) => i !== index) }));

  const parsePaste = async () => {
    setParsing(true);
    setError(null);
    try {
      setParsed(await planApi.parseIllustration(pasteText));
    } catch (err: any) {
      setError(err?.message || 'Could not read the pasted text');
    } finally {
      setParsing(false);
    }
  };

  const addParsed = () => {
    if (!selected || !parsed || parsed.length === 0) return;
    const id = -Date.now();
    const makeActive = selected.forecasts.every(f => !f.active);
    updateForecasts(selected.id, fs => [...fs, {
      id, name: pasteName.trim() || `Illustration ${new Date().toISOString().slice(0, 10)}`,
      note: pasteNote.trim() || null, active: makeActive, years: parsed,
    }]);
    setSelectedForecastId(id);
    setParsed(null);
    setPasteText('');
    setPasteName('');
    setPasteNote('');
  };

  const compute = useCallback(async () => {
    setSummaryLoading(true);
    setError(null);
    try {
      setSummary(await planApi.lifeSummary(planData));
    } catch (err: any) {
      setError(err?.message || 'Could not run the projection');
    } finally {
      setSummaryLoading(false);
    }
  }, [planData]);

  const names = summary ? insuredNames(summary.years) : [];
  const isWhole = form.kind === 'WHOLE';

  return (
    <div className="tab-content life-tab">
      <h2>Life Insurance</h2>
      <p className="tab-description">
        Policies on each person's life and what they pay. A whole-life policy takes its cash value and death benefit
        by year from the insurer's illustration, which replaces the linked account's balance in the projection.
        Term and group cover carry a face amount and no cash value. None of the death benefits is counted in net
        worth; they feed the estate figures below and in the report.
        {saveState === 'saving' && <span className="muted"> Saving…</span>}
        {saveState === 'saved' && <span className="muted"> Saved.</span>}
      </p>

      {error && <div className="error-message">{error}</div>}

      <section className="life-section" aria-labelledby="life-policies">
        <h3 id="life-policies">Policies</h3>
        {policies.length === 0 && loaded && (
          <div className="empty-message">No policies yet. Add one below; a whole-life policy then takes an illustration.</div>
        )}
        {policies.length > 0 && (
          <div className="table-container">
            <table className="data-table life-policies">
              <thead>
                <tr>
                  <th>Person</th><th>Policy</th><th>Kind</th><th>Death benefit</th><th>Years</th><th>Forecast</th><th>Actions</th>
                </tr>
              </thead>
              <tbody>
                {policies.map(p => {
                  const f = p.kind === 'WHOLE' ? activeForecast(p) : undefined;
                  return (
                    <tr key={p.id} className={p.id === selectedId ? 'row-selected' : undefined}>
                      <td data-label="Person">{p.personName}</td>
                      <td data-label="Policy" className="cell-primary">{p.name}{p.source && <span className="source-badge" title={`Replaces the aggregator row ${p.source}`}>linked</span>}</td>
                      <td data-label="Kind">{kindLabel(p.kind)}</td>
                      <td data-label="Death benefit">{coverText(p)}</td>
                      <td data-label="Years">{yearsText(p)}</td>
                      <td data-label="Forecast">
                        {p.kind === 'WHOLE'
                          ? (f ? `${f.name}, ${f.years.length} years` : <span className="muted">none</span>)
                          : <span className="muted">not needed</span>}
                      </td>
                      <td className="row-actions-cell">
                        <div className="row-actions">
                          {p.kind === 'WHOLE' && (
                            <button type="button" onClick={() => { setSelectedId(p.id); setSelectedForecastId(null); }}>Forecasts</button>
                          )}
                          <button type="button" onClick={() => startEdit(p)}>Edit</button>
                          <button type="button" className="danger-outline" onClick={() => removePolicy(p.id)}>Delete</button>
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}

        <form onSubmit={submitPolicy} className={`form-grid${editingId !== null ? ' editing' : ''}`}>
          <div className="form-title">{editingId !== null ? 'Edit policy' : 'Add a policy'}</div>
          <div className="form-group">
            <label htmlFor="life-person">Insured person</label>
            <select id="life-person" value={form.personName} onChange={e => setForm({ ...form, personName: e.target.value })} required>
              <option value="">Select person</option>
              {persons.map(p => <option key={p.name} value={p.name}>{p.name}</option>)}
            </select>
          </div>
          <div className="form-group">
            <label htmlFor="life-name">Policy name</label>
            <input id="life-name" type="text" value={form.name} onChange={e => setForm({ ...form, name: e.target.value })} required />
          </div>
          <div className="form-group">
            <label htmlFor="life-kind">Kind</label>
            <select id="life-kind" value={form.kind} onChange={e => setForm({ ...form, kind: e.target.value as LifePolicyKind })}>
              {LIFE_POLICY_KINDS.map(k => <option key={k.value} value={k.value}>{k.label}</option>)}
            </select>
          </div>
          {!isWhole && (
            <div className="form-group">
              <label htmlFor="life-face">Death benefit</label>
              <input id="life-face" type="number" min={0} step={1000} value={form.faceAmount}
                     onChange={e => setForm({ ...form, faceAmount: parseFloat(e.target.value) || 0 })} required />
            </div>
          )}
          {form.kind === 'TERM' && (
            <>
              <div className="form-group">
                <label htmlFor="life-start">First year (0 = already in force)</label>
                <input id="life-start" type="number" value={form.startYear} onChange={e => setForm({ ...form, startYear: parseInt(e.target.value) || 0 })} />
              </div>
              <div className="form-group">
                <label htmlFor="life-end">Last year of cover</label>
                <input id="life-end" type="number" value={form.endYear} onChange={e => setForm({ ...form, endYear: parseInt(e.target.value) || 0 })} />
              </div>
            </>
          )}
          {form.kind === 'GROUP' && (
            <div className="form-group">
              <label>In force</label>
              <span className="form-hint">Any year this person's projected wages are above zero.</span>
            </div>
          )}
          {isWhole && (
            <div className="form-group">
              <label htmlFor="life-source">Replaces aggregator row</label>
              <select id="life-source" value={form.source} onChange={e => setForm({ ...form, source: e.target.value })}>
                <option value="">None</option>
                {linkable.map(l => <option key={l.source} value={l.source}>{l.label}</option>)}
              </select>
              <span className="form-hint">The illustration's cash value replaces this account's balance in every projected year.</span>
            </div>
          )}
          <div className="form-actions">
            <button type="submit">{editingId !== null ? 'Save policy' : 'Add policy'}</button>
            {editingId !== null && (
              <button type="button" onClick={() => { setEditingId(null); setForm(emptyForm(persons[0]?.name ?? '')); }}>Cancel</button>
            )}
          </div>
        </form>
      </section>

      {selected && selected.kind === 'WHOLE' && (
        <section className="life-section" aria-labelledby="life-forecasts">
          <h3 id="life-forecasts">Forecasts for {selected.name}</h3>
          <p className="tab-description">
            Each forecast is one illustration of the policy by calendar year: accumulated value as the cash value, and the
            death benefit. The active one feeds the projection. Paste the text of an inforce illustration (the current-scale
            columns are read, a policy year such as 2026-27 counts as 2026), or type a plain table of year, cash value,
            death benefit. Edit any cell in place.
          </p>

          {selected.forecasts.length > 0 && (
            <ul className="life-forecast-list">
              {selected.forecasts.map(f => (
                <li key={f.id} className={f.id === selectedForecast?.id ? 'selected' : undefined}>
                  <label className="life-active">
                    <input type="radio" name={`active-${selected.id}`} checked={f.active} onChange={() => setActive(selected.id, f.id)} />
                    active
                  </label>
                  <button type="button" className="link-button life-forecast-name" onClick={() => setSelectedForecastId(f.id)}>
                    {f.name}
                  </button>
                  <span className="muted">
                    {f.years.length > 0 ? `${f.years[0].year} to ${f.years[f.years.length - 1].year}, ${f.years.length} rows` : 'no rows'}
                    {f.note ? `, ${f.note}` : ''}
                  </span>
                  <span className="row-actions">
                    <button type="button" className="link-button" onClick={() => duplicateForecast(selected.id, f)}>Duplicate</button>
                    <button type="button" className="link-button danger" onClick={() => removeForecast(selected.id, f.id)}>Delete</button>
                  </span>
                </li>
              ))}
            </ul>
          )}

          <div className="life-paste">
            <div className="form-grid">
              <div className="form-title">New forecast from an illustration</div>
              <div className="form-group">
                <label htmlFor="life-paste-name">Name</label>
                <input id="life-paste-name" type="text" placeholder="Current scale, April 2026" value={pasteName} onChange={e => setPasteName(e.target.value)} />
              </div>
              <div className="form-group">
                <label htmlFor="life-paste-note">Note</label>
                <input id="life-paste-note" type="text" placeholder="5.75% dividend rate, paid up" value={pasteNote} onChange={e => setPasteNote(e.target.value)} />
              </div>
              <div className="form-group life-paste-text">
                <label htmlFor="life-paste-body">Illustration text</label>
                <textarea id="life-paste-body" rows={6} value={pasteText} onChange={e => { setPasteText(e.target.value); setParsed(null); }}
                          placeholder={'2026-27  40  9,000  9,000  1,200,000  200,000  1,200,000  8,000  —  210,000\nor\n2026  210000  1200000'} />
              </div>
              <div className="form-actions">
                <button type="button" onClick={parsePaste} disabled={parsing || !pasteText.trim()}>{parsing ? 'Reading…' : 'Read rows'}</button>
                {parsed && (
                  <>
                    <span className="muted">{parsed.length === 0 ? 'No rows found.' : `${parsed.length} rows, ${parsed[0].year} to ${parsed[parsed.length - 1].year}.`}</span>
                    <button type="button" onClick={addParsed} disabled={parsed.length === 0}>Add forecast</button>
                  </>
                )}
              </div>
            </div>
          </div>

          {selectedForecast && (
            <div className="life-grid-wrap">
              <h4>{selectedForecast.name}{selectedForecast.active ? ' (active)' : ''}</h4>
              <div className="table-container">
                <table className="data-table life-grid">
                  <thead>
                    <tr><th>Year</th><th>Cash value</th><th>Death benefit</th><th></th></tr>
                  </thead>
                  <tbody>
                    {selectedForecast.years.map((y, i) => (
                      <tr key={i}>
                        <td data-label="Year"><input type="number" aria-label="Year" value={y.year} onChange={e => editYear(selected.id, selectedForecast.id, i, { year: parseInt(e.target.value) || 0 })} /></td>
                        <td data-label="Cash value"><input type="number" aria-label="Cash value" step={1} value={y.cashValue} onChange={e => editYear(selected.id, selectedForecast.id, i, { cashValue: parseFloat(e.target.value) || 0 })} /></td>
                        <td data-label="Death benefit"><input type="number" aria-label="Death benefit" step={1} value={y.deathBenefit} onChange={e => editYear(selected.id, selectedForecast.id, i, { deathBenefit: parseFloat(e.target.value) || 0 })} /></td>
                        <td className="row-actions-cell"><div className="row-actions"><button type="button" className="danger-outline" onClick={() => removeYear(selected.id, selectedForecast.id, i)} aria-label={`Remove ${y.year}`}>Remove</button></div></td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <div className="form-actions">
                <button type="button" onClick={() => addYear(selected.id, selectedForecast)}>Add a year</button>
              </div>
            </div>
          )}
        </section>
      )}

      <section className="life-section" aria-labelledby="life-estate">
        <h3 id="life-estate">Estate for heirs</h3>
        <p className="tab-description">
          For each year, what the heirs would inherit if both insured people died that year: the household's net worth,
          less the cash value of the policies on their lives, plus every death benefit those policies pay. The report
          draws the first thirty years as a chart beside the net worth line.
        </p>
        <div className="form-actions">
          <button type="button" onClick={compute} disabled={summaryLoading || policies.length === 0}>
            {summaryLoading ? 'Running…' : summary ? 'Run again' : 'Run the projection'}
          </button>
          {policies.length === 0 && <span className="muted">Add a policy first.</span>}
        </div>
        {summary && names.length > 0 && (
          <>
            <div className="table-container">
              <table className="data-table life-survivor">
                <caption>Figures in thousands of dollars, nominal</caption>
                <thead>
                  <tr>
                    <th>Year</th>
                    <th className="num">Net worth</th>
                    {names.map(n => <th key={`c-${n}`} className="num">Cover on {n}</th>)}
                    {names.map(n => <th key={`v-${n}`} className="num">Cash value, {n}</th>)}
                    <th className="num strong">Estate for heirs</th>
                  </tr>
                </thead>
                <tbody>
                  {summary.years.map(y => (
                    <tr key={y.year}>
                      <td data-label="Year">{y.year}</td>
                      <td data-label="Net worth" className="num">{thousands(y.netWorth)}</td>
                      {names.map(n => <td key={`c-${n}`} data-label={`Cover on ${n}`} className="num">{thousands(y.deathBenefit?.[n] ?? 0)}</td>)}
                      {names.map(n => <td key={`v-${n}`} data-label={`Cash value, ${n}`} className="num">{thousands(y.insuredCashValue?.[n] ?? 0)}</td>)}
                      <td data-label="Estate for heirs" className="num strong">{thousands(y.estateNetWorth ?? y.netWorth)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <h4>Assumptions</h4>
            <ol className="life-assumptions">
              {summary.assumptions.map((a, i) => <li key={i}>{a}</li>)}
            </ol>
          </>
        )}
        {summary && names.length === 0 && <div className="empty-message">The projection has no insured person: give a policy a person who is in the plan.</div>}
      </section>
    </div>
  );
};

export default LifeInsuranceTab;
