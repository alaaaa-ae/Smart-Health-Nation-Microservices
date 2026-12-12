const API_BASE = '/api/reception';
const escapeHtml = value => String(value ?? '').replace(/[&<>"']/g, char => ({'&':'&amp;', '<':'&lt;', '>':'&gt;', '"':'&quot;', "'":'&#39;'}[char]));
const safeId = value => /^\d+$/.test(String(value)) ? String(value) : '';

// Local-only simulation selector: the backend ignores this cookie outside the explicit local profile.
const localHospital = new URLSearchParams(location.search).get('localHospital');
if (['localhost', '127.0.0.1'].includes(location.hostname) && ['HOSP-001', 'CHU-TET-01'].includes(localHospital)) {
    document.cookie = `g5_local_hospital=${localHospital}; Path=/; SameSite=Strict`;
}
const selectedLocalHospital = document.cookie.match(/(?:^|;\s*)g5_local_hospital=(HOSP-001|CHU-TET-01)(?:;|$)/)?.[1];
if (selectedLocalHospital) {
    const pill = document.querySelector('.topbar-actions .pill');
    if (pill) pill.textContent = `Établissement de démonstration : ${selectedLocalHospital}`;
}

const PAGE_META = {
    dashboard: {
        title: 'Tableau de bord',
        subtitle: 'Vue d’ensemble des sorties hospitalières et de la facturation'
    },
    patients: {
        title: 'Recherche patient',
        subtitle: 'Identification administrative par INS et historique des séjours'
    },
    'new-encounter': {
        title: 'Nouvelle prise en charge',
        subtitle: 'Enregistrer une consultation ou une hospitalisation pour un patient'
    },
    discharges: {
        title: 'Sorties à finaliser',
        subtitle: 'Dossiers validés médicalement, facturation et confirmation du départ'
    },
    invoices: {
        title: 'Facturation & PDF',
        subtitle: 'Génération des factures de sortie et téléchargement PDF'
    }
};

const LABELS = {
    PREPARING: 'En préparation médicale',
    WAITING_MEDICAL_VALIDATION: 'Attente validation médecin',
    WAITING_DEPARTURE: 'Prêt pour départ',
    WAITING_PUBLICATION: 'Publication Kafka en attente',
    PUBLISHED: 'Bundle diffusé (ack Kafka)',
    WAITING_G4_SYNC: 'Ancien dossier : publication à reprendre',
    COMPLETED: 'Sortie finalisée',
    CANCELLED: 'Annulé',
    NOT_CREATED: 'Non générée',
    CREATED: 'Facture générée',
    GENERATED: 'Facture générée',
    FAILED: 'Erreur',
    PENDING: 'En attente',
    NOT_APPLICABLE: 'Non applicable',
    REPORT: 'Compte rendu médical',
    PRESCRIPTION: 'Ordonnance de sortie',
    MEDICAL_DECISION: 'Décision médicale',
    INSTRUCTIONS: 'Consignes au patient',
    AMB: 'Consultation',
    IMP: 'Hospitalisation',
    EMER: 'Urgence',
    'in-progress': 'En cours',
    finished: 'Terminée',
    planned: 'Planifiée',
    arrived: 'Arrivée',
    cancelled: 'Annulée',
    LOCAL_ADAPTER: 'Données locales',
    G4_FHIR_API: 'DPI connecté'
};

function labelOf(key) {
    return LABELS[key] || key || '-';
}

function navigateTo(pageName) {
    document.querySelectorAll('.page').forEach(p => p.classList.remove('active'));
    document.querySelectorAll('.nav-item[data-page]').forEach(b => { b.classList.remove('active'); b.removeAttribute('aria-current'); });

    document.getElementById(`page-${pageName}`).classList.add('active');
    const activeBtn = document.querySelector(`.nav-item[data-page="${pageName}"]`);
    if (activeBtn) { activeBtn.classList.add('active'); activeBtn.setAttribute('aria-current', 'page'); }

    document.getElementById('topbar-title').textContent = PAGE_META[pageName].title;
    document.getElementById('topbar-subtitle').textContent = PAGE_META[pageName].subtitle;

    if (pageName === 'dashboard') loadDashboard();
    if (pageName === 'discharges') {
        backToDischargeList();
        loadDischarges();
    }
    if (pageName === 'invoices') loadInvoicesPage();
}

document.querySelectorAll('.nav-item[data-page]').forEach(btn => {
    btn.addEventListener('click', () => navigateTo(btn.dataset.page));
});

let toastTimer;
function showToast(message, type = 'success') {
    const toast = document.getElementById('toast');
    toast.textContent = message;
    toast.className = `toast ${type}`;
    toast.setAttribute('role', type === 'error' ? 'alert' : 'status');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => toast.classList.add('hidden'), 5000);
}

function showLoading(target, message) {
    target.setAttribute('aria-busy', 'true');
    target.innerHTML = '<div class="loading-state" role="status"></div>';
    target.firstElementChild.textContent = message;
}
function showError(target, message) {
    target.removeAttribute('aria-busy');
    target.innerHTML = '<div class="toast error" role="alert"></div>';
    target.firstElementChild.textContent = message || 'Une erreur est survenue. Veuillez réessayer.';
}

async function apiFetch(path, options = {}) {
    const res = await fetch(`${API_BASE}${path}`, {
        headers: { 'Content-Type': 'application/json', ...(options.headers || {}) },
        ...options
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
        throw new Error(data.detail || data.message || `Erreur HTTP ${res.status}`);
    }
    return data;
}

function statusBadge(status) {
    const text = escapeHtml(labelOf(status));
    if (status === 'COMPLETED' || status === 'PUBLISHED' || status === 'WAITING_DEPARTURE' || status === 'CREATED' || status === 'GENERATED' || status === 'NOT_APPLICABLE' || status === 'finished') {
        return `<span class="badge badge-mint">${text}</span>`;
    }
    if (status === 'PREPARING' || status === 'WAITING_MEDICAL_VALIDATION' || status === 'WAITING_PUBLICATION' || status === 'WAITING_G4_SYNC' || status === 'in-progress') {
        return `<span class="badge badge-warn">${text}</span>`;
    }
    return `<span class="badge ${status === 'FAILED' ? 'badge-error' : 'badge-slate'}">${text}</span>`;
}

function stepStatusBadge(status) {
    if (status === 'COMPLETED') {
        return '<span class="badge badge-mint">Validé</span>';
    }
    if (status === 'NOT_APPLICABLE') {
        return '<span class="badge badge-mint">Non applicable</span>';
    }
    return '<span class="badge badge-slate">En attente</span>';
}

async function loadDashboard() {
    const target = document.getElementById('dashboard-table-wrap');
    showLoading(target, 'Chargement des dossiers…');
    try {
        const all = await apiFetch('/discharges');
        const waitingCount = all.filter(d => d.status === 'WAITING_DEPARTURE' || d.status === 'WAITING_PUBLICATION' || d.status === 'WAITING_G4_SYNC').length;
        document.getElementById('kpi-waiting').textContent = waitingCount;
        document.getElementById('kpi-invoiced').textContent = all.filter(d => (d.workflowInvoiceStatus || d.invoiceStatus) === 'CREATED' || d.invoiceStatus === 'GENERATED').length;
        document.getElementById('kpi-completed').textContent = all.filter(d => d.status === 'PUBLISHED' || d.status === 'COMPLETED').length;
        document.getElementById('kpi-preparing').textContent = all.filter(d => d.status === 'PREPARING').length;
        document.getElementById('nav-pending-count').textContent = waitingCount;

        target.innerHTML = renderDischargesTable(all);
        target.removeAttribute('aria-busy');
    } catch (err) {
        showError(target, err.message);
    }
}

function renderDischargesTable(items) {
    if (!items.length) {
        return '<p class="empty-state" role="status">Aucun dossier ne correspond à cette recherche.</p>';
    }
    return `
        <table>
            <thead>
                <tr>
                    <th>Dossier</th>
                    <th>Patient (INS)</th>
                    <th>Séjour</th>
                    <th>Statut</th>
                    <th>Facture</th>
                    <th>Action</th>
                </tr>
            </thead>
            <tbody>
                ${items.map(d => `
                    <tr>
                        <td><strong>#${escapeHtml(d.id)}</strong></td>
                        <td><code>${escapeHtml(d.patientIns)}</code></td>
                        <td><code>${escapeHtml(d.encounterId)}</code></td>
                        <td>${statusBadge(d.status)}</td>
                        <td>${statusBadge(d.workflowInvoiceStatus || d.invoiceStatus)} ${d.invoiceId ? `· <strong>${escapeHtml(d.invoiceId)}</strong>` : ''}</td>
                        <td><button class="btn-ghost" onclick="openDischargeDetail('${safeId(d.id)}')" ${safeId(d.id) ? '' : 'disabled'}>Ouvrir</button></td>
                    </tr>
                `).join('')}
            </tbody>
        </table>
    `;
}

function openDischargeDetail(id) {
    navigateTo('discharges');
    loadDischargeDetails(id);
}

function backToDischargeList() {
    document.getElementById('discharges-list-panel').classList.remove('hidden');
    document.getElementById('discharge-detail-panel').classList.add('hidden');
}

// RECHERCHE PATIENT
function quickSearchIns(ins) {
    document.getElementById('ins-input').value = ins;
    document.getElementById('patient-search-form').dispatchEvent(new Event('submit'));
}

document.getElementById('patient-search-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const ins = document.getElementById('ins-input').value.trim();
    const target = document.getElementById('patient-result');
    showLoading(target, 'Recherche du patient…');
    try {
        const [patient, encounters] = await Promise.all([
            apiFetch(`/patients/${encodeURIComponent(ins)}`),
            apiFetch(`/patients/${encodeURIComponent(ins)}/encounters`)
        ]);
        target.removeAttribute('aria-busy');
        target.innerHTML = `
            <div class="panel">
                <div class="panel-header">
                    <div>
                        <h2>${escapeHtml(patient.prenom)} ${escapeHtml(patient.nom)}</h2>
                        <p class="panel-sub">INS : <code>${escapeHtml(patient.ins)}</code> · Né(e) le ${escapeHtml(patient.birthDate)} · Sexe : ${escapeHtml(patient.gender)}</p>
                    </div>
                    <span class="badge badge-slate">${escapeHtml(labelOf(patient.dataSource))}</span>
                </div>

                <table>
                    <thead>
                        <tr><th>Référence séjour</th><th>Type</th><th>Statut</th><th>Motif</th><th>Médecin</th></tr>
                    </thead>
                    <tbody>
                        ${encounters.length === 0 ? '<tr><td colspan="5">Aucune prise en charge trouvée.</td></tr>' : encounters.map(enc => `
                            <tr>
                                <td><code>${escapeHtml(enc.encounterId)}</code></td>
                                <td>${escapeHtml(labelOf(enc.encounterClass))}</td>
                                <td>${statusBadge(enc.status)}</td>
                                <td>${escapeHtml(enc.motif || '-')}</td>
                                <td>${escapeHtml(enc.doctorName || enc.doctorInpe || '-')}</td>
                            </tr>
                        `).join('')}
                    </tbody>
                </table>
            </div>
        `;
    } catch (err) {
        showError(target, err.message);
    }
});

// NOUVELLE PRISE EN CHARGE
document.getElementById('new-encounter-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const target = document.getElementById('new-encounter-result');
    const submit = e.currentTarget.querySelector('[type=submit]');
    submit.disabled = true;
    showLoading(target, 'Enregistrement de la prise en charge…');
    try {
        const created = await apiFetch('/encounters', {
            method: 'POST',
            body: JSON.stringify({
                patientIns: document.getElementById('enc-ins').value.trim(),
                encounterClass: document.getElementById('enc-class').value,
                doctorInpe: document.getElementById('enc-doctor').value.trim(),
                motif: document.getElementById('enc-motif').value.trim()
            })
        });
        showToast(`Prise en charge ${created.encounterId} enregistrée.`);
        target.removeAttribute('aria-busy');
        target.innerHTML = `
            <div class="sub-box">
                <h3>Prise en charge enregistrée</h3>
                <p>Référence : <code>${escapeHtml(created.encounterId)}</code> · Type : <strong>${escapeHtml(labelOf(created.encounterClass))}</strong> · Statut : ${statusBadge(created.status)}</p>
                <p>Patient : <code>${escapeHtml(created.patientIns)}</code> · Médecin : <code>${escapeHtml(created.doctorInpe)}</code> · Établissement : ${escapeHtml(created.hospitalId)}</p>
            </div>
        `;
    } catch (err) {
        showToast(err.message, 'error');
        showError(target, err.message);
    } finally { submit.disabled = false; }
});

