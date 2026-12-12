/** Espace du déclarant (RSSI d'un établissement, rôle DECLARANT_HOPITAL). */
import { useRef, useState } from "react";
import { REGISTRE_IA, libelleIa } from "../data";
import {
  GRAVITES,
  GRAVITE_LIBELLE,
  LONGUEURS,
  PIECES_JOINTES,
  STATUT_LIBELLE,
  STATUT_TON,
  TYPES_INCIDENT,
  TYPE_LIBELLE,
  dateCourte,
  delaiQualificationMin,
  nomEtablissement,
  type Gravite,
  type TypeIncident,
  estIdentifiantS1,
} from "../domain";
import { Filters, IncidentTable, PageHead, StatCard, Timeline, filtrer, type FiltresIncidents } from "../layout";
import { useIncident, useStore } from "../store";
import { Badge, Button, Card, Deadline, Field, Icon, SeverityBadge, Status, Text, type IconName } from "../ui";
import { ListeRecommandations } from "./recommandations";

export const TYPE_ICONE: Record<TypeIncident, IconName> = {
  CYBERATTAQUE: "shield",
  RANCONGICIEL: "lock",
  FUITE_DONNEES: "file",
  COMPTE_COMPROMIS: "user",
  INDISPONIBILITE: "server",
  HAMECONNAGE: "mail",
  FAUSSE_ALERTE_PUBLIQUE: "bell",
  INCIDENT_IA: "brain",
  AUTRE: "plus",
};

const useIncidentsEtablissement = () => {
  const s = useStore();
  return s.incidents.filter((i) => i.etablissement_id === s.compte?.etablissement_actif);
};

export function RssiHome() {
  const s = useStore();
  const mes = useIncidentsEtablissement();
  const etab = s.compte?.etablissement_actif;
  const aConfirmer = s.recommandations.filter(
    (r) => r.destinataire_type === "ETABLISSEMENT" && r.etablissement_id === etab && r.statut === "A_FAIRE",
  );
  const ouverts = mes.filter((i) => i.statut !== "CLOS" && i.statut !== "FAUSSE_ALERTE");
  const clos30 = mes.filter((i) => i.statut === "CLOS" && Date.now() - new Date(i.date_declaration).getTime() < 30 * 86400000);
  return (
    <>
      <PageHead
        eyebrow={nomEtablissement(etab).toUpperCase()}
        title={`Bonjour ${s.compte?.nom.split(" ")[0]}`}
        subtitle="Voici la situation de sécurité de votre établissement."
        action={
          <Button icon="plus" onClick={() => s.aller("declarer")}>
            Déclarer un incident
          </Button>
        }
      />
      {aConfirmer.map((r) => (
        <div className="notice notice-amber" key={r.id}>
          <Icon name="alert" />
          <div>
            <Text className="notice-title">Une action du CERT attend votre confirmation</Text>
            <Text>
              « {r.action} » · {r.incident_numero}
            </Text>
          </div>
          <Deadline echeance={r.echeance} prefixe="Échéance : " />
          <Button variant="secondary" onClick={() => s.ouvrirReco(r.id)}>
            Voir l’action
          </Button>
        </div>
      ))}
      <div className="stats-grid three">
        <StatCard label="Incidents ouverts" value={String(ouverts.length)} note="Déclarés ou détectés pour votre établissement" icon="alert" onClick={() => s.aller("mes-incidents")} />
        <StatCard label="Actions à confirmer" value={String(aConfirmer.length)} tone={aConfirmer.length ? "warn" : undefined} note="Recommandations adressées à l’établissement" icon="clock" onClick={() => s.aller("mes-recommandations")} />
        <StatCard label="Clos sur 30 jours" value={String(clos30.length)} note="Avec cause racine et retour d’expérience" icon="check" />
      </div>
      <div className="section-head">
        <h2 className="section-title">Incidents de l’établissement</h2>
        <button type="button" className="text-link" onClick={() => s.aller("mes-incidents")}>
          Voir tous les incidents <Icon name="chevron" size={15} />
        </button>
      </div>
      <Card className="flush">
        <IncidentTable incidents={mes.slice(0, 5)} vue="rssi" onOpen={(n) => s.ouvrirIncident(n)} />
      </Card>
    </>
  );
}

