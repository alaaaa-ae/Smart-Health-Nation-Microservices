"use strict";

const message = document.querySelector("#message");
const details = document.querySelector("#details");
// The invitation token is carried in the fragment so the web server never receives it
// as part of a request URL. Clear it from browser history after validating the link.
const token = location.hash.length > 1 ? location.hash.slice(1) : null;

function showMessage(text) {
  message.textContent = text;
}

function formatDate(value) {
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? "Non disponible" : new Intl.DateTimeFormat("fr-MA", {
    dateStyle: "long", timeStyle: "short", timeZone: "UTC"
  }).format(date) + " UTC";
}

async function loadInvitation() {
  if (!token || !/^[A-Za-z0-9_-]{43}$/.test(token)) {
    showMessage("Ce lien est invalide ou incomplet.");
    return;
  }
  const response = await fetch(`/api/v1/public/consent/${encodeURIComponent(token)}`, {
    cache: "no-store",
    credentials: "same-origin",
    headers: {Accept: "application/json"}
  });
  if (!response.ok) {
    showMessage(response.status === 410 ? "Cette invitation a expiré ou a déjà été utilisée."
      : "Impossible de vérifier cette invitation.");
    return;
  }
  const invitation = await response.json();
  document.querySelector("#doctor").textContent = invitation.requestingDoctorId;
  document.querySelector("#target").textContent = invitation.requestingHospitalId;
  document.querySelector("#source").textContent = invitation.sourceHospitalId;
  document.querySelector("#category").textContent = invitation.documentCategory;
  document.querySelector("#reason").textContent = invitation.reason;
  document.querySelector("#expires").textContent = formatDate(invitation.expiresAt);
  details.hidden = false;
  history.replaceState(null, "", "/consent/index.html");
}

async function submitDecision(accepted) {
  const buttons = [...document.querySelectorAll("button")];
  buttons.forEach(button => { button.disabled = true; });
  try {
    const response = await fetch(`/api/v1/public/consent/${encodeURIComponent(token)}/decision`, {
      method: "POST",
      cache: "no-store",
      credentials: "same-origin",
      headers: {"Content-Type": "application/json", Accept: "application/json"},
      body: JSON.stringify({accepted})
    });
    if (!response.ok) throw new Error(response.status === 410
      ? "Cette invitation a expiré ou a déjà été utilisée."
      : "Votre décision n’a pas pu être enregistrée.");
    const result = await response.json();
    details.hidden = true;
    showMessage(result.status === "AUTHORIZED"
      ? "Votre accord a été enregistré. L’accès temporaire reste soumis aux contrôles du DPI."
      : result.status === "REJECTED"
        ? "Votre refus a été enregistré. Aucun document ne sera partagé."
        : "Cette invitation n’est plus disponible.");
  } catch (error) {
    showMessage(error.message);
    buttons.forEach(button => { button.disabled = false; });
  }
}

document.querySelector("#accept").addEventListener("click", () => submitDecision(true));
document.querySelector("#refuse").addEventListener("click", () => submitDecision(false));
loadInvitation().catch(() => showMessage("Impossible de vérifier cette invitation."));
