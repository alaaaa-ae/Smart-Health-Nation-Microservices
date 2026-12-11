import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { Play, RefreshCw, RotateCcw, ShieldAlert } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useAuth } from '../../../shared/auth/AuthContext';
import { StatusBadge } from '../../../shared/layout/StatusBadge';
import { s2Api } from '../api/s2Api';
import type {
  PageResponse,
  ResolutionOutcome,
  SuspensionCaseItem,
  SuspensionStatus,
} from '../types';
import { describeApiError, formatDateTime } from '../utils/formatters';

const PAGE_SIZE = 10;

export function SuspensionCasesPage() {
  const { token } = useAuth();

  const [statusFilter, setStatusFilter] = useState<SuspensionStatus | ''>('');
  const [page, setPage] = useState(0);
  const [casesPage, setCasesPage] = useState<PageResponse<SuspensionCaseItem> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [selectedCase, setSelectedCase] = useState<SuspensionCaseItem | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);

  const [outcome, setOutcome] = useState<ResolutionOutcome>('CONFIRMED');
  const [justification, setJustification] = useState('');
  const [resolving, setResolving] = useState(false);
  const [retryingS3, setRetryingS3] = useState(false);
  const [recertifying, setRecertifying] = useState(false);

  const [actionError, setActionError] = useState<string | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);
  const [recertDossierId, setRecertDossierId] = useState<string | null>(null);

  const loadList = useCallback(async () => {
    if (!token) return;
    setLoading(true);
    setError(null);
    try {
      const res = await s2Api.listSuspensionCases(
        { status: statusFilter, page, size: PAGE_SIZE },
        token,
      );
      setCasesPage(res);
    } catch (err) {
      setError(describeApiError(err, 'Impossible de charger les cas de suspension.'));
    } finally {
      setLoading(false);
    }
  }, [token, statusFilter, page]);

  useEffect(() => {
    void loadList();
  }, [loadList]);

  const loadDetail = useCallback(
    async (caseId: string) => {
      if (!token) return;
      setSelectedId(caseId);
      setDetailLoading(true);
      setDetailError(null);
      setRecertDossierId(null);
      try {
        const detail = await s2Api.getSuspensionCase(caseId, token);
        setSelectedCase(detail);
      } catch (err) {
        setDetailError(describeApiError(err, 'Impossible de charger ce cas de suspension.'));
      } finally {
        setDetailLoading(false);
      }
    },
    [token],
  );

  async function handleResolve(e: FormEvent) {
    e.preventDefault();
    if (!token || !selectedCase || !justification.trim()) return;
    setActionError(null);
    setActionSuccess(null);
    setResolving(true);
    try {
      const updated = await s2Api.resolveSuspensionCase(
        selectedCase.id,
        { outcome, justification },
        token,
      );
      setSelectedCase(updated);
      setJustification('');
      setActionSuccess(
        `Cas ${updated.referenceS2} résolu (${updated.status}) — la décision sera transmise au MACERT.`,
      );
      await loadList();
    } catch (err) {
      setActionError(describeApiError(err, 'Impossible de résoudre ce cas de suspension.'));
    } finally {
      setResolving(false);
    }
  }

  async function handleRetryS3() {
    if (!token || !selectedCase) return;
    setActionError(null);
    setActionSuccess(null);
    setRetryingS3(true);
    try {
      const res = await s2Api.retrySuspensionS3Deliveries(selectedCase.id, token);
      setActionSuccess(`${res.requeued} transmission(s) relancée(s).`);
      await loadDetail(selectedCase.id);
    } catch (err) {
      setActionError(describeApiError(err, 'Impossible de relancer les transmissions.'));
    } finally {
      setRetryingS3(false);
    }
  }

  async function handleStartRecertification() {
    if (!token || !selectedCase) return;
    setActionError(null);
    setActionSuccess(null);
    setRecertifying(true);
    try {
      const dossier = await s2Api.startRecertification(selectedCase.aiId, token);
      setRecertDossierId(dossier.id);
      setActionSuccess(`Nouveau dossier de recertification ouvert pour ${selectedCase.aiId}.`);
    } catch (err) {
      setActionError(describeApiError(err, 'Impossible de démarrer la recertification.'));
    } finally {
      setRecertifying(false);
    }
  }

  const items = casesPage?.content ?? [];
  const total = casesPage?.totalElements ?? 0;
  const totalPages = Math.max(1, Math.ceil(total / PAGE_SIZE));
  const hasFailedDelivery = Boolean(selectedCase?.s3Deliveries?.some((d) => d.status === 'ECHEC'));

  return (
    <div className="stack">
      <div className="page-header">
        <div>
          <h1>Incidents et suspensions</h1>
          <p className="page-subtitle">
            Incidents graves signalés par le MACERT sur des IA certifiées : examen par le comité, décision de maintien ou de suspension, et suivi des transmissions.
          </p>
        </div>
        <button type="button" className="btn" onClick={() => void loadList()} disabled={loading}>
          <RefreshCw size={15} />
          Actualiser
        </button>
      </div>

      {actionError && <div className="error-banner" style={{ marginBottom: 0 }}>{actionError}</div>}
      {actionSuccess && (
        <div className="success-banner" style={{ marginBottom: 0 }}>
          {actionSuccess}{' '}
          {recertDossierId && (
            <Link to={`/certification/dossiers/${recertDossierId}`} style={{ fontWeight: 700 }}>
              Ouvrir le dossier de recertification
            </Link>
          )}
        </div>
      )}

      <section className="card">
        <div className="toolbar">
          <div className="field">
            <label htmlFor="susp-status">Statut du cas</label>
            <select
              id="susp-status"
              className="select-input"
              value={statusFilter}
              onChange={(e) => {
                setPage(0);
                setStatusFilter(e.target.value as SuspensionStatus | '');
              }}
            >
              <option value="">Tous</option>
              <option value="OPEN">À examiner</option>
              <option value="CONFIRMED">Suspension confirmée</option>
              <option value="MAINTAINED">Certification maintenue</option>
            </select>
          </div>
        </div>

        {error && <div className="error-banner">{error}</div>}

        {loading && !casesPage ? (
          <div className="empty-state">Chargement des cas de suspension...</div>
        ) : items.length === 0 ? (
          <div className="empty-state">Aucun cas de suspension enregistré.</div>
        ) : (
          <>
            <div className="table-wrap">
              <table className="table">
                <thead>
                  <tr>
                    <th>Référence S2</th>
                    <th>IA / Certificat</th>
                    <th>Incident</th>
                    <th>Gravité</th>
                    <th>Statut</th>
                    <th>Reçu le</th>
                    <th>Action</th>
                  </tr>
                </thead>
                <tbody>
                  {items.map((item) => (
                    <tr
                      key={item.id}
                      className="clickable-row"
                      onClick={() => void loadDetail(item.id)}
                      style={selectedId === item.id ? { background: 'var(--mint-soft)' } : undefined}
                    >
                      <td>
                        <code>{item.referenceS2}</code>
                      </td>
                      <td>
                        <code>{item.aiId}</code>
                        {item.certificateNumber && (
                          <div style={{ fontSize: '0.76rem', color: 'var(--text-muted)' }}>
                            {item.certificateNumber}
                          </div>
                        )}
                      </td>
                      <td>
                        <code>{item.incidentId}</code>
                      </td>
                      <td>{item.severity ?? '—'}</td>
                      <td>
                        <StatusBadge status={item.status} />
                      </td>
                      <td>{formatDateTime(item.receivedAt)}</td>
                      <td>
                        <button
                          type="button"
                          className={`btn btn-sm ${selectedId === item.id ? 'btn-primary' : ''}`}
                          onClick={(e) => {
                            e.stopPropagation();
                            void loadDetail(item.id);
                          }}
                        >
                          Inspecter
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>

            <div className="pagination">
              <span>
                {total} cas · Page {page + 1} / {totalPages}
              </span>
              <div style={{ display: 'flex', gap: '0.5rem' }}>
                <button
                  type="button"
                  className="btn btn-sm"
                  disabled={page <= 0 || loading}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                >
                  Précédent
                </button>
                <button
                  type="button"
                  className="btn btn-sm"
                  disabled={page + 1 >= totalPages || loading}
                  onClick={() => setPage((p) => p + 1)}
                >
                  Suivant
                </button>
              </div>
            </div>
          </>
        )}
      </section>

      {selectedId && (
        <section className="card stack">
          {detailLoading && !selectedCase ? (
            <div className="empty-state">Chargement du détail du cas...</div>
          ) : detailError ? (
            <div className="error-banner" style={{ marginBottom: 0 }}>{detailError}</div>
          ) : selectedCase ? (
            <>
              <div className="page-header" style={{ marginBottom: 0 }}>
                <div>
                  <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', flexWrap: 'wrap' }}>
                    <ShieldAlert size={18} color="var(--teal)" />
                    <h2 style={{ fontSize: '1.1rem' }}>Cas {selectedCase.referenceS2}</h2>
                    <StatusBadge status={selectedCase.status} />
                    {selectedCase.registryStatus && <StatusBadge status={selectedCase.registryStatus} />}
                  </div>
                  <p className="page-subtitle">
                    Incident <code>{selectedCase.incidentId}</code> · IA <code>{selectedCase.aiId}</code>
                  </p>
                </div>

                {(selectedCase.registryStatus === 'SUSPENDED' || selectedCase.status === 'CONFIRMED') && (
                  <button
                    type="button"
                    className="btn btn-primary"
                    disabled={recertifying}
                    onClick={() => void handleStartRecertification()}
                  >
                    <Play size={15} />
                    {recertifying ? 'Ouverture...' : 'Démarrer une recertification'}
                  </button>
                )}
              </div>

              {selectedCase.summary && (
                <div className="warning-banner" style={{ marginBottom: 0 }}>
                  <strong>Résumé de l&apos;incident :</strong> {selectedCase.summary}
                </div>
              )}

              <div className="kv-list">
                <div>
                  <div className="kv-label">Certificat</div>
                  <div className="kv-value">
                    <code>{selectedCase.certificateNumber ?? '—'}</code>
                  </div>
                </div>
                <div>
                  <div className="kv-label">Gravité</div>
                  <div className="kv-value">{selectedCase.severity ?? '—'}</div>
                </div>
                <div>
                  <div className="kv-label">Établissement</div>
                  <div className="kv-value">{selectedCase.establishmentId ?? '—'}</div>
                </div>
                <div>
                  <div className="kv-label">Classe de risque (S1)</div>
                  <div className="kv-value">{selectedCase.riskClassFromS3 ?? '—'}</div>
                </div>
                <div>
                  <div className="kv-label">Qualifié le</div>
                  <div className="kv-value">{formatDateTime(selectedCase.qualifiedAt)}</div>
                </div>
                <div>
                  <div className="kv-label">Résolu le</div>
                  <div className="kv-value">{formatDateTime(selectedCase.resolvedAt)}</div>
                </div>
              </div>

              {selectedCase.status === 'OPEN' && !selectedCase.alreadySuspended && (
                <form
                  className="stack"
                  style={{ borderTop: '1px solid var(--border)', paddingTop: '1rem' }}
                  onSubmit={handleResolve}
                >
                  <h3 style={{ fontSize: '0.98rem' }}>Résolution du comité</h3>

                  <div className="field" style={{ maxWidth: 420 }}>
                    <label htmlFor="susp-outcome">Décision sur la suspension</label>
                    <select
                      id="susp-outcome"
                      className="select-input"
                      value={outcome}
                      onChange={(e) => setOutcome(e.target.value as ResolutionOutcome)}
                    >
                      <option value="CONFIRMED">
                        CONFIRMED — Confirmer la suspension (recertification requise)
                      </option>
                      <option value="MAINTAINED">
                        MAINTAINED — Lever la suspension (certificat maintenu)
                      </option>
                    </select>
                  </div>

                  <div className="field">
                    <label htmlFor="susp-justif">Justification obligatoire *</label>
                    <textarea
                      id="susp-justif"
                      className="textarea-input"
                      placeholder="Analyse de l'incident et motifs de la décision..."
                      value={justification}
                      onChange={(e) => setJustification(e.target.value)}
                      required
                    />
                  </div>

                  <div>
                    <button
                      type="submit"
                      className="btn btn-primary"
                      disabled={resolving || !justification.trim()}
                    >
                      {resolving ? 'Validation...' : 'Enregistrer la résolution'}
                    </button>
                  </div>
                </form>
              )}

              {selectedCase.s3Deliveries && selectedCase.s3Deliveries.length > 0 && (
                <div className="stack" style={{ borderTop: '1px solid var(--border)', paddingTop: '1rem' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '0.5rem' }}>
                    <h3 style={{ fontSize: '0.98rem' }}>Transmissions au MACERT</h3>
                    {hasFailedDelivery && (
                      <button
                        type="button"
                        className="btn btn-sm btn-primary"
                        disabled={retryingS3}
                        onClick={() => void handleRetryS3()}
                      >
                        <RotateCcw size={14} />
                        {retryingS3 ? 'Relance...' : 'Relancer les envois en échec'}
                      </button>
                    )}
                  </div>

                  <div className="table-wrap">
                    <table className="table">
                      <thead>
                        <tr>
                          <th>Décision S2</th>
                          <th>Statut</th>
                          <th>Tentatives</th>
                          <th>Acquitté le</th>
                          <th>Prochaine tentative</th>
                          <th>Dernière erreur</th>
                        </tr>
                      </thead>
                      <tbody>
                        {selectedCase.s3Deliveries.map((del, idx) => (
                          <tr key={`${del.decision}-${idx}`}>
                            <td>
                              <code>{del.decision}</code>
                            </td>
                            <td>
                              <StatusBadge status={del.status} />
                            </td>
                            <td>{del.attempts}</td>
                            <td>{formatDateTime(del.acknowledgedAt)}</td>
                            <td>{formatDateTime(del.nextAttemptAt)}</td>
                            <td>{del.lastError ?? '—'}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </div>
              )}
            </>
          ) : null}
        </section>
      )}
    </div>
  );
}
