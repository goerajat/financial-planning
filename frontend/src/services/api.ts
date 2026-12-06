import axios from 'axios';
import { SpendingImportRecord, SpendingImportResult, SpendingLinesResponse, SpendingReview, ExplainThread, FinancialPlan, HealthPremiumEstimate, StateScenario, HealthPremiumEstimateRequest, RateConfig, RefreshBalancesResponse, RefreshRun, YearSummary, SensitivityAnalysisRequest, SensitivityAnalysisResponse, RothComparisonRequest, RothComparisonResponse, StateScenarioRequest, StateScenarioResponse, ScenarioPdfRequest, LifePolicy, LifeForecastYear, LifeSummary, SocialSecurityReport, EarningsYear } from '../types';

const API_BASE = process.env.REACT_APP_API_URL || '/api';

const api = axios.create({
  baseURL: API_BASE,
  headers: {
    'Content-Type': 'application/json',
  },
});

export const planApi = {
  getPlan: async (): Promise<FinancialPlan> => {
    const response = await api.get('/plan');
    return response.data;
  },

  savePlan: async (planData: FinancialPlan): Promise<FinancialPlan> => {
    const response = await api.put('/plan', planData);
    return response.data;
  },

  socialSecurity: async (planData: FinancialPlan): Promise<SocialSecurityReport> => {
    const response = await api.post('/plan/social-security', planData);
    return response.data;
  },

  parseEarnings: async (text: string): Promise<EarningsYear[]> => {
    const response = await api.post('/plan/social-security/parse', text, {
      headers: { 'Content-Type': 'text/plain' },
    });
    return response.data;
  },

  getHistory: async (): Promise<RefreshRun[]> => {
    const response = await api.get('/plan/history');
    return response.data;
  },

  getHistoryRun: async (id: number): Promise<RefreshRun> => {
    const response = await api.get(`/plan/history/${id}`);
    return response.data;
  },

  generatePdf: async (planData: FinancialPlan, todaysDollars = false, rewriteSummary = false): Promise<Blob> => {
    const response = await api.post('/plan/generate', planData, {
      responseType: 'blob',
      params: { dollars: todaysDollars ? 'today' : 'nominal', refresh: rewriteSummary ? 'true' : 'false' },
    });
    return response.data;
  },

  exportToJson: async (planData: FinancialPlan): Promise<string> => {
    const response = await api.post('/plan/export', planData);
    return response.data;
  },

  importFromJson: async (json: string): Promise<FinancialPlan> => {
    const response = await api.post('/plan/import', json, {
      headers: { 'Content-Type': 'text/plain' },
    });
    return response.data;
  },

  uploadFile: async (file: File): Promise<FinancialPlan> => {
    const formData = new FormData();
    formData.append('file', file);
    const response = await api.post('/plan/upload', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
    });
    return response.data;
  },

  getSummary: async (planData: FinancialPlan): Promise<YearSummary[]> => {
    const response = await api.post('/plan/summary', planData);
    return response.data;
  },

  refreshBalances: async (planData: FinancialPlan): Promise<RefreshBalancesResponse> => {
    const response = await api.post('/plan/refresh-balances', planData);
    return response.data;
  },

  getDefaultRates: async (): Promise<RateConfig[]> => {
    const response = await api.get('/plan/default-rates');
    return response.data;
  },

  runSensitivityAnalysis: async (request: SensitivityAnalysisRequest): Promise<SensitivityAnalysisResponse> => {
    const response = await api.post('/plan/sensitivity-analysis', request);
    return response.data;
  },

  runRothComparison: async (request: RothComparisonRequest): Promise<RothComparisonResponse> => {
    const response = await api.post('/plan/roth-comparison', request);
    return response.data;
  },

  getStateScenarios: async (): Promise<StateScenario[]> => {
    const response = await api.get('/plan/state-scenarios');
    return response.data;
  },

  saveStateScenarios: async (scenarios: StateScenario[]): Promise<StateScenario[]> => {
    const response = await api.put('/plan/state-scenarios', scenarios);
    return response.data;
  },

  runStateScenarioAnalysis: async (request: StateScenarioRequest): Promise<StateScenarioResponse> => {
    const response = await api.post('/plan/state-scenario', request);
    return response.data;
  },

  getHealthPremiumEstimate: async (personName: string): Promise<HealthPremiumEstimate> => {
    const response = await api.get('/plan/health-premiums', { params: { person: personName } });
    return response.data;
  },

  requestHealthPremiumEstimate: async (request: HealthPremiumEstimateRequest): Promise<HealthPremiumEstimate> => {
    const response = await api.post('/plan/health-premiums/estimate', request);
    return response.data;
  },

  explainThread: async (planData: FinancialPlan): Promise<ExplainThread> => {
    const response = await api.post('/plan/explain/thread', planData);
    return response.data;
  },

  explainAsk: async (planData: FinancialPlan, question: string): Promise<ExplainThread> => {
    const response = await api.post('/plan/explain/ask', { plan: planData, question });
    return response.data;
  },

  explainStatus: async (planHash: string): Promise<ExplainThread> => {
    const response = await api.get('/plan/explain/status', { params: { plan: planHash } });
    return response.data;
  },

  getLifePolicies: async (): Promise<LifePolicy[]> => {
    const response = await api.get<LifePolicy[]>('/plan/life-insurance');
    return response.data;
  },

  saveLifePolicies: async (policies: LifePolicy[]): Promise<LifePolicy[]> => {
    const response = await api.put<LifePolicy[]>('/plan/life-insurance', policies);
    return response.data;
  },

  parseIllustration: async (text: string): Promise<LifeForecastYear[]> => {
    const response = await api.post<LifeForecastYear[]>('/plan/life-insurance/parse', { text });
    return response.data;
  },

  lifeSummary: async (planData: FinancialPlan): Promise<LifeSummary> => {
    const response = await api.post<LifeSummary>('/plan/life-insurance/summary', planData);
    return response.data;
  },

  generateScenarioPdf: async (request: ScenarioPdfRequest): Promise<Blob> => {
    const response = await api.post('/plan/generate-scenario', request, {
      responseType: 'blob',
    });
    return response.data;
  },
};

