import { apiRequest } from '../../../shared/api/httpClient';

const BASE = '/api/v1/ai-grc';

export type RiskClass = 'LOW' | 'MEDIUM' | 'HIGH';
export type AiSystemStatus =
  | 'SUBMITTED'
  | 'INCOMPLETE'
  | 'ABANDONED'
  | 'PRE_CLASSIFIED'
  | 'ASSIGNED'
  | 'CLASSIFIED'
  | 'IMPACT_ANALYSIS'
  | 'REQUIREMENTS_REVIEW'
  | 'REJECTED'
  | 'REGISTERED';

export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
}

export interface DeclarationItem {
  aiId: string;
  name: string | null;
  version: string | null;
  organization: string | null;
  publicSector: boolean;
  status: AiSystemStatus;
  declaredAt: string;
  submittedAt: string | null;
  incompleteDeadline: string | null;
}

export interface DeclarationWriteResponse {
  aiId: string;
  status: AiSystemStatus;
  complete: boolean;
  missingFields: string[];
  incompleteDeadline: string | null;
}

export interface DeclarationPayload {
  name?: string;
  version?: string;
  organization?: string;
  publicSector?: boolean;
  intendedUse?: string;
  trainingDataSource?: string;
  questionnaire?: {
    influencesClinicalDecision?: boolean | null;
    humanOversight?: boolean | null;
    patientImpact?: 'NONE' | 'LOW' | 'SERIOUS' | null;
  };
}

export interface QueueItem {
  aiId: string;
  name: string | null;
  organization: string | null;
  status: AiSystemStatus;
  autoClass: RiskClass | null;
  assignedAgentUid: string | null;
  submittedAt: string | null;
}

export interface AiSystemLookup {
  aiId: string;
  name: string | null;
  version: string | null;
  organization: string | null;
  publicSector: boolean;
  riskClass: RiskClass | null;
  status: AiSystemStatus;
  certificationRequired: boolean;
  ownerUid: string;
}

export interface Classification {
  aiId: string;
  status: AiSystemStatus;
  riskClass?: RiskClass | null;
  autoClass?: RiskClass | null;
  validated: boolean;
  overridden: boolean;
  justification?: string | null;
  validatedByUid?: string | null;
  validatedAt?: string | null;
}

export interface Requirement {
  aiId: string;
  code: 'RESPONSIBILITY' | 'EXPLAINABILITY' | 'HUMAN_OVERSIGHT' | 'PRIOR_CERTIFICATION';
  status: 'PENDING' | 'COMPLIANT' | 'NON_COMPLIANT';
  comment: string | null;
  checkedByUid: string | null;
  checkedAt: string | null;
}

export interface ImpactAnalysis {
  analysisId: string;
  aiId: string;
  content: string;
  cndpOpinion: string | null;
  cndpOpinionAt: string | null;
  createdByUid: string;
  createdAt: string;
}

export interface RegistryItem {
  aiId: string;
  name: string | null;
  version: string | null;
  organization: string | null;
  publicSector: boolean;
  riskClass: RiskClass | null;
  registeredAt: string | null;
}

export interface RegistryStats {
  registeredAis: number;
  lowRisk: number;
  mediumRisk: number;
  highRisk: number;
  publicSectorAis: number;
}

export interface AiNotification {
  id: string;
  type: string;
  aiId: string | null;
  message: string;
  createdAt: string;
  readAt: string | null;
}

function query(params: Record<string, string | number | boolean | undefined>): string {
  const search = new URLSearchParams();
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== '') search.set(key, String(value));
  });
  const suffix = search.toString();
  return suffix ? `?${suffix}` : '';
}

