interface StatusBadgeProps {
  status: string;
}

const GREEN = new Set(['CERTIFIED', 'MAINTAINED', 'FINALIZED', 'COMPLETED', 'REGISTERED', 'ACQUITTE']);
const ORANGE = new Set(['SUSPENDED', 'COMPLEMENT_REQUESTED', 'CONFIRMED', 'MEDIUM', 'EN_ATTENTE', 'PRE_CLASSIFIED', 'INCOMPLETE']);
const RED = new Set(['REJECTED', 'EXPIRED', 'WITHDRAWN', 'FAILED', 'HIGH', 'ECHEC', 'ABANDONED']);
const BLUE = new Set([
  'DRAFT',
  'SUBMITTED',
  'ASSIGNED',
  'CLASSIFIED',
  'IMPACT_ANALYSIS',
  'REQUIREMENTS_REVIEW',
  'UNDER_REVIEW',
  'IN_EVALUATION',
  'EVALUATED',
  'PLANNED',
  'RUNNING',
  'OPEN',
  'LOW',
  'INITIAL',
  'RECERTIFICATION',
]);

/** Display labels in French; the API code stays available as a tooltip. */
const LABELS: Record<string, string> = {
  DRAFT: 'Brouillon',
  SUBMITTED: 'Soumis',
  UNDER_REVIEW: 'En instruction',
  COMPLEMENT_REQUESTED: 'Complément demandé',
  IN_EVALUATION: 'En évaluation',
  EVALUATED: 'Évalué',
  CERTIFIED: 'Certifié',
  REJECTED: 'Refusé',
  WITHDRAWN: 'Retiré',
  EXPIRED: 'Expiré',
  SUSPENDED: 'Suspendu',
  PLANNED: 'Planifiée',
  RUNNING: 'En cours',
  COMPLETED: 'Calculée',
  FAILED: 'En échec',
  FINALIZED: 'Finalisée',
  OPEN: 'Ouvert',
  CONFIRMED: 'Suspension confirmée',
  MAINTAINED: 'Certification maintenue',
  LOW: 'Risque faible',
  MEDIUM: 'Risque modéré',
  HIGH: 'Risque élevé',
  INITIAL: 'Initiale',
  RECERTIFICATION: 'Recertification',
  REGISTERED: 'Enregistré',
  PRE_CLASSIFIED: 'Pré-classé',
  INCOMPLETE: 'À compléter',
  ASSIGNED: 'Réclamé par un agent',
  CLASSIFIED: 'Classe validée',
  IMPACT_ANALYSIS: 'Analyse d’impact',
  REQUIREMENTS_REVIEW: 'Vérification des exigences',
  INCOMPLETE_DECLARATION: 'Déclaration incomplète',
  CERTIFICATION_INVITATION: 'Invitation à la certification',
  EN_ATTENTE: 'En attente',
  ACQUITTE: 'Acquitté',
  ECHEC: 'Échec',
  MANUAL: 'Manuelle',
  AUTOMATED: 'Automatisée',
};

export function statusLabel(status: string): string {
  return LABELS[status.toUpperCase()] ?? status;
}

export function StatusBadge({ status }: StatusBadgeProps) {
  const normalized = status.toUpperCase();
  const variant = GREEN.has(normalized)
    ? 'badge-success'
    : ORANGE.has(normalized)
      ? 'badge-warning'
      : RED.has(normalized)
        ? 'badge-danger'
        : BLUE.has(normalized)
          ? 'badge-info'
          : 'badge-neutral';

  return (
    <span className={`badge ${variant}`} title={status}>
      {statusLabel(status)}
    </span>
  );
}
