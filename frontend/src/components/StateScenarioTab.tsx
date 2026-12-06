import React, { useCallback, useEffect, useRef, useState } from 'react';
import { usePlan } from '../context/PlanContext';
import { planApi } from '../services/api';
import {
  HomeMove,
  StateScenario,
  StateScenarioResponse,
  StateScenarioCell,
  StateScenarioRow,
  StateByYear,
  State,
  FilingStatus,
  FILING_STATUSES,
  STATES,
  YearSummary,
} from '../types';
import './StateScenarioTab.css';

const SAVE_DEBOUNCE_MS = 500;
const EXCLUSION_JOINT = 500_000;
const EXCLUSION_SINGLE = 250_000;
const FEDERAL_GAINS_RATE = 0.2;

const money = (v: number): string => {
  const a = Math.abs(v);
  const sign = v < 0 ? '-' : '';
  if (a >= 1_000_000) return `${sign}$${(a / 1_000_000).toFixed(1)}M`;
  if (a >= 1_000) return `${sign}$${Math.round(a / 1000)}k`;
  return `${sign}$${Math.round(a)}`;
};

/** The first year of each new state in a sequence: where a home move can happen. */
const moveYearsOf = (ranges: StateByYear[]): number[] => {
  const years: number[] = [];
  for (let i = 1; i < ranges.length; i++) {
    if (ranges[i].state !== ranges[i - 1].state) years.push(ranges[i].startYear);
  }
  return years;
};