type Fichier = { nom: string; taille_ko: number; fichier?: File };

export function Declarer() {
  const s = useStore();
  const [step, setStep] = useState(1);
  const [tente, setTente] = useState(false);
  const [type, setType] = useState<TypeIncident | "">("");
  const [titre, setTitre] = useState("");
  const [detection, setDetection] = useState("");
  const [perimetre, setPerimetre] = useState("");
  const [description, setDescription] = useState("");
  const [gravite, setGravite] = useState<Gravite>("MOYEN");
  const [iaRecherche, setIaRecherche] = useState("");
  const [iaId, setIaId] = useState("");
  const [fichiers, setFichiers] = useState<Fichier[]>([]);
  const [erreurFichier, setErreurFichier] = useState("");
  const [attestation, setAttestation] = useState(false);
  const input = useRef<HTMLInputElement>(null);

  const detectionDate = detection ? new Date(detection) : null;
  const erreurs: Record<string, string | undefined> = {
    type: !type ? "Choisissez un type d’incident." : undefined,
    titre: !titre.trim() ? "Le titre est obligatoire." : undefined,
    detection: !detectionDate
      ? "La date de détection est obligatoire."
      : detectionDate.getTime() > Date.now()
        ? "La date ne peut pas être dans le futur."
        : undefined,
    perimetre: !perimetre.trim() ? "Indiquez au moins un système ou service touché." : undefined,
    description: !description.trim() ? "La description est obligatoire." : undefined,
    ia:
      type !== "INCIDENT_IA"
        ? undefined
        : !iaId
          ? s.modeReel
            ? "Indiquez l’identifiant de l’IA dans le registre national (S1)."
            : "Sélectionnez l’IA dans le registre national (S1)."
          : s.modeReel && !estIdentifiantS1(iaId)
            ? "Identifiant S1 invalide (format attendu : xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx)."
            : undefined,
    attestation: !attestation ? "Cette attestation est obligatoire." : undefined,
  };
  const champsEtape: Record<number, string[]> = {
    1: ["type"],
    2: ["titre", "detection", "perimetre", "description", "ia"],
    3: [],
    4: ["attestation"],
  };
  const valide = champsEtape[step].every((c) => !erreurs[c]);
  const err = (c: string) => (tente ? erreurs[c] : undefined);
  const ia = s.modeReel ? undefined : REGISTRE_IA.find((x) => x.ia_id === iaId);

  const ajouterFichiers = (liste: FileList | null) => {
    if (!liste) return;
    const nouveaux: Fichier[] = [];
    for (const f of Array.from(liste)) {
      const ext = f.name.split(".").pop()?.toLowerCase() ?? "";
      if (!PIECES_JOINTES.extensions.includes(ext)) {
        setErreurFichier(`« ${f.name} » : format refusé (${PIECES_JOINTES.extensions.join(", ")}).`);
        continue;
      }
      if (f.size > PIECES_JOINTES.tailleMaxMo * 1024 * 1024) {
        setErreurFichier(`« ${f.name} » dépasse ${PIECES_JOINTES.tailleMaxMo} Mo.`);
        continue;
      }
      nouveaux.push({ nom: f.name, taille_ko: Math.max(1, Math.round(f.size / 1024)), fichier: f });
    }
    setFichiers((x) => [...x, ...nouveaux].slice(0, PIECES_JOINTES.nombreMax));
    if (nouveaux.length) setErreurFichier("");
  };

  const suivant = async () => {
    setTente(true);
    if (!valide) {
      s.toast("Complétez les champs obligatoires.", "error");
      return;
    }
    setTente(false);
    if (step < 4) {
      setStep(step + 1);
      return;
    }
    const numero = await s.declarer({
      type: type as TypeIncident,
      titre,
      description,
      date_detection: detectionDate!.toISOString(),
      gravite_estimee: gravite,
      ia_id: type === "INCIDENT_IA" ? iaId : undefined,
      perimetre,
      fichiers,
    });
    if (numero) s.aller("confirmation"); // en cas d'erreur, le formulaire reste rempli
  };

  const titres = [
    "Quel type d’incident souhaitez-vous déclarer ?",
    "Décrivez ce qui s’est passé",
    "Ajoutez les éléments techniques utiles",
    "Vérifiez avant l’envoi",
  ];

  return (
    <>
      <PageHead
        eyebrow={`NOUVELLE DÉCLARATION · ${nomEtablissement(s.compte?.etablissement_actif).toUpperCase()}`}
        title={titres[step - 1]}
        subtitle="Les champs marqués d’un astérisque sont obligatoires. Aucune donnée médicale ni identité de patient."
      />
      <Card className="form-card">
        <ol className="steps" aria-label="Étapes de la déclaration">
          {["Type", "Description", "Pièces jointes", "Récapitulatif"].map((l, i) => (
            <li className={`step ${i + 1 === step ? "current" : ""} ${i + 1 < step ? "done" : ""}`} key={l} aria-current={i + 1 === step ? "step" : undefined}>
              <div className="step-num">{i + 1 < step ? <Icon name="check" size={14} /> : i + 1}</div>
              <span>{l}</span>
              {i < 3 && <i />}
            </li>
          ))}
        </ol>

        {step === 1 && (
          <div className="type-grid" role="radiogroup" aria-label="Type d’incident">
            {TYPES_INCIDENT.map((t) => (
              <button
                type="button"
                role="radio"
                aria-checked={t === type}
                key={t}
                className={`type-option ${t === type ? "selected" : ""}`}
                onClick={() => setType(t)}
              >
                <div>
                  <Icon name={TYPE_ICONE[t]} size={22} />
                </div>
                <span>{TYPE_LIBELLE[t]}</span>
                {t === type && (
                  <i>
                    <Icon name="check" size={13} />
                  </i>
                )}
              </button>
            ))}
            {err("type") && <Text className="error-text span-2">{err("type")}</Text>}
          </div>
        )}

        {step === 2 && (
          <div className="form-grid">
            <div className="span-2">
              <Field label="Titre *" placeholder="Ex. Postes de l’accueil chiffrés" value={titre} onChange={setTitre} maxLength={LONGUEURS.titre} hint="Résumé en une ligne" error={err("titre")} />
            </div>
            <Field label="Date et heure de détection *" type="datetime-local" value={detection} onChange={setDetection} error={err("detection")} />
            <label className="field">
              <span>Gravité estimée *</span>
              <div className="segmented" role="radiogroup" aria-label="Gravité estimée">
                {GRAVITES.map((g) => (
                  <button type="button" role="radio" aria-checked={gravite === g} key={g} className={gravite === g ? `on sev-${g}` : ""} onClick={() => setGravite(g)}>
                    {GRAVITE_LIBELLE[g]}
                  </button>
                ))}
              </div>
              <small className="field-hint">
                Qualification par le CERT sous {gravite === "CRITIQUE" ? "30 min" : "4 h"}.
              </small>
            </label>
            <div className="span-2">
              <Field label="Systèmes ou services touchés *" placeholder="Ex. Imagerie, accueil des urgences" value={perimetre} onChange={setPerimetre} error={err("perimetre")} />
            </div>
            <div className="span-2">
              <Field
                label="Description factuelle *"
                placeholder="Décrivez les faits observés, sans donnée médicale ni nom de patient."
                value={description}
                onChange={setDescription}
                multiline
                maxLength={LONGUEURS.description}
                hint="Faits, heure, impact, mesures déjà prises"
                error={err("description")}
              />
            </div>
            {type === "INCIDENT_IA" && s.modeReel && (
              <div className="span-2">
                <Field
                  label="Identifiant de l’IA dans le registre S1 *"
                  icon="brain"
                  placeholder="ex. 3f2b6c1e-8a4d-4b7e-9c11-0a1b2c3d4e5f"
                  value={iaId}
                  onChange={(v) => setIaId(v.trim())}
                  hint="Identifiant affiché dans la fiche de l’IA du registre national (ms-ai-grc)."
                  error={err("ia")}
                />
              </div>
            )}
            {type === "INCIDENT_IA" && !s.modeReel && (
              <div className="span-2 ai-search">
                <Field label="IA concernée *" icon="search" placeholder="Rechercher dans le registre national (ex. « Rad »)" value={iaRecherche} onChange={(v) => { setIaRecherche(v); setIaId(""); }} error={err("ia")} />
                {iaRecherche.length > 0 && !iaId && (
                  <div className="registry-results">
                    {REGISTRE_IA.filter((x) => `${x.nom} ${x.ia_id}`.toLowerCase().includes(iaRecherche.toLowerCase())).map((x) => (
                      <button type="button" className="registry-result" key={x.ia_id} onClick={() => { setIaId(x.ia_id); setIaRecherche(`${x.nom} v${x.version}`); }}>
                        <div className="brain-box">
                          <Icon name="brain" />
                        </div>
                        <div>
                          <Text className="strong">{x.nom} · v{x.version}</Text>
                          <Text className="muted">Classe de risque {x.classe_risque} · {x.proprietaire}</Text>
                        </div>
                        {x.certificat_id ? (
                          <Badge tone="safe" icon="check">{x.certificat_id}</Badge>
                        ) : (
                          <Badge tone="neutral">Non certifiée par S2</Badge>
                        )}
                      </button>
                    ))}
                  </div>
                )}
                {ia && (
                  <div className="notice notice-blue">
                    <Icon name="brain" />
                    <Text>
                      {ia.certificat_id
                        ? `IA certifiée (${ia.certificat_id}). Si le CERT qualifie l’incident « Grave » ou « Critique », S2 sera notifié automatiquement (M2).`
                        : "IA non certifiée par S2 : pas de notification M2 ; le CERT adressera ses recommandations au groupe propriétaire."}
                    </Text>
                  </div>
                )}
              </div>
            )}
          </div>
        )}

        {step === 3 && (
          <div className="attachments">
            <div
              className="dropzone"
              onDragOver={(e) => e.preventDefault()}
              onDrop={(e) => {
                e.preventDefault();
                ajouterFichiers(e.dataTransfer.files);
              }}
            >
              <Icon name="file" size={30} />
              <Text className="strong">Déposez vos journaux ou captures ici (facultatif)</Text>
              <Text className="muted">
                {PIECES_JOINTES.extensions.join(", ").toUpperCase()} · {PIECES_JOINTES.tailleMaxMo} Mo maximum · {PIECES_JOINTES.nombreMax} fichiers
              </Text>
              <input ref={input} type="file" multiple hidden accept={PIECES_JOINTES.extensions.map((e) => `.${e}`).join(",")} onChange={(e) => ajouterFichiers(e.target.files)} />
              <Button variant="secondary" onClick={() => input.current?.click()}>
                Choisir des fichiers
              </Button>
            </div>
            {erreurFichier && <Text className="error-text">{erreurFichier}</Text>}
            {fichiers.length > 0 && (
              <div className="attachment-list">
                {fichiers.map((f) => (
                  <div className="attachment-line" key={f.nom}>
                    <Icon name="file" />
                    <span>{f.nom}</span>
                    <small>{f.taille_ko} Ko</small>
                    <button type="button" className="icon-link" aria-label={`Retirer ${f.nom}`} onClick={() => setFichiers((x) => x.filter((y) => y.nom !== f.nom))}>
                      <Icon name="trash" size={15} />
                    </button>
                  </div>
                ))}
              </div>
            )}
            <div className="notice notice-blue">
              <Icon name="user" />
              <div>
                <Text className="notice-title">Contact</Text>
                <Text>
                  L’analyste vous contactera via la messagerie de l’incident et l’adresse de votre compte
                  Smart Health ID ({s.compte?.email}). Aucun autre contact n’est demandé.
                </Text>
              </div>
            </div>
            <div className="notice notice-red">
              <Icon name="alert" />
              <div>
                <Text className="notice-title">Protection des données (loi 09-08)</Text>
                <Text>Ne joignez aucune donnée médicale ni aucune identité de patient. Masquez-les sur les captures.</Text>
              </div>
            </div>
          </div>
        )}

        {step === 4 && type && (
          <div className="summary">
            <div className="summary-head">
              <div className="brain-box">
                <Icon name={TYPE_ICONE[type]} />
              </div>
              <div>
                <Text className="summary-title">{titre}</Text>
                <Text className="muted">
                  {TYPE_LIBELLE[type]} · gravité estimée {GRAVITE_LIBELLE[gravite].toLowerCase()} · détecté le {dateCourte(detectionDate!.toISOString())}
                </Text>
              </div>
            </div>
            <dl>
              <div><dt>Établissement</dt><dd>{nomEtablissement(s.compte?.etablissement_actif)} (lu dans le jeton)</dd></div>
              <div><dt>IA concernée</dt><dd>{ia ? `${ia.nom} · ${ia.certificat_id ?? "non certifiée"}` : type === "INCIDENT_IA" ? iaId : "Non applicable"}</dd></div>
              <div><dt>Systèmes touchés</dt><dd>{perimetre}</dd></div>
              <div><dt>Pièces jointes</dt><dd>{fichiers.length ? fichiers.map((f) => f.nom).join(", ") : "Aucune"}</dd></div>
              <div><dt>Délai de qualification</dt><dd>{delaiQualificationMin(gravite) === 30 ? "30 minutes" : "4 heures"}</dd></div>
            </dl>
            <div className="summary-description">
              <Text className="label">DESCRIPTION</Text>
              <Text>{description}</Text>
            </div>
            <label className={`privacy-line ${err("attestation") ? "field-error" : ""}`}>
              <input type="checkbox" checked={attestation} onChange={(e) => setAttestation(e.target.checked)} />
              <Text>Je confirme que cette déclaration ne contient aucune donnée médicale ni identité de patient. *</Text>
            </label>
            {err("attestation") && <Text className="error-text">{err("attestation")}</Text>}
          </div>
        )}

        <div className="form-actions">
          {step > 1 ? (
            <Button variant="secondary" onClick={() => { setTente(false); setStep(step - 1); }}>
              Précédent
            </Button>
          ) : (
            <span />
          )}
          <Button onClick={suivant} icon={step === 4 ? "send" : undefined}>
            {step === 4 ? "Envoyer la déclaration" : "Suivant"}
          </Button>
        </div>
      </Card>
    </>
  );
}

