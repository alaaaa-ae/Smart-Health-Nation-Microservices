import React, { useEffect, useMemo, useState } from 'react';
import {
  AlertTriangle,
  Download,
  FileText,
  HeartPulse,
  Pill,
  Stethoscope,
  User,
} from 'lucide-react';
import {
  decodeJwt,
  downloadAttachedFile,
  fetchEverything,
  getStoredToken,
} from '../api/mdpClient';
import type {
  FhirAllergyIntolerance,
  FhirBundle,
  FhirComposition,
  FhirCondition,
  FhirDocumentReference,
  FhirEncounter,
  FhirMedicationDispense,
  FhirMedicationRequest,
  FhirObservation,
  FhirOrganization,
  FhirPatient,
  FhirProcedure,
} from '../types/fhir';

function refId(ref?: string): string | undefined {
  if (!ref) return undefined;
  const idx = ref.indexOf('/');
  return idx >= 0 ? ref.slice(idx + 1) : ref;
}

function formatDate(iso?: string): string {
  if (!iso) return '—';
  const parsed = new Date(iso);
  if (Number.isNaN(parsed.getTime())) return iso;
  return parsed.toLocaleString('fr-FR', { dateStyle: 'medium', timeStyle: 'short' });
}

export const DossierPage: React.FC = () => {
  const token = useMemo(() => getStoredToken() ?? '', []);
  const decoded = useMemo(() => (token ? decodeJwt(token) : null), [token]);
  const patientId = decoded?.ins ?? decoded?.sub ?? '';

  const [bundle, setBundle] = useState<FhirBundle | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [downloadingId, setDownloadingId] = useState<string | null>(null);

  useEffect(() => {
    if (!token || !patientId) {
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    fetchEverything(patientId, token)
      .then((data) => {
        if (!cancelled) setBundle(data);
      })
      .catch((err) => {
        if (!cancelled) {
          setBundle(null);
          setError(err instanceof Error ? err.message : 'Impossible de charger votre dossier.');
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [patientId, token]);

  const parsed = useMemo(() => {
    const resources = (bundle?.entry ?? []).map((e) => e.resource);
    const patient = resources.find((r): r is FhirPatient => r.resourceType === 'Patient');
    const orgs = new Map<string, FhirOrganization>();
    resources
      .filter((r): r is FhirOrganization => r.resourceType === 'Organization')
      .forEach((o) => orgs.set(o.id, o));

    const conditions = resources.filter((r): r is FhirCondition => r.resourceType === 'Condition');
    const allergies = resources.filter(
      (r): r is FhirAllergyIntolerance => r.resourceType === 'AllergyIntolerance'
    );
    const encounters = resources.filter((r): r is FhirEncounter => r.resourceType === 'Encounter');
    const observations = resources.filter((r): r is FhirObservation => r.resourceType === 'Observation');
    const procedures = resources.filter((r): r is FhirProcedure => r.resourceType === 'Procedure');
    const prescriptions = resources.filter(
      (r): r is FhirMedicationRequest => r.resourceType === 'MedicationRequest'
    );
    const dispenses = resources.filter(
      (r): r is FhirMedicationDispense => r.resourceType === 'MedicationDispense'
    );
    const compositions = resources.filter((r): r is FhirComposition => r.resourceType === 'Composition');
    const documents = resources.filter(
      (r): r is FhirDocumentReference => r.resourceType === 'DocumentReference'
    );

    return {
      patient,
      orgs,
      conditions,
      allergies,
      encounters,
      observations,
      procedures,
      prescriptions,
      dispenses,
      compositions,
      documents,
    };
  }, [bundle]);

  const handleDownload = async (doc: FhirDocumentReference) => {
    const attachment = doc.content?.[0]?.attachment;
    if (!attachment?.url || !token) return;
    setDownloadingId(doc.id);
    setError(null);
    try {
      const filename = attachment.url.split('/').pop() || `${doc.id}.bin`;
      // Read again: the token may have been renewed since the page loaded.
      await downloadAttachedFile(attachment.url, getStoredToken() ?? token, filename);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Échec du téléchargement.');
    } finally {
      setDownloadingId(null);
    }
  };

  const patientName = parsed.patient?.name?.[0]
    ? `${parsed.patient.name[0].given?.join(' ') ?? ''} ${parsed.patient.name[0].family ?? ''}`.trim()
    : '—';
  const patientIns =
    parsed.patient?.identifier?.find((i) => i.use === 'official')?.value ?? patientId;

  return (
    <div className="view-container">
      <section className="section-hero">
        <div className="hero-badge">
          <HeartPulse size={12} /> Espace Patient
        </div>
        <h2>Mon Dossier Médical Partagé</h2>
        <p>
          Consultez vos informations personnelles, vos allergies, vos antécédents médicaux, vos
          consultations, vos prescriptions et vos documents médicaux.
        </p>
      </section>

      {!token && (
        <div className="alert alert-error">
          Session non authentifiée. Veuillez accéder à ce portail depuis votre espace citoyen.
        </div>
      )}

      {error && <div className="alert alert-error">{error}</div>}

      <section className="card">
        <div className="card-header">
          <h3 className="card-title">
            <User size={18} /> Identité Patient
          </h3>
          <span className="status-pill">
            {loading ? 'Chargement…' : parsed.patient ? 'Dossier à jour' : 'Indisponible'}
          </span>
        </div>
        {parsed.patient ? (
          <div className="meta-grid">
            <div className="meta-item">
              <div className="meta-label">Nom complet</div>
              <div className="meta-value">{patientName}</div>
            </div>
            <div className="meta-item">
              <div className="meta-label">Identifiant National de Santé (INS)</div>
              <div className="meta-value">
                <code>{patientIns}</code>
              </div>
            </div>
            <div className="meta-item">
              <div className="meta-label">Date de naissance</div>
              <div className="meta-value">{parsed.patient.birthDate ?? '—'}</div>
            </div>
            <div className="meta-item">
              <div className="meta-label">Genre</div>
              <div className="meta-value">{parsed.patient.gender ?? '—'}</div>
            </div>
            <div className="meta-item">
              <div className="meta-label">Adresse</div>
              <div className="meta-value">
                {[parsed.patient.address?.[0]?.line?.[0], parsed.patient.address?.[0]?.city]
                  .filter(Boolean)
                  .join(', ') || '—'}
              </div>
            </div>
          </div>
        ) : (
          <div className="empty-state">
            {loading ? 'Chargement de votre dossier médical…' : 'Aucune donnée disponible.'}
          </div>
        )}
      </section>

      <div className="card-grid">
        <section className="card">
          <div className="card-header">
            <h3 className="card-title">
              <AlertTriangle size={18} /> Allergies ({parsed.allergies.length})
            </h3>
          </div>
          {parsed.allergies.length === 0 ? (
            <div className="empty-state">Aucune allergie enregistrée.</div>
          ) : (
            <div className="item-list">
              {parsed.allergies.map((a) => (
                <div key={a.id} className="item-row">
                  <div>
                    <strong>{a.code?.text ?? 'Allergie'}</strong>
                    <div style={{ fontSize: '0.8rem', color: 'var(--text-muted)' }}>
                      {a.reaction?.[0]?.manifestation?.[0]?.text ?? a.type ?? ''}
                    </div>
                  </div>
                  <span
                    className={`badge ${a.criticality === 'high' ? 'badge-danger' : 'badge-warning'}`}
                  >
                    {a.criticality ?? 'active'}
                  </span>
                </div>
              ))}
            </div>
          )}
        </section>

        <section className="card">
          <div className="card-header">
            <h3 className="card-title">
              <HeartPulse size={18} /> Antécédents &amp; Diagnostics ({parsed.conditions.length})
            </h3>
          </div>
          {parsed.conditions.length === 0 ? (
            <div className="empty-state">Aucune condition enregistrée.</div>
          ) : (
            <div className="item-list">
              {parsed.conditions.map((c) => {
                const cat = c.category?.[0]?.coding?.[0]?.code;
                return (
                  <div key={c.id} className="item-row">
                    <div>
                      <strong>{c.code?.text ?? c.code?.coding?.[0]?.code ?? c.id}</strong>
                      <div style={{ fontSize: '0.8rem', color: 'var(--text-muted)' }}>
                        {c.code?.coding?.[0]?.code ? `Code ${c.code.coding[0].code}` : ''}
                        {c.onsetDateTime ? ` · Depuis ${c.onsetDateTime}` : ''}
                      </div>
                    </div>
                    <span className={`badge ${cat === 'problem-list-item' ? 'badge-info' : 'badge-success'}`}>
                      {cat === 'problem-list-item' ? 'Chronique' : 'Visite'}
                    </span>
                  </div>
                );
              })}
            </div>
          )}
        </section>
      </div>

      <section className="card">
        <div className="card-header">
          <h3 className="card-title">
            <Stethoscope size={18} /> Consultations ({parsed.encounters.length})
          </h3>
        </div>
        {parsed.encounters.length === 0 ? (
          <div className="empty-state">Aucune consultation enregistrée.</div>
        ) : (
          <div className="item-list">
            {parsed.encounters.map((enc) => {
              const org = parsed.orgs.get(refId(enc.serviceProvider?.reference) ?? '');
              const encObs = parsed.observations.filter((o) => refId(o.encounter?.reference) === enc.id);
              const encProcs = parsed.procedures.filter((p) => refId(p.encounter?.reference) === enc.id);
              const encPres = parsed.prescriptions.filter((m) => refId(m.encounter?.reference) === enc.id);
              const encComps = parsed.compositions.filter((c) => refId(c.encounter?.reference) === enc.id);
              const encDocs = parsed.documents.filter((d) =>
                d.context?.encounter?.some((r) => refId(r.reference) === enc.id)
              );

              return (
                <div key={enc.id} className="encounter-card">
                  <div className="card-header" style={{ marginBottom: 0 }}>
                    <div>
                      <strong>{enc.type?.[0]?.text ?? 'Consultation'}</strong>
                      <div style={{ fontSize: '0.84rem', color: 'var(--text-muted)' }}>
                        {org?.name ?? refId(enc.serviceProvider?.reference) ?? 'Établissement'} ·{' '}
                        {formatDate(enc.period?.start)}
                        {enc.reasonCode?.[0]?.text ? ` · Motif : ${enc.reasonCode[0].text}` : ''}
                      </div>
                    </div>
                    <span className="badge badge-info">
                      {enc.class?.code ?? 'AMB'} · {enc.status ?? 'finished'}
                    </span>
                  </div>

                  <div className="encounter-subgrid">
                    <div className="sub-block">
                      <div className="sub-block-title">Observations ({encObs.length})</div>
                      {encObs.length === 0 ? (
                        <div style={{ fontSize: '0.82rem', color: 'var(--text-muted)' }}>Aucune</div>
                      ) : (
                        encObs.map((o) => (
                          <div key={o.id} style={{ fontSize: '0.85rem', marginBottom: '0.25rem' }}>
                            <strong>{o.code?.coding?.[0]?.display ?? o.code?.coding?.[0]?.code}</strong> :{' '}
                            {o.valueQuantity
                              ? `${o.valueQuantity.value} ${o.valueQuantity.unit ?? ''}`
                              : o.valueString ?? '—'}
                          </div>
                        ))
                      )}
                    </div>

                    <div className="sub-block">
                      <div className="sub-block-title">
                        <Pill size={12} style={{ verticalAlign: 'middle' }} /> Prescriptions ({encPres.length})
                      </div>
                      {encPres.length === 0 ? (
                        <div style={{ fontSize: '0.82rem', color: 'var(--text-muted)' }}>Aucune</div>
                      ) : (
                        encPres.map((p) => {
                          const disp = parsed.dispenses.find((d) =>
                            d.authorizingPrescription?.some((r) => refId(r.reference) === p.id)
                          );
                          return (
                            <div key={p.id} style={{ fontSize: '0.85rem', marginBottom: '0.35rem' }}>
                              <strong>{p.medicationCodeableConcept?.text ?? p.id}</strong>
                              {p.dosageInstruction?.[0]?.text ? ` — ${p.dosageInstruction[0].text}` : ''}
                              {disp && (
                                <div style={{ fontSize: '0.78rem', color: 'var(--success)' }}>
                                  Dispensé le {formatDate(disp.whenHandedOver)}
                                </div>
                              )}
                            </div>
                          );
                        })
                      )}
                    </div>

                    <div className="sub-block">
                      <div className="sub-block-title">Actes ({encProcs.length})</div>
                      {encProcs.length === 0 ? (
                        <div style={{ fontSize: '0.82rem', color: 'var(--text-muted)' }}>Aucun</div>
                      ) : (
                        encProcs.map((pr) => (
                          <div key={pr.id} style={{ fontSize: '0.85rem' }}>
                            {pr.code?.text ?? pr.code?.coding?.[0]?.code}
                          </div>
                        ))
                      )}
                    </div>

                    <div className="sub-block">
                      <div className="sub-block-title">
                        <FileText size={12} style={{ verticalAlign: 'middle' }} /> Documents ({encDocs.length})
                      </div>
                      {encDocs.length === 0 ? (
                        <div style={{ fontSize: '0.82rem', color: 'var(--text-muted)' }}>Aucun document</div>
                      ) : (
                        encDocs.map((doc) => (
                          <div
                            key={doc.id}
                            style={{
                              display: 'flex',
                              alignItems: 'center',
                              justifyContent: 'space-between',
                              gap: '0.5rem',
                              marginBottom: '0.35rem',
                            }}
                          >
                            <span style={{ fontSize: '0.83rem' }}>
                              {doc.description ?? doc.type?.coding?.[0]?.code ?? doc.id}
                            </span>
                            <button
                              type="button"
                              className="btn-secondary"
                              disabled={downloadingId === doc.id}
                              onClick={() => handleDownload(doc)}
                            >
                              <Download size={13} />
                              {downloadingId === doc.id ? '…' : 'Télécharger'}
                            </button>
                          </div>
                        ))
                      )}
                    </div>
                  </div>

                  {encComps.map((comp) => (
                    <div key={comp.id} className="sub-block">
                      <div className="sub-block-title">{comp.title ?? 'Compte rendu'}</div>
                      {comp.section?.map((sec, idx) => (
                        <div key={idx} style={{ fontSize: '0.85rem', marginBottom: '0.25rem' }}>
                          <strong>{sec.title} :</strong> <span style={{ whiteSpace: 'pre-wrap' }}>{sec.text?.div ?? ''}</span>
                        </div>
                      ))}
                    </div>
                  ))}
                </div>
              );
            })}
          </div>
        )}
      </section>
    </div>
  );
};