export default api;

export const spendingApi = {
  lines: async (all = true): Promise<SpendingLinesResponse> => {
    const response = await api.get('/spending/lines', { params: { all } });
    return response.data;
  },

  review: async (): Promise<SpendingReview> => {
    const response = await api.get('/spending/review');
    return response.data;
  },

  importFiles: async (files: File[]): Promise<SpendingImportResult> => {
    const form = new FormData();
    files.forEach(f => {
      const relative = (f as File & { webkitRelativePath?: string }).webkitRelativePath;
      form.append('files', f, relative && relative.length > 0 ? relative : f.name);
    });
    const response = await api.post('/spending/import', form, { headers: { 'Content-Type': 'multipart/form-data' } });
    return response.data;
  },

  confirmMatch: async (id: number): Promise<SpendingReview> => {
    const response = await api.post(`/spending/matches/${id}/confirm`);
    return response.data;
  },

  rejectMatch: async (id: number): Promise<SpendingReview> => {
    const response = await api.post(`/spending/matches/${id}/reject`);
    return response.data;
  },

  forgetMatch: async (id: number): Promise<SpendingReview> => {
    const response = await api.delete(`/spending/matches/${id}`);
    return response.data;
  },

  updateLine: async (id: string, update: { category?: string; counted?: boolean; rulePattern?: string }): Promise<void> => {
    await api.put(`/spending/lines/${id}`, update);
  },

  rematch: async (): Promise<void> => {
    await api.post('/spending/rematch');
  },

  imports: async (): Promise<SpendingImportRecord[]> => {
    const response = await api.get('/spending/imports');
    return response.data;
  },

  updateAccount: async (id: number, update: { label: string; holder: string | null; last4: string | null }): Promise<void> => {
    await api.put(`/spending/accounts/${id}`, update);
  },

  deleteRule: async (id: number): Promise<SpendingReview> => {
    const response = await api.delete(`/spending/rules/${id}`);
    return response.data;
  },

  reset: async (): Promise<void> => {
    await api.delete('/spending/all');
  },
};