export function Confirmation() {
  const s = useStore();
  const incident = useIncident();
  return (
    <div className="confirmation">
      <div className="success-ring">
        <Icon name="check" size={36} />
      </div>
      <Badge tone="safe">DÉCLARATION TRANSMISE</Badge>
      <h1 className="confirm-title">Votre incident a bien été déclaré</h1>
      <Text className="confirm-copy">Un analyste CERT va examiner et qualifier votre déclaration.</Text>
      <Card className="ticket-card">
        <Text className="label">NUMÉRO D’INCIDENT</Text>
        <Text className="ticket-number">{incident.numero}</Text>
        <div className="ticket-rule" />
        <div className="ticket-row">
          <div>
            <Text className="strong">Qualification sous {incident.gravite === "CRITIQUE" ? "30 min" : "4 h"}</Text>
            <Text className="muted">Échéance : {dateCourte(incident.echeance_qualification)}</Text>
          </div>
          <Deadline echeance={incident.echeance_qualification} />
        </div>
      </Card>
      <div className="head-actions">
        <Button onClick={() => s.ouvrirIncident(incident.numero)}>Suivre cet incident</Button>
        <Button variant="ghost" onClick={() => s.aller("rssi-home")}>
          Retour à l’accueil
        </Button>
      </div>
    </div>
  );
}

