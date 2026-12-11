import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../../../shared/auth/AuthContext';
import { aiGrcApi, type AiNotification, type Classification, type DeclarationWriteResponse, type ImpactAnalysis, type QueueItem, type Requirement } from '../api/aiGrcApi';
import { AiGrcNotificationsPage } from './AiGrcNotificationsPage';
import { AiGrcRegistryPage } from './AiGrcRegistryPage';
import { AiGrcResearcherPage } from './AiGrcResearcherPage';
import { AiGrcReviewDetailPage } from './AiGrcReviewDetailPage';
import { AiGrcReviewQueuePage } from './AiGrcReviewQueuePage';

const AI_ID = '11111111-1111-4111-8111-111111111111';

function fakeJwt(uid: string, role: string): string {
  const encode = (obj: Record<string, unknown>) => btoa(JSON.stringify(obj)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return `${encode({ alg: 'RS256' })}.${encode({ uid, roles: [role], exp: Math.floor(Date.now() / 1000) + 3600 })}.sig`;
}

function renderPage(element: ReactNode, path: string) {
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/ai-grc/review/:id" element={element} />
          <Route path="*" element={element} />
        </Routes>
      </MemoryRouter>
    </AuthProvider>,
  );
}

function page<T>(content: T[]) { return { content, page: 0, size: 20, totalElements: content.length }; }

const emptyList = page([]);
const deadline = '2027-01-01T00:00:00Z';

function incompleteResult(overrides: Partial<DeclarationWriteResponse> = {}): DeclarationWriteResponse {
  return { aiId: AI_ID, status: 'INCOMPLETE', complete: false, missingFields: ['name'], incompleteDeadline: deadline, ...overrides };
}

function queueItem(overrides: Partial<QueueItem> = {}): QueueItem {
  return { aiId: AI_ID, name: 'Test IA', organization: 'CHU Test', status: 'PRE_CLASSIFIED', autoClass: 'HIGH', assignedAgentUid: null, submittedAt: '2026-12-01T10:00:00Z', ...overrides };
}

function requirement(code: Requirement['code'], status: Requirement['status'] = 'PENDING'): Requirement {
  return { aiId: AI_ID, code, status, comment: null, checkedByUid: null, checkedAt: null };
}

function classification(overrides: Partial<Classification> = {}): Classification {
  return { aiId: AI_ID, status: 'PRE_CLASSIFIED', riskClass: null, autoClass: 'HIGH', validated: false, overridden: false, ...overrides };
}

beforeEach(() => {
  window.sessionStorage.clear();
  window.localStorage.clear();
});

afterEach(() => vi.restoreAllMocks());