// SORTIES À FINALISER
document.getElementById('status-filter').addEventListener('change', loadDischarges);

async function loadDischarges() {
    const status = document.getElementById('status-filter').value;
    const query = status ? `?status=${encodeURIComponent(status)}` : '';
    const target = document.getElementById('discharges-table-wrap');
    showLoading(target, 'Chargement des sorties…');
    try {
        const items = await apiFetch(`/discharges${query}`);
        target.innerHTML = renderDischargesTable(items);
        target.removeAttribute('aria-busy');
    } catch (err) {
        showError(target, err.message);
    }
}

async function loadDischargeDetails(id) {
    document.getElementById('discharges-list-panel').classList.add('hidden');
    const detailEl = document.getElementById('discharge-detail-panel');
    detailEl.classList.remove('hidden');
    showLoading(detailEl, 'Chargement du dossier…');

    try {
        const d = await apiFetch(`/discharges/${id}`);
        const w = d.workflow;
        const canBill = w.status === 'WAITING_DEPARTURE';
        const canConfirm = w.status === 'WAITING_DEPARTURE';

        detailEl.removeAttribute('aria-busy');
        detailEl.innerHTML = `
            <div class="panel">
                <div class="panel-header">
                    <div>
                        <button class="btn-ghost" onclick="backToDischargeList()">← Retour à la liste</button>
                        <h2 style="margin-top:14px;">Dossier #${escapeHtml(w.id)} — ${escapeHtml(d.patient ? `${d.patient.prenom} ${d.patient.nom}` : w.patientIns)}</h2>
                        <div class="meta-pills">
                            <span class="meta-pill">INS : <strong>${escapeHtml(w.patientIns)}</strong></span>
                            <span class="meta-pill">Séjour : <strong>${escapeHtml(w.encounterId)}</strong></span>
                            <span class="meta-pill">Établissement : <strong>${escapeHtml(w.hospitalId)}</strong></span>
                        </div>
                    </div>
                    <div>${statusBadge(w.status)}</div>
                </div>

                ${!d.dpiContextAvailable ? '<p class="panel-sub" role="status">Contexte DPI indisponible ou incomplet ; les données administratives restent consultables.</p>' : ''}
                <div class="detail-grid">
                    <div class="sub-box">
                        <h3>Validation médicale (lecture seule)</h3>
                        ${d.medicalSteps.map(s => `
                            <div class="step-row">
                                <span class="step-name"><span class="step-dot"></span>${escapeHtml(labelOf(s.stepType))}</span>
                                ${stepStatusBadge(s.status)}
                            </div>
                        `).join('')}
                    </div>

                    <div class="sub-box">
                        <h3>Facture de sortie</h3>
                        ${d.invoice ? `
                            <div style="display:flex;justify-content:space-between;align-items:center;">
                                <strong>${escapeHtml(d.invoice.invoiceNumber)}</strong>
                                ${statusBadge(d.invoice.status)}
                            </div>
                            <div class="invoice-summary-box">
                                <span class="invoice-total-label">Total à régler</span>
                                <span class="invoice-total-amount">${escapeHtml(d.invoice.totalAmount)} ${escapeHtml(d.invoice.currency)}</span>
                            </div>
                            <div style="margin-bottom:12px;">
                                ${d.invoice.lines.map(l => `
                                    <div class="step-row">
                                        <span>${escapeHtml(l.label)} (x${escapeHtml(l.quantity)})</span>
                                        <strong>${escapeHtml(l.lineTotal)} ${escapeHtml(d.invoice.currency)}</strong>
                                    </div>
                                `).join('')}
                            </div>
                            <a class="btn-blue" href="${API_BASE}/discharges/${safeId(w.id)}/invoice/pdf" target="_blank" rel="noopener">
                                Télécharger la facture PDF
                            </a>
                        ` : `
                            <p class="panel-sub" style="margin-bottom:14px;">Aucune facture générée pour ce dossier.</p>
                            <button class="btn-navy" ${canBill && safeId(w.id) ? '' : 'disabled'} onclick="generateInvoice('${safeId(w.id)}')">
                                Générer la facture de sortie
                            </button>
                        `}
                    </div>
                </div>

                <div class="sand-callout">
                    <div>
                        <div class="callout-title">${w.status === 'WAITING_PUBLICATION' || w.status === 'WAITING_G4_SYNC' ? 'Publication du Bundle en attente' : w.status === 'PUBLISHED' ? 'Bundle diffusé sur Kafka' : 'Confirmation du départ effectif'}</div>
                        <div class="callout-desc">
                            ${w.departureConfirmedAt ? `Départ confirmé le ${escapeHtml(new Date(w.departureConfirmedAt).toLocaleString('fr-FR'))} par ${escapeHtml(w.confirmedBy)}. ${w.status === 'PUBLISHED' ? 'PUBLISHED signifie que Kafka a acquitté la diffusion ; cela ne confirme pas un enregistrement dans le DPI G4.' : w.status === 'WAITING_PUBLICATION' || w.status === 'WAITING_G4_SYNC' ? 'La diffusion sera reprise automatiquement. Aucun accusé G4 n’est fourni.' : ''}` : 'Vérifiez la facture et confirmez la sortie physique du patient.'}
                        </div>
                    </div>
                    <button class="btn-navy" ${canConfirm && safeId(w.id) ? '' : 'disabled'} onclick="confirmDeparture('${safeId(w.id)}')">
                        ${w.status === 'WAITING_DEPARTURE' ? 'Confirmer le départ effectif' : 'Départ déjà confirmé'}
                    </button>
                </div>

                <div class="sub-box mt-20">
                    <h3>Historique des actions</h3>
                    ${d.events.length === 0 ? '<p class="panel-sub">Aucune action enregistrée.</p>' : `
                        <table>
                            <thead>
                                <tr><th>Action</th><th>Intervenant</th><th>Détails</th><th>Date</th></tr>
                            </thead>
                            <tbody>
                                ${d.events.map(ev => `
                                    <tr>
                                        <td><strong>${escapeHtml(ev.eventType)}</strong></td>
                                        <td><code>${escapeHtml(ev.actorId || '-')}</code></td>
                                        <td>${escapeHtml(ev.details || '-')}</td>
                                        <td>${escapeHtml(new Date(ev.createdAt).toLocaleString('fr-FR'))}</td>
                                    </tr>
                                `).join('')}
                            </tbody>
                        </table>
                    `}
                </div>
            </div>
        `;
    } catch (err) {
        showError(detailEl, err.message);
        const back = document.createElement('button'); back.className = 'btn-ghost'; back.textContent = 'Retour aux sorties'; back.addEventListener('click', backToDischargeList); detailEl.append(back);
    }
}