export function MesIncidents() {
  const s = useStore();
  const [f, setF] = useState<FiltresIncidents>({ q: "", gravite: "", statut: "" });
  const mes = useIncidentsEtablissement();
  return (
    <>
      <PageHead
        title="Mes incidents"
        subtitle={`Incidents de ${nomEtablissement(s.compte?.etablissement_actif)} : vos déclarations et ceux détectés par les services.`}
        action={
          <Button icon="plus" onClick={() => s.aller("declarer")}>
            Déclarer un incident
          </Button>
        }
      />
      <Filters valeur={f} onChange={setF} />
      <Card className="flush">
        <IncidentTable incidents={filtrer(mes, f)} vue="rssi" onOpen={(n) => s.ouvrirIncident(n)} />
      </Card>
    </>
  );
}

export function IncidentRssi() {
  const s = useStore();
  const incident = useIncident();
  const [message, setMessage] = useState("");
  const input = useRef<HTMLInputElement>(null);
  const recos = s.recommandations.filter(
    (r) => r.incident_numero === incident.numero && r.destinataire_type === "ETABLISSEMENT" && r.etablissement_id === s.compte?.etablissement_actif,
  );
  const termine = incident.statut === "CLOS" || incident.statut === "FAUSSE_ALERTE";
  return (
    <>
      <PageHead
        retour={{ label: "Mes incidents", page: "mes-incidents" }}
        eyebrow={`${incident.numero} · ${TYPE_LIBELLE[incident.type].toUpperCase()}`}
        title={incident.titre}
        subtitle={`${incident.origine === "DECLARATION" ? `Déclaré par ${incident.declarant}` : "Détecté par un service de la plateforme"} le ${dateCourte(incident.date_declaration)}`}
        action={
          <div className="head-badges">
            <SeverityBadge level={incident.gravite} />
            <Status tone={STATUT_TON[incident.statut]}>{STATUT_LIBELLE[incident.statut]}</Status>
          </div>
        }
      />
      <div className="detail-grid">
        <div className="detail-main">
          <Card>
            <div className="incident-summary">
              <div>
                <Text className="label">RÉSUMÉ</Text>
                <Text>{incident.description}</Text>
              </div>
            </div>
            <div className="meta-grid">
              <div><Text>Établissement</Text><strong>{nomEtablissement(incident.etablissement_id)}</strong></div>
              <div><Text>Analyste</Text><strong>{incident.analyste ?? "En attente d’assignation"}</strong></div>
              <div>
                <Text>Qualification</Text>
                {incident.statut === "DECLARE" ? <Deadline echeance={incident.echeance_qualification} /> : <strong>{incident.date_qualification ? dateCourte(incident.date_qualification) : "—"}</strong>}
              </div>
              {incident.ia_id && <div><Text>IA concernée</Text><strong>{libelleIa(incident.ia_id, s.modeReel)}{incident.certificat_id ? ` · ${incident.certificat_id}` : ""}</strong></div>}
              {incident.decisions_s2.length > 0 && (
                <div><Text>Décision de S2</Text><strong>{incident.decisions_s2[incident.decisions_s2.length - 1].decision}</strong></div>
              )}
            </div>
            {incident.statut === "FAUSSE_ALERTE" && (
              <div className="notice notice-blue"><Icon name="shield" /><Text>Classé fausse alerte par le CERT : {incident.justification}</Text></div>
            )}
            {incident.cloture && (
              <div className="notice notice-blue">
                <Icon name="check" />
                <div>
                  <Text className="notice-title">Clôture · cause racine</Text>
                  <Text>{incident.cloture.cause_racine}. Mesures : {incident.cloture.mesures}.</Text>
                </div>
              </div>
            )}
          </Card>
          <Card>
            <div className="section-head">
              <h2 className="section-title">Chronologie</h2>
              <Badge tone="neutral" icon="lock">Immuable · toutes les actions sont tracées</Badge>
            </div>
            <Timeline entrees={incident.historique.filter((h) => !h.interne)} />
          </Card>
        </div>
        <div className="detail-side">
          <Card className="recommend-card">
            <h2 className="section-title">Actions demandées à l’établissement</h2>
            {recos.length === 0 && <Text className="muted">Aucune action demandée pour l’instant. Le CERT recommande, l’établissement applique et confirme.</Text>}
            {recos.map((r) => (
              <button type="button" className="reco-mini" key={r.id} onClick={() => s.ouvrirReco(r.id)}>
                <Status tone={r.statut === "A_FAIRE" ? "amber" : r.statut === "CONFIRMEE" ? "green" : r.statut === "BLOQUEE" ? "red" : "gray"}>
                  {r.statut === "A_FAIRE" ? "Action requise" : r.statut === "CONFIRMEE" ? "Confirmée" : r.statut === "BLOQUEE" ? "Bloquée" : "Annulée"}
                </Status>
                <strong>{r.action}</strong>
                {r.statut === "A_FAIRE" && <Deadline echeance={r.echeance} prefixe="Échéance : " />}
              </button>
            ))}
          </Card>
          <Card>
            <h2 className="section-title">Échanger avec l’analyste</h2>
            <div className="messages">
              {incident.messages.length === 0 && <Text className="muted">Aucun message.</Text>}
              {incident.messages.map((m, k) => (
                <div className={`message ${m.role === "DECLARANT_HOPITAL" ? "mine" : ""}`} key={k}>
                  <div className="avatar small">{m.auteur.split(" ").map((x) => x[0]).join("").slice(0, 2)}</div>
                  <div>
                    <Text className="strong">{m.auteur}</Text>
                    <Text>{m.contenu}</Text>
                    <Text className="message-time">{dateCourte(m.date)}</Text>
                  </div>
                </div>
              ))}
            </div>
            {!termine && (
              <>
                <Field label="Votre message" placeholder="Écrire un message (sans donnée médicale)…" multiline value={message} onChange={setMessage} maxLength={2000} />
                <Button variant="secondary" full icon="send" disabled={!message.trim()} onClick={async () => { if (await s.envoyerMessage(incident.numero, message.trim())) setMessage(""); }}>
                  Envoyer le message
                </Button>
              </>
            )}
          </Card>
          <Card>
            <h2 className="section-title">Pièces jointes</h2>
            {incident.pieces_jointes.map((p) => (
              <div className="attachment-line" key={p.id}>
                <Icon name="file" />
                <span>{p.nom}</span>
                <small>{p.taille_ko} Ko</small>
              </div>
            ))}
            {!termine && (
              <>
                <input ref={input} type="file" hidden multiple onChange={(e) => e.target.files && s.ajouterPJ(incident.numero, Array.from(e.target.files).map((f) => ({ nom: f.name, taille_ko: Math.round(f.size / 1024), fichier: f })))} />
                <Button variant="ghost" icon="plus" onClick={() => input.current?.click()}>
                  Ajouter un fichier
                </Button>
              </>
            )}
          </Card>
        </div>
      </div>
    </>
  );
}

export function RecommandationsRecues() {
  const s = useStore();
  return (
    <>
      <PageHead
        eyebrow={nomEtablissement(s.compte?.etablissement_actif).toUpperCase()}
        title="Recommandations reçues"
        subtitle="Actions que le CERT demande à votre établissement. Appliquez-les puis confirmez, ou signalez un blocage."
      />
      <ListeRecommandations
        recos={s.recommandations.filter((r) => r.destinataire_type === "ETABLISSEMENT" && r.etablissement_id === s.compte?.etablissement_actif)}
      />
    </>
  );
}