describe('AI-GRC UI', () => {
  it('creates an incomplete declaration, adds missing fields and resubmits with the same AI ID', async () => {
    window.sessionStorage.setItem('token', fakeJwt('researcher-1', 'CHERCHEUR'));
    const listMine = vi.spyOn(aiGrcApi, 'listMine').mockResolvedValue(emptyList);
    const createDeclaration = vi.spyOn(aiGrcApi, 'createDeclaration').mockResolvedValue(incompleteResult());
    const patchDeclaration = vi.spyOn(aiGrcApi, 'patchDeclaration').mockResolvedValue(incompleteResult({ complete: true, missingFields: [] }));
    const resubmit = vi.spyOn(aiGrcApi, 'resubmit').mockResolvedValue(incompleteResult({ status: 'PRE_CLASSIFIED', complete: true, missingFields: [], incompleteDeadline: null }));

    renderPage(<AiGrcResearcherPage />, '/ai-grc/my-ais');
    await screen.findByText(/Vous n’avez pas encore de déclaration/i);
    fireEvent.click(screen.getByRole('button', { name: /Nouvelle déclaration/i }));
    fireEvent.change(screen.getByLabelText('Secteur'), { target: { value: 'true' } });
    fireEvent.click(screen.getByRole('button', { name: /Créer la déclaration/i }));
    await screen.findByText('Déclaration incomplète.');
    expect(createDeclaration).toHaveBeenCalledWith(expect.any(String), { publicSector: true });

    fireEvent.change(screen.getByLabelText('Nom du système d’IA'), { target: { value: 'Test IA' } });
    fireEvent.change(screen.getByLabelText('Version'), { target: { value: '1.0' } });
    fireEvent.change(screen.getByLabelText('Organisation'), { target: { value: 'CHU Test' } });
    fireEvent.change(screen.getByLabelText('Usage prévu'), { target: { value: 'Assistance au diagnostic' } });
    fireEvent.change(screen.getByLabelText('Source des données d’entraînement'), { target: { value: 'Données synthétiques' } });
    fireEvent.change(screen.getByLabelText('Influence une décision clinique ?'), { target: { value: 'true' } });
    fireEvent.change(screen.getByLabelText('Supervision humaine ?'), { target: { value: 'false' } });
    fireEvent.change(screen.getByLabelText('Impact potentiel sur le patient'), { target: { value: 'SERIOUS' } });
    fireEvent.click(screen.getByRole('button', { name: /Enregistrer les compléments/i }));
    await screen.findByRole('button', { name: /Resoumettre la même déclaration/i });
    expect(patchDeclaration).toHaveBeenCalledWith(expect.any(String), AI_ID, expect.objectContaining({
      name: 'Test IA',
      questionnaire: { influencesClinicalDecision: true, humanOversight: false, patientImpact: 'SERIOUS' },
    }));

    fireEvent.click(screen.getByRole('button', { name: /Resoumettre la même déclaration/i }));
    await screen.findByText(/Elle est transmise à la file de révision de l’Agence/i);
    expect(resubmit).toHaveBeenCalledWith(expect.any(String), AI_ID);
    expect(listMine).toHaveBeenCalled();
  });

  it('loads the agent review queue and switches to claimed work', async () => {
    window.sessionStorage.setItem('token', fakeJwt('agent-1', 'AGENT_AGENCE'));
    const listQueue = vi.spyOn(aiGrcApi, 'listQueue').mockResolvedValue(page([queueItem()]));
    renderPage(<AiGrcReviewQueuePage />, '/ai-grc/review');
    await screen.findByText('Test IA');
    fireEvent.click(screen.getByRole('button', { name: /Mes dossiers réclamés/i }));
    await waitFor(() => expect(listQueue).toHaveBeenLastCalledWith(expect.any(String), true, 0, 50));
    expect(screen.getByRole('link', { name: /Examiner/i })).toHaveAttribute('href', `/ai-grc/review/${AI_ID}`);
  });

  it('claims and classifies a high-risk declaration, records impact/opinion, completes requirements and publishes', async () => {
    window.sessionStorage.setItem('token', fakeJwt('agent-1', 'AGENT_AGENCE'));
    let status: 'PRE_CLASSIFIED' | 'ASSIGNED' | 'IMPACT_ANALYSIS' | 'REQUIREMENTS_REVIEW' = 'PRE_CLASSIFIED';
    let savedClass: 'LOW' | 'MEDIUM' | 'HIGH' | null = null;
    let analyses: ImpactAnalysis[] = [];
    let requirements = [requirement('RESPONSIBILITY'), requirement('EXPLAINABILITY'), requirement('HUMAN_OVERSIGHT'), requirement('PRIOR_CERTIFICATION')];
    vi.spyOn(aiGrcApi, 'lookup').mockImplementation(async () => ({
      aiId: AI_ID, name: 'Test IA', version: '1.0', organization: 'CHU Test', publicSector: true,
      riskClass: savedClass, status, certificationRequired: savedClass === 'HIGH', ownerUid: 'researcher-1',
    }));
    vi.spyOn(aiGrcApi, 'classification').mockImplementation(async () => classification({ status, riskClass: savedClass }));
    vi.spyOn(aiGrcApi, 'requirements').mockImplementation(async () => requirements);
    vi.spyOn(aiGrcApi, 'listImpactAnalyses').mockImplementation(async () => analyses);
    const claim = vi.spyOn(aiGrcApi, 'claim').mockImplementation(async () => { status = 'ASSIGNED'; return queueItem({ status }); });
    const validate = vi.spyOn(aiGrcApi, 'validateClassification').mockImplementation(async (_token, _id, body) => {
      savedClass = body.riskClass;
      status = 'IMPACT_ANALYSIS';
      return classification({ status, riskClass: savedClass, validated: true });
    });
    const createImpact = vi.spyOn(aiGrcApi, 'createImpactAnalysis').mockImplementation(async (_token, _id, content) => {
      const row: ImpactAnalysis = { analysisId: 'analysis-1', aiId: AI_ID, content, cndpOpinion: null, cndpOpinionAt: null, createdByUid: 'agent-1', createdAt: '2026-12-01T10:00:00Z' };
      analyses = [row];
      return row;
    });
    const saveOpinion = vi.spyOn(aiGrcApi, 'saveCndpOpinion').mockImplementation(async (_token, _id, analysisId, opinion) => {
      const row = { ...analyses[0], analysisId, cndpOpinion: opinion, cndpOpinionAt: '2026-12-01T12:00:00Z' };
      analyses = [row];
      status = 'REQUIREMENTS_REVIEW';
      return row;
    });
    const updateRequirement = vi.spyOn(aiGrcApi, 'updateRequirement').mockImplementation(async (_token, _id, code, nextStatus) => {
      requirements = requirements.map((row) => row.code === code ? { ...row, status: nextStatus, checkedByUid: 'agent-1', checkedAt: '2026-12-02T10:00:00Z' } : row);
      return requirements.find((row) => row.code === code)!;
    });
    const publish = vi.spyOn(aiGrcApi, 'publish').mockResolvedValue(undefined);

    renderPage(<AiGrcReviewDetailPage />, `/ai-grc/review/${AI_ID}`);
    fireEvent.click(await screen.findByRole('button', { name: /Réclamer ce dossier/i }));
    await screen.findByRole('button', { name: /Valider la classe/i });
    fireEvent.change(screen.getByLabelText(/Classe retenue/i), { target: { value: 'MEDIUM' } });
    fireEvent.click(screen.getByRole('button', { name: /Valider la classe/i }));
    expect(await screen.findByText(/Une justification est obligatoire/i)).toBeInTheDocument();
    expect(validate).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText(/Classe retenue/i), { target: { value: 'HIGH' } });
    fireEvent.click(screen.getByRole('button', { name: /Valider la classe/i }));
    expect(claim).toHaveBeenCalledWith(expect.any(String), AI_ID);
    await screen.findByText(/Parcours requis pour le risque élevé/i);

    fireEvent.change(screen.getByLabelText('Contenu de l’analyse d’impact'), { target: { value: 'Analyse de risque clinique.' } });
    fireEvent.click(screen.getByRole('button', { name: /Enregistrer l’analyse d’impact/i }));
    await screen.findByLabelText('Avis CNDP simulé');
    fireEvent.change(screen.getByLabelText('Avis CNDP simulé'), { target: { value: 'Avis simulé favorable.' } });
    fireEvent.click(screen.getByRole('button', { name: /Enregistrer l’avis simulé/i }));
    await screen.findByText('Exigences de conformité');

    for (const [code, label] of [
      ['RESPONSIBILITY', 'Responsabilité'],
      ['EXPLAINABILITY', 'Explicabilité'],
      ['HUMAN_OVERSIGHT', 'Supervision humaine'],
      ['PRIOR_CERTIFICATION', 'Certification préalable (risque élevé)'],
    ] as const) {
      fireEvent.change(screen.getByRole('combobox', { name: `État : ${label}` }), { target: { value: 'COMPLIANT' } });
      await waitFor(() => expect(updateRequirement).toHaveBeenCalledWith(expect.any(String), AI_ID, code, 'COMPLIANT', undefined));
      await waitFor(() => expect(screen.getByRole('combobox', { name: `État : ${label}` })).toHaveValue('COMPLIANT'));
    }
    const publishButton = await screen.findByRole('button', { name: /Publier au registre/i });
    await waitFor(() => expect(publishButton).toBeEnabled());
    fireEvent.click(publishButton);
    await waitFor(() => expect(publish).toHaveBeenCalledWith(expect.any(String), AI_ID));
    expect(createImpact).toHaveBeenCalledWith(expect.any(String), AI_ID, 'Analyse de risque clinique.');
    expect(saveOpinion).toHaveBeenCalledWith(expect.any(String), AI_ID, 'analysis-1', 'Avis simulé favorable.');
  });

  it('rejects a declaration with a reason', async () => {
    window.sessionStorage.setItem('token', fakeJwt('agent-1', 'AGENT_AGENCE'));
    vi.spyOn(aiGrcApi, 'lookup').mockResolvedValue({ aiId: AI_ID, name: 'Test IA', version: '1.0', organization: 'CHU Test', publicSector: true, riskClass: 'MEDIUM', status: 'REQUIREMENTS_REVIEW', certificationRequired: false, ownerUid: 'researcher-1' });
    vi.spyOn(aiGrcApi, 'classification').mockResolvedValue(classification({ status: 'REQUIREMENTS_REVIEW', riskClass: 'MEDIUM', validated: true }));
    vi.spyOn(aiGrcApi, 'requirements').mockResolvedValue([requirement('RESPONSIBILITY')]);
    vi.spyOn(aiGrcApi, 'listImpactAnalyses').mockResolvedValue([]);
    const reject = vi.spyOn(aiGrcApi, 'reject').mockResolvedValue(undefined);
    renderPage(<AiGrcReviewDetailPage />, `/ai-grc/review/${AI_ID}`);
    fireEvent.change(await screen.findByLabelText('Motif de rejet'), { target: { value: 'Dossier non conforme.' } });
    fireEvent.click(screen.getByRole('button', { name: /Rejeter/i }));
    await waitFor(() => expect(reject).toHaveBeenCalledWith(expect.any(String), AI_ID, 'Dossier non conforme.'));
  });

  it('searches the registry and shows agent statistics', async () => {
    window.sessionStorage.setItem('token', fakeJwt('agent-1', 'AGENT_AGENCE'));
    const searchRegistry = vi.spyOn(aiGrcApi, 'searchRegistry').mockResolvedValue(page([{ aiId: AI_ID, name: 'Test IA', version: '1.0', organization: 'CHU Test', publicSector: true, riskClass: 'HIGH', registeredAt: '2026-12-01T10:00:00Z' }]));
    vi.spyOn(aiGrcApi, 'registryStats').mockResolvedValue({ registeredAis: 1, lowRisk: 0, mediumRisk: 0, highRisk: 1, publicSectorAis: 1 });
    renderPage(<AiGrcRegistryPage />, '/ai-grc/registry');
    await screen.findByText('Test IA');
    expect(await screen.findByText('IA enregistrées')).toBeInTheDocument();
    expect(screen.getByText(/Secteur public/)).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Nom ou organisation'), { target: { value: 'CHU Test' } });
    fireEvent.click(screen.getByRole('button', { name: /Rechercher/i }));
    await waitFor(() => expect(searchRegistry).toHaveBeenLastCalledWith(expect.any(String), 'CHU Test', undefined, 0, 20));
  });

  it('lists notifications and marks the recipient’s notification as read', async () => {
    window.sessionStorage.setItem('token', fakeJwt('researcher-1', 'CHERCHEUR'));
    const notification: AiNotification = { id: 'notification-1', type: 'INCOMPLETE_DECLARATION', aiId: AI_ID, message: 'Déclaration à compléter.', createdAt: '2026-12-01T10:00:00Z', readAt: null };
    const notifications = vi.spyOn(aiGrcApi, 'notifications').mockResolvedValue([notification]);
    const markRead = vi.spyOn(aiGrcApi, 'markNotificationRead').mockResolvedValue({ ...notification, readAt: '2026-12-01T11:00:00Z' });
    renderPage(<AiGrcNotificationsPage />, '/ai-grc/notifications');
    await screen.findByText('Déclaration à compléter.');
    fireEvent.click(screen.getByRole('button', { name: /Marquer comme lue/i }));
    await waitFor(() => expect(markRead).toHaveBeenCalledWith(expect.any(String), notification.id));
    fireEvent.click(screen.getByRole('button', { name: /^Toutes$/i }));
    await waitFor(() => expect(notifications).toHaveBeenLastCalledWith(expect.any(String), false));
  });
});