let actionPending = false;
async function generateInvoice(dischargeId, stayOnInvoices = false) {
    if (actionPending) return;
    actionPending = true;
    try {
        const inv = await apiFetch(`/discharges/${dischargeId}/invoice`, { method: 'POST', body: '{}' });
        showToast(`Facture ${inv.invoiceNumber} générée (${inv.totalAmount} ${inv.currency}).`);
        if (stayOnInvoices) {
            await loadInvoicesPage();
        } else {
            await loadDischargeDetails(dischargeId);
        }
        loadDashboard();
        loadDischarges();
    } catch (err) {
        showToast(err.message, 'error');
    } finally { actionPending = false; }
}

async function confirmDeparture(dischargeId) {
    if (actionPending || !confirm('Confirmer le départ effectif du patient ?')) return;
    actionPending = true;
    try {
        const res = await apiFetch(`/discharges/${dischargeId}/confirm-departure`, { method: 'POST' });
        showToast(res.message, 'success');
        await loadDischargeDetails(dischargeId);
        loadDashboard();
        loadDischarges();
    } catch (err) {
        showToast(err.message, 'error');
    } finally { actionPending = false; }
}

// FACTURATION & PDF
async function loadInvoicesPage() {
    const unbilledTarget = document.getElementById('unbilled-discharges-wrap');
    const invoicesTarget = document.getElementById('invoices-table-wrap');
    showLoading(unbilledTarget, 'Chargement des dossiers…');
    showLoading(invoicesTarget, 'Chargement des factures…');
    try {
        const [waiting, invoices] = await Promise.all([
            apiFetch('/discharges'),
            apiFetch('/invoices')
        ]);

        const unbilled = waiting.filter(d => ['WAITING_DEPARTURE','WAITING_PUBLICATION','WAITING_G4_SYNC'].includes(d.status) && (d.workflowInvoiceStatus || d.invoiceStatus) !== 'CREATED' && d.invoiceStatus !== 'GENERATED');
        document.getElementById('unbilled-discharges-wrap').innerHTML = unbilled.length === 0
            ? '<p class="panel-sub">Tous les dossiers validés ont déjà une facture.</p>'
            : `<table>
                <thead><tr><th>Dossier</th><th>Patient (INS)</th><th>Séjour</th><th>Action</th></tr></thead>
                <tbody>
                    ${unbilled.map(d => `
                        <tr>
                            <td><strong>#${escapeHtml(d.id)}</strong></td>
                            <td><code>${escapeHtml(d.patientIns)}</code></td>
                            <td><code>${escapeHtml(d.encounterId)}</code></td>
                            <td><button class="btn-navy" onclick="generateInvoice('${safeId(d.id)}', true)" ${safeId(d.id) ? '' : 'disabled'}>Générer la facture</button></td>
                        </tr>
                    `).join('')}
                </tbody>
            </table>`;

        document.getElementById('invoices-table-wrap').innerHTML = invoices.length === 0
            ? '<p class="panel-sub">Aucune facture générée pour le moment.</p>'
            : `<table>
                <thead>
                    <tr><th>N° Facture</th><th>Patient (INS)</th><th>Séjour</th><th>Montant total</th><th>Document PDF</th></tr>
                </thead>
                <tbody>
                    ${invoices.map(inv => `
                        <tr>
                            <td><strong>${escapeHtml(inv.invoiceNumber)}</strong></td>
                            <td><code>${escapeHtml(inv.patientIns)}</code></td>
                            <td><code>${escapeHtml(inv.encounterId)}</code></td>
                            <td><strong>${escapeHtml(inv.totalAmount)} ${escapeHtml(inv.currency)}</strong></td>
                            <td>
                                <a class="btn-blue" href="${API_BASE}/invoices/${safeId(inv.id)}/pdf" target="_blank" rel="noopener">
                                    Télécharger PDF
                                </a>
                            </td>
                        </tr>
                    `).join('')}
                </tbody>
            </table>`;
        unbilledTarget.removeAttribute('aria-busy'); invoicesTarget.removeAttribute('aria-busy');
    } catch (err) {
        showError(unbilledTarget, err.message); showError(invoicesTarget, err.message);
    }
}

navigateTo('dashboard');