export const aiGrcApi = {
  listMine(token: string, page = 0, size = 20) {
    return apiRequest<PageResponse<DeclarationItem>>(`${BASE}/ai-systems${query({ owner: 'me', page, size })}`, { token });
  },
  createDeclaration(token: string, body: DeclarationPayload) {
    return apiRequest<DeclarationWriteResponse>(`${BASE}/ai-systems`, { method: 'POST', token, body });
  },
  patchDeclaration(token: string, id: string, body: DeclarationPayload) {
    return apiRequest<DeclarationWriteResponse>(`${BASE}/ai-systems/${encodeURIComponent(id)}`, { method: 'PATCH', token, body });
  },
  resubmit(token: string, id: string) {
    return apiRequest<DeclarationWriteResponse>(`${BASE}/ai-systems/${encodeURIComponent(id)}/resubmit`, { method: 'POST', token });
  },
  listQueue(token: string, mine = false, page = 0, size = 20) {
    return apiRequest<PageResponse<QueueItem>>(`${BASE}/ai-systems/queue${query({ mine, page, size })}`, { token });
  },
  lookup(token: string, id: string) {
    return apiRequest<AiSystemLookup>(`${BASE}/ai-systems/${encodeURIComponent(id)}`, { token });
  },
  claim(token: string, id: string) {
    return apiRequest<QueueItem>(`${BASE}/ai-systems/${encodeURIComponent(id)}/claim`, { method: 'POST', token });
  },
  classification(token: string, id: string) {
    return apiRequest<Classification>(`${BASE}/ai-systems/${encodeURIComponent(id)}/risk-classification`, { token });
  },
  validateClassification(token: string, id: string, body: { riskClass: RiskClass; justification?: string }) {
    return apiRequest<Classification>(`${BASE}/ai-systems/${encodeURIComponent(id)}/risk-classification/validate`, { method: 'POST', token, body });
  },
  listImpactAnalyses(token: string, id: string) {
    return apiRequest<ImpactAnalysis[]>(`${BASE}/ai-systems/${encodeURIComponent(id)}/impact-analyses`, { token });
  },
  createImpactAnalysis(token: string, id: string, content: string) {
    return apiRequest<ImpactAnalysis>(`${BASE}/ai-systems/${encodeURIComponent(id)}/impact-analyses`, { method: 'POST', token, body: { content } });
  },
  saveCndpOpinion(token: string, id: string, analysisId: string, opinion: string) {
    return apiRequest<ImpactAnalysis>(`${BASE}/ai-systems/${encodeURIComponent(id)}/impact-analyses/${encodeURIComponent(analysisId)}`, { method: 'PATCH', token, body: { opinion } });
  },
  requirements(token: string, id: string) {
    return apiRequest<Requirement[]>(`${BASE}/ai-systems/${encodeURIComponent(id)}/requirements`, { token });
  },
  updateRequirement(token: string, id: string, code: Requirement['code'], status: Requirement['status'], comment?: string) {
    return apiRequest<Requirement>(`${BASE}/ai-systems/${encodeURIComponent(id)}/requirements/${code}`, { method: 'PATCH', token, body: { status, comment } });
  },
  reject(token: string, id: string, reason: string) {
    return apiRequest<void>(`${BASE}/ai-systems/${encodeURIComponent(id)}/reject`, { method: 'POST', token, body: { reason } });
  },
  publish(token: string, id: string) {
    return apiRequest<void>(`${BASE}/ai-systems/${encodeURIComponent(id)}/publish`, { method: 'POST', token });
  },
  searchRegistry(token: string, q = '', riskClass?: RiskClass, page = 0, size = 20) {
    return apiRequest<PageResponse<RegistryItem>>(`${BASE}/registry${query({ q: q.trim(), riskClass, page, size })}`, { token });
  },
  registryStats(token: string) {
    return apiRequest<RegistryStats>(`${BASE}/registry/stats`, { token });
  },
  notifications(token: string, unread = false) {
    return apiRequest<AiNotification[]>(`${BASE}/notifications${query({ unread })}`, { token });
  },
  markNotificationRead(token: string, id: string) {
    return apiRequest<AiNotification>(`${BASE}/notifications/${encodeURIComponent(id)}/read`, { method: 'POST', token });
  },
};