const StateScenarioTab: React.FC = () => {
  const { persons, entries, rates, summary } = usePlan();
  const [loading, setLoading] = useState(false);
  const [pdfLoading, setPdfLoading] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [results, setResults] = useState<StateScenarioResponse | null>(null);
  const [filingStatus, setFilingStatus] = useState<FilingStatus>('MARRIED_FILING_JOINTLY');
  const [yearIncrement, setYearIncrement] = useState(5);

  // Scenario management. The list lives on the server with the plan.
  const [scenarios, setScenarios] = useState<StateScenario[]>([]);
  const [editingIndex, setEditingIndex] = useState<number | null>(null);
  const [editorName, setEditorName] = useState('');
  const [editorStateRanges, setEditorStateRanges] = useState<StateByYear[]>([]);
  const [editorMoves, setEditorMoves] = useState<HomeMove[]>([]);
  // The plan's own projection, fetched once the editor opens, so the preview knows the mortgage balance in the move year.
  const [projection, setProjection] = useState<YearSummary[] | null>(null);
  const loadedRef = useRef(false);
  const skipSaveRef = useRef(true);

  const currentYear = new Date().getFullYear();
  const homes = entries.filter(e => e.itemType === 'REAL_ESTATE');
  const firstPlanYear = entries.length > 0 ? Math.min(...entries.map(e => e.startYear)) : currentYear;
  const realEstateRate = rates.REAL_ESTATE ?? 0;
  const exclusion = persons.length >= 2 ? EXCLUSION_JOINT : EXCLUSION_SINGLE;

  useEffect(() => {
    planApi.getStateScenarios()
      .then(list => { skipSaveRef.current = true; setScenarios(list); })
      .catch(() => { /* an empty list is the same as none stored */ })
      .finally(() => { loadedRef.current = true; });
  }, []);

  useEffect(() => {
    if (editingIndex === null || summary || projection || entries.length === 0) return;
    planApi.getSummary({ persons, entries, rates }).then(setProjection).catch(() => { /* the preview then says so */ });
  }, [editingIndex, summary, projection, persons, entries, rates]);

  useEffect(() => {
    if (!loadedRef.current) return;
    if (skipSaveRef.current) { skipSaveRef.current = false; return; }
    const t = window.setTimeout(() => { planApi.saveStateScenarios(scenarios).catch(() => { /* retried on the next change */ }); }, SAVE_DEBOUNCE_MS);
    return () => window.clearTimeout(t);
  }, [scenarios]);

  const formatCurrency = (value: number): string => {
    return new Intl.NumberFormat('en-US', {
      style: 'currency',
      currency: 'USD',
      minimumFractionDigits: 0,
      maximumFractionDigits: 0,
    }).format(value);
  };

  const formatDelta = (value: number): string => {
    const prefix = value >= 0 ? '+' : '';
    return prefix + formatCurrency(value);
  };

  const getStateClass = (stateName: string): string => {
    if (stateName.includes('New Jersey') || stateName === 'NJ') return 'state-nj';
    if (stateName.includes('New York') || stateName === 'NY') return 'state-ny';
    if (stateName.includes('Florida') || stateName === 'FL') return 'state-fl';
    return 'state-nj';
  };

  const generateScenarioDescription = (statesByYear: StateByYear[]): string => {
    if (!statesByYear || statesByYear.length === 0) return 'NJ (default)';
    return statesByYear
      .map((s) => `${s.state} ${s.startYear}-${s.endYear}`)
      .join(', ');
  };

  const describeMoves = (moves: HomeMove[] | undefined): string[] =>
    (moves ?? []).map(m => {
      if (!m.sellHome) {
        return m.expenseChangeYearly !== 0
          ? `${m.year}: keep the home, expenses ${m.expenseChangeYearly < 0 ? 'fall' : 'rise'} ${money(Math.abs(m.expenseChangeYearly))} a year`
          : '';
      }
      const buy = m.newHomePriceToday > 0 ? `buy for ${money(m.newHomePriceToday)} (today's $)` : `rent at ${money(m.rentYearly)} a year`;
      const excess = m.excessTo === 'CASH' ? 'rest to cash' : 'rest invested';
      return `${m.year}: sell${m.soldEntryDescription ? ` ${m.soldEntryDescription}` : ' the home'}, ${buy}, ${excess}`;
    }).filter(Boolean);

  const defaultMove = useCallback((year: number): HomeMove => {
    const home = homes[0];
    return {
      year,
      sellHome: !!home,
      soldEntryDescription: home?.description ?? null,
      costBasis: home?.value ?? 0,
      sellingCostPct: 6,
      newHomePriceToday: home?.value ?? 0,
      rentYearly: 0,
      excessTo: 'NON_QUALIFIED',
      expenseChangeYearly: 0,
    };
  }, [homes]);

  /** One move per change of state, kept by position when the years are edited. */
  const reconcileMoves = useCallback((ranges: StateByYear[], moves: HomeMove[]): HomeMove[] =>
    moveYearsOf(ranges).map((year, i) => (moves[i] ? { ...moves[i], year } : defaultMove(year))), [defaultMove]);

  const openNewScenarioEditor = () => {
    setEditingIndex(-1); // -1 indicates new scenario
    setEditorName('');
    setEditorStateRanges([{ state: 'NJ', startYear: currentYear, endYear: currentYear + 25 }]);
    setEditorMoves([]);
  };

  const openEditScenarioEditor = (index: number) => {
    const scenario = scenarios[index];
    setEditingIndex(index);
    setEditorName(scenario.name);
    setEditorStateRanges([...scenario.statesByYear]);
    setEditorMoves(reconcileMoves(scenario.statesByYear, scenario.homeMoves ?? []));
  };

  const closeEditor = () => {
    setEditingIndex(null);
    setEditorName('');
    setEditorStateRanges([]);
    setEditorMoves([]);
  };

  const saveScenario = () => {
    if (!editorName.trim()) {
      setError('Please enter a scenario name');
      return;
    }
    if (editorStateRanges.length === 0) {
      setError('Please add at least one state range');
      return;
    }

    const newScenario: StateScenario = {
      name: editorName.trim(),
      statesByYear: editorStateRanges,
      homeMoves: editorMoves,
    };

    if (editingIndex === -1) {
      setScenarios([...scenarios, newScenario]);
    } else if (editingIndex !== null) {
      const updated = [...scenarios];
      updated[editingIndex] = newScenario;
      setScenarios(updated);
    }

    closeEditor();
    setError(null);
  };

  const deleteScenario = (index: number) => {
    setScenarios(scenarios.filter((_, i) => i !== index));
  };

  const setRanges = (ranges: StateByYear[]) => {
    setEditorStateRanges(ranges);
    setEditorMoves(reconcileMoves(ranges, editorMoves));
  };

  const addStateRange = () => {
    const lastRange = editorStateRanges[editorStateRanges.length - 1];
    const nextStart = lastRange ? lastRange.endYear + 1 : currentYear;
    setRanges([...editorStateRanges, { state: 'FL', startYear: nextStart, endYear: nextStart + 10 }]);
  };

  const removeStateRange = (index: number) => {
    setRanges(editorStateRanges.filter((_, i) => i !== index));
  };

  const updateStateRange = (index: number, field: keyof StateByYear, value: string | number) => {
    const updated = [...editorStateRanges];
    if (field === 'state') {
      updated[index] = { ...updated[index], state: value as State };
    } else {
      updated[index] = { ...updated[index], [field]: Number(value) };
    }
    setRanges(updated);
  };

  const updateMove = (index: number, patch: Partial<HomeMove>) => {
    setEditorMoves(editorMoves.map((m, i) => (i === index ? { ...m, ...patch } : m)));
  };

  /** The sale arithmetic in one sentence, from the plan's own figures, before anything is run. */
  const previewMove = (m: HomeMove): string => {
    if (!m.sellHome) {
      return m.expenseChangeYearly !== 0
        ? `The home is kept. Living expenses ${m.expenseChangeYearly < 0 ? 'fall' : 'rise'} by ${money(Math.abs(m.expenseChangeYearly))} a year from ${m.year}.`
        : 'The home is kept and nothing else changes.';
    }
    const sold = homes
      .filter(h => !m.soldEntryDescription || h.description === m.soldEntryDescription)
      .reduce((sum, h) => sum + h.value * Math.pow(1 + realEstateRate / 100, m.year - h.startYear), 0);
    if (sold <= 0) return 'There is no real estate entry to sell, so only the expense change applies.';
    const costs = sold * m.sellingCostPct / 100;
    const rows = summary ?? projection;
    const priorRow = rows?.find(r => r.year === m.year - 1);
    const payoff = priorRow ? priorRow.mortgageBalance : 0;
    const hasMortgage = entries.some(e => e.itemType === 'MORTGAGE');
    const taxableGain = Math.max(0, sold - costs - m.costBasis - exclusion);
    const tax = taxableGain * FEDERAL_GAINS_RATE;
    const newHome = m.newHomePriceToday * Math.pow(1 + realEstateRate / 100, m.year - firstPlanYear);
    const net = sold - costs - payoff - tax - newHome;
    const parts = [`Sell for about ${money(sold)} in ${m.year}`];
    parts.push(`pay ${money(costs)} selling costs`);
    if (payoff > 0) parts.push(`pay off the ${money(payoff)} mortgage`);
    else if (!rows && hasMortgage) parts.push('pay off whatever mortgage balance remains');
    parts.push(taxableGain > 0
      ? `about ${money(tax)} federal tax plus state on the gain beyond the ${money(exclusion)} exclusion`
      : `no tax after the ${money(exclusion)} exclusion`);
    parts.push(m.newHomePriceToday > 0 ? `buy for about ${money(newHome)}` : `rent at ${money(m.rentYearly)} a year in today's dollars`);
    const tail = net >= 0
      ? `${money(net)} ${m.excessTo === 'CASH' ? 'kept as cash' : 'invested in the taxable accounts'}.`
      : `${money(-net)} drawn from the accounts to complete the purchase.`;
    const expenses = m.expenseChangeYearly !== 0
      ? ` Living expenses ${m.expenseChangeYearly < 0 ? 'fall' : 'rise'} by ${money(Math.abs(m.expenseChangeYearly))} a year from then.`
      : '';
    return `${parts.join(', ')}; ${tail}${expenses}`;
  };

  const runComparison = async () => {
    if (entries.length === 0) {
      setError('Please add financial entries before running comparison.');
      return;
    }

    if (scenarios.length < 2) {
      setError('Please add at least 2 scenarios to compare.');
      return;
    }

    setLoading(true);
    setError(null);

    try {
      const planData = {
        persons,
        entries,
        rates,
      };

      const response = await planApi.runStateScenarioAnalysis({
        planData,
        scenarios,
        yearIncrement,
        filingStatus,
      });

      setResults(response);
    } catch (err) {
      setError('Failed to run state scenario comparison. Please try again.');
      console.error(err);
    } finally {
      setLoading(false);
    }
  };

  const handleCellClick = async (row: StateScenarioRow, scenarioIndex: number) => {
    if (pdfLoading) return;

    const scenarioName = row.scenarioName;
    setPdfLoading(scenarioName);
    setError(null);

    try {
      const planData = {
        persons,
        entries,
        rates,
      };

      const scenario = scenarios[scenarioIndex];
      const pdfBlob = await planApi.generateScenarioPdf({
        planData,
        filingStatus,
        scenarioStatesByYear: scenario?.statesByYear,
        homeMoves: scenario?.homeMoves,
        scenarioName,
      });

      const url = window.URL.createObjectURL(pdfBlob);
      const link = document.createElement('a');
      link.href = url;
      link.download = `financial_plan_${scenarioName.replace(/[^a-zA-Z0-9]/g, '_')}.pdf`;
      document.body.appendChild(link);
      link.click();
      document.body.removeChild(link);
      window.URL.revokeObjectURL(url);
    } catch (err) {
      setError('Failed to generate PDF for this scenario. Please try again.');
      console.error(err);
    } finally {
      setPdfLoading(null);
    }
  };

  const renderCell = (cell: StateScenarioCell, isBaseline: boolean): React.ReactNode => {
    if (cell.hasShortfall) {
      return (
        <div className="state-cell shortfall-cell">
          <div className="shortfall-label">Shortfall</div>
          <div className="shortfall-year">Year {cell.shortfallYear}</div>
        </div>
      );
    }

    const deltaClass = cell.netWorthDelta > 0 ? 'positive' : cell.netWorthDelta < 0 ? 'negative' : 'neutral';
    const savingsClass = cell.stateTaxSavings > 0 ? 'positive' : cell.stateTaxSavings < 0 ? 'negative' : 'neutral';

    return (
      <div className="state-cell">
        <div className="net-worth">{formatCurrency(cell.netWorth)}</div>
        {!isBaseline && (
          <div className={`delta ${deltaClass}`}>
            {formatDelta(cell.netWorthDelta)}
          </div>
        )}
        {!isBaseline && cell.stateTaxSavings !== 0 && (
          <div className={`tax-savings ${savingsClass}`}>
            State taxes saved: {formatDelta(cell.stateTaxSavings)}
          </div>
        )}
        <span className={`active-state ${getStateClass(cell.activeState)}`}>
          {cell.activeState}
        </span>
      </div>
    );
  };

  const renderMoveEditor = (m: HomeMove, index: number) => {
    const inputId = (name: string) => `move-${index}-${name}`;
    return (
      <div key={index} className="home-move">
        <h6>When you move in {m.year}</h6>
        {homes.length === 0 && (
          <p className="home-move-hint">The plan has no real estate entry, so only a change in living expenses can be modelled here.</p>
        )}
        <div className="home-move-grid">
          {homes.length > 0 && (
            <label className="home-move-check">
              <input type="checkbox" checked={m.sellHome} onChange={e => updateMove(index, { sellHome: e.target.checked })} />
              Sell the current home
            </label>
          )}
          {m.sellHome && homes.length > 1 && (
            <div className="input-group">
              <label htmlFor={inputId('home')}>Home to sell</label>
              <select id={inputId('home')} value={m.soldEntryDescription ?? ''}
                      onChange={e => {
                        const home = homes.find(h => h.description === e.target.value);
                        updateMove(index, { soldEntryDescription: e.target.value || null, costBasis: home?.value ?? m.costBasis });
                      }}>
                <option value="">All real estate</option>
                {homes.map(h => <option key={h.description} value={h.description}>{h.description}</option>)}
              </select>
            </div>
          )}
          {m.sellHome && (
            <>
              <div className="input-group">
                <label htmlFor={inputId('basis')}>Cost basis of that home</label>
                <input id={inputId('basis')} type="number" min={0} step={1000} value={m.costBasis}
                       onChange={e => updateMove(index, { costBasis: Number(e.target.value) || 0 })} />
              </div>
              <div className="input-group">
                <label htmlFor={inputId('costs')}>Selling costs %</label>
                <input id={inputId('costs')} type="number" min={0} max={20} step={0.5} value={m.sellingCostPct}
                       onChange={e => updateMove(index, { sellingCostPct: Number(e.target.value) || 0 })} />
              </div>
              <div className="input-group">
                <label htmlFor={inputId('price')}>New home price, today&apos;s dollars</label>
                <input id={inputId('price')} type="number" min={0} step={10000} value={m.newHomePriceToday}
                       onChange={e => updateMove(index, { newHomePriceToday: Number(e.target.value) || 0 })} />
                <small>0 means rent instead</small>
              </div>
              {m.newHomePriceToday === 0 && (
                <div className="input-group">
                  <label htmlFor={inputId('rent')}>Yearly rent, today&apos;s dollars</label>
                  <input id={inputId('rent')} type="number" min={0} step={1000} value={m.rentYearly}
                         onChange={e => updateMove(index, { rentYearly: Number(e.target.value) || 0 })} />
                </div>
              )}
              <div className="input-group">
                <label htmlFor={inputId('excess')}>Proceeds left over go to</label>
                <select id={inputId('excess')} value={m.excessTo}
                        onChange={e => updateMove(index, { excessTo: e.target.value as HomeMove['excessTo'] })}>
                  <option value="NON_QUALIFIED">Taxable accounts</option>
                  <option value="CASH">Cash</option>
                </select>
              </div>
            </>
          )}
          <div className="input-group">
            <label htmlFor={inputId('expenses')}>Yearly living expenses change</label>
            <input id={inputId('expenses')} type="number" step={1000} value={m.expenseChangeYearly}
                   onChange={e => updateMove(index, { expenseChangeYearly: Number(e.target.value) || 0 })} />
            <small>Negative to spend less, for example lower property tax</small>
          </div>
        </div>
        <p className="home-move-preview">{previewMove(m)}</p>
      </div>
    );
  };

  return (
    <div className="state-scenario-tab">
      <p className="tab-description">
        Compare different state residence scenarios to see how relocating affects your taxes and net worth.
        Define multiple scenarios with different state sequences and compare their long-term outcomes.
        <strong> Click any row to generate a PDF for that scenario.</strong>
      </p>

      {/* Scenario Builder */}
      <div className="scenario-builder">
        <h4>Scenarios ({scenarios.length}/5)</h4>

        {scenarios.length > 0 && (
          <div className="scenarios-list">
            {scenarios.map((scenario, index) => (
              <div
                key={index}
                className={`scenario-item ${editingIndex === index ? 'editing' : ''}`}
              >
                <div className="scenario-info">
                  <div className="scenario-name">
                    {index + 1}. {scenario.name}
                    {index === 0 && <span style={{ color: '#666', fontSize: '12px' }}> (baseline)</span>}
                  </div>
                  <div className="scenario-description">
                    {generateScenarioDescription(scenario.statesByYear)}
                  </div>
                  {describeMoves(scenario.homeMoves).map(line => (
                    <div key={line} className="scenario-moves">{line}</div>
                  ))}
                </div>
                <div className="scenario-actions">
                  <button
                    className="edit-btn"
                    onClick={() => openEditScenarioEditor(index)}
                    disabled={editingIndex !== null}
                  >
                    Edit
                  </button>
                  <button
                    className="delete-btn"
                    onClick={() => deleteScenario(index)}
                    disabled={editingIndex !== null}
                  >
                    Delete
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}

        {scenarios.length < 5 && editingIndex === null && (
          <button className="add-scenario-btn" onClick={openNewScenarioEditor}>
            + Add Scenario
          </button>
        )}

        {scenarios.length < 2 && editingIndex === null && (
          <p className="min-scenarios-message">
            Add at least 2 scenarios to run a comparison.
          </p>
        )}

        {/* Scenario Editor */}
        {editingIndex !== null && (
          <div className="scenario-editor">
            <h5>{editingIndex === -1 ? 'New Scenario' : 'Edit Scenario'}</h5>

            <div className="editor-row">
              <div className="input-group name-group">
                <label>Scenario Name</label>
                <input
                  type="text"
                  value={editorName}
                  onChange={(e) => setEditorName(e.target.value)}
                  placeholder="e.g., Move to FL in 2030"
                />
              </div>
            </div>

            <div className="state-ranges-section">
              <h6>State Residence Periods</h6>
              <div className="state-range-list">
                {editorStateRanges.map((range, index) => (
                  <div key={index} className="state-range-item">
                    <select
                      value={range.state}
                      onChange={(e) => updateStateRange(index, 'state', e.target.value)}
                    >
                      {STATES.map((state) => (
                        <option key={state.value} value={state.value}>
                          {state.label}
                        </option>
                      ))}
                    </select>
                    <span>from</span>
                    <input
                      type="number"
                      value={range.startYear}
                      onChange={(e) => updateStateRange(index, 'startYear', e.target.value)}
                      min={1900}
                      max={2100}
                    />
                    <span>to</span>
                    <input
                      type="number"
                      value={range.endYear}
                      onChange={(e) => updateStateRange(index, 'endYear', e.target.value)}
                      min={1900}
                      max={2100}
                    />
                    {editorStateRanges.length > 1 && (
                      <button
                        className="remove-range-btn"
                        onClick={() => removeStateRange(index)}
                      >
                        Remove
                      </button>
                    )}
                  </div>
                ))}
              </div>
              <button className="add-range-btn" onClick={addStateRange}>
                + Add State Period
              </button>
            </div>

            {editorMoves.map(renderMoveEditor)}

            <div className="editor-buttons">
              <button className="save-btn" onClick={saveScenario}>
                {editingIndex === -1 ? 'Add Scenario' : 'Save Changes'}
              </button>
              <button className="cancel-btn" onClick={closeEditor}>
                Cancel
              </button>
            </div>
          </div>
        )}
      </div>

      {/* Comparison Controls */}
      <div className="comparison-controls">
        <div className="input-group filing-status-group">
          <label>Filing Status</label>
          <select
            value={filingStatus}
            onChange={(e) => setFilingStatus(e.target.value as FilingStatus)}
          >
            {FILING_STATUSES.map((status) => (
              <option key={status.value} value={status.value}>
                {status.label}
              </option>
            ))}
          </select>
        </div>

        <div className="input-group">
          <label>Year Increment</label>
          <input
            type="number"
            min={1}
            max={10}
            value={yearIncrement}
            onChange={(e) => setYearIncrement(parseInt(e.target.value) || 5)}
          />
        </div>

        <button
          className="run-comparison-btn"
          onClick={runComparison}
          disabled={loading || entries.length === 0 || scenarios.length < 2}
        >
          {loading ? 'Running...' : 'Run Comparison'}
        </button>
      </div>

      {error && <div className="error-message">{error}</div>}

      {pdfLoading && (
        <div className="pdf-loading-message">
          Generating PDF for "{pdfLoading}"...
        </div>
      )}

      {/* Results */}
      {results && (
        <div className="comparison-results">
          <h3>State Residence Scenario Comparison</h3>
          <div className="table-container">
            <table className="comparison-table">
              <thead>
                <tr>
                  <th className="scenario-header">Scenario</th>
                  {results.milestoneYears.map((year) => (
                    <th key={year} className="year-header">
                      <div className="year-label">{year}</div>
                      <div className="year-offset">
                        (+{year - results.firstDataYear} yrs)
                      </div>
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {results.rows.map((row, rowIndex) => (
                  <tr key={row.scenarioName} className={rowIndex === 0 ? 'baseline-row' : ''}>
                    <td
                      className="scenario-cell clickable-cell"
                      onClick={() => handleCellClick(row, rowIndex)}
                      title="Click to generate PDF for this scenario"
                    >
                      <div className="scenario-name-cell">{row.scenarioName}</div>
                      <div className="scenario-desc-cell">{row.scenarioDescription}</div>
                      {(row.homeMoveNotes ?? []).map(note => (
                        <div key={note} className="scenario-move-notes">{note}</div>
                      ))}
                    </td>
                    {row.cells.map((cell) => (
                      <td
                        key={cell.year}
                        className={`data-cell clickable-cell ${
                          cell.hasShortfall
                            ? 'cell-shortfall'
                            : cell.netWorthDelta > 0
                            ? 'cell-positive'
                            : cell.netWorthDelta < 0
                            ? 'cell-negative'
                            : ''
                        }`}
                        onClick={() => handleCellClick(row, rowIndex)}
                        title="Click to generate PDF for this scenario"
                      >
                        {renderCell(cell, rowIndex === 0)}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="legend">
            <div className="legend-item">
              <div className="legend-color baseline"></div>
              <span>Baseline (First Scenario)</span>
            </div>
            <div className="legend-item">
              <div className="legend-color positive"></div>
              <span>Higher Net Worth vs Baseline</span>
            </div>
            <div className="legend-item">
              <div className="legend-color negative"></div>
              <span>Lower Net Worth vs Baseline</span>
            </div>
            <div className="legend-item">
              <div className="legend-color shortfall"></div>
              <span>Cash Shortfall</span>
            </div>
          </div>

          <div className="comparison-notes">
            <h4>Understanding the Results</h4>
            <ul>
              <li><strong>Net Worth:</strong> Total assets minus liabilities at each milestone year.</li>
              <li><strong>Delta:</strong> Difference in net worth compared to the first scenario (baseline).</li>
              <li><strong>State taxes saved:</strong> Cumulative state income and capital gains tax saved compared to the baseline. The net worth gap is larger because the money not paid stays invested.</li>
              <li><strong>Home move:</strong> The line under a scenario is what the sale did in its year: price, costs, mortgage, tax, the new home, and what was invested.</li>
              <li><strong>State Badge:</strong> Shows which state you'd be residing in at each milestone.</li>
              <li><strong>Florida (FL):</strong> Has no state income tax, which can lead to significant savings.</li>
              <li><strong>New Jersey (NJ) & New York (NY):</strong> Have progressive state income taxes.</li>
            </ul>
          </div>
        </div>
      )}

      {!results && !loading && scenarios.length >= 2 && (
        <div className="empty-message">
          Click "Run Comparison" to analyze state residence scenarios.
        </div>
      )}
    </div>
  );
};

export default StateScenarioTab;
