#!/usr/bin/env bash
# Creates the test accounts asked by G4 (S3 ms-macert-soc), G3 (ms-recherche), the G5/G4 demo doctor,
# and G1's security referent (G1-8), on a running platform, through the API,
# with the back-office client (scope comptes.gestion). Run it once after the deployment.
#
# Usage (from the repository root):
#   scripts/create-test-accounts.sh http://<gateway>:8080
# The back-office secret is read from ms-identite-ins/.env (DEV_BACKOFFICE_CLIENT_SECRET), or from
# the environment variable of the same name. Safe to run again: an existing account is reported, not duplicated.
#
# These users log in with their CIN + a code sent to their e-mail: SMTP must be set in
# ms-identite-ins/.env, otherwise the codes only appear in `docker logs ms-identite-ins`.
#
# The G5/G4 demo doctor (CIN D900001, CHU-RAB-01) is created only if DEMO_DOCTOR_EMAIL is set, e.g.
#   DEMO_DOCTOR_EMAIL=someone@example.com scripts/create-test-accounts.sh http://<gateway>:8080
# Its INPE is printed: send it to G4 so their demo record (INS-0000000001) uses it.
set -euo pipefail

BASE="${1:-}"
[ -n "$BASE" ] || { echo "Usage: $0 http://<gateway>:8080" >&2; exit 1; }
BASE="${BASE%/}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"

ENV_FILE="$ROOT/ms-identite-ins/.env"
env_value() { [ -f "$ENV_FILE" ] && grep -E "^$1=" "$ENV_FILE" | tail -1 | cut -d= -f2- || true; }
CLIENT_ID="${DEV_BACKOFFICE_CLIENT_ID:-$(env_value DEV_BACKOFFICE_CLIENT_ID)}"; CLIENT_ID="${CLIENT_ID:-platform-backoffice}"
SECRET="${DEV_BACKOFFICE_CLIENT_SECRET:-$(env_value DEV_BACKOFFICE_CLIENT_SECRET)}"
[ -n "$SECRET" ] || { echo "DEV_BACKOFFICE_CLIENT_SECRET not found (ms-identite-ins/.env or environment)" >&2; exit 1; }

# client_secret_basic: id and secret are URL-decoded by the server (RFC 6749 2.3.1), so encode them
# first, or a "+" in the secret becomes a space and the token request fails with invalid_client.
urlencode() { local s="$1" out="" c i; for ((i = 0; i < ${#s}; i++)); do c="${s:i:1}"
  case "$c" in [a-zA-Z0-9.~_-]) out+="$c" ;; *) printf -v c '%%%02X' "'$c"; out+="$c" ;; esac; done; printf '%s' "$out"; }
TOKEN_JSON="$(curl -s -u "$(urlencode "$CLIENT_ID"):$(urlencode "$SECRET")" -d grant_type=client_credentials -d scope=comptes.gestion "$BASE/oauth2/token")"
TOKEN="$(printf '%s' "$TOKEN_JSON" | sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p')"
[ -n "$TOKEN" ] || { echo "Could not get a back-office token from $BASE/oauth2/token: $TOKEN_JSON" >&2; exit 1; }

# create <label> <endpoint> <cin> <json>
create() {
  local label="$1" endpoint="$2" cin="$3" json="$4" out code body id inpe
  out="$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/ins/comptes/$endpoint" \
        -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d "$json")"
  code="${out##*$'\n'}"; body="${out%$'\n'*}"
  id="$(printf '%s' "$body" | sed -n 's/.*"compte":{"id":\([0-9]*\).*/\1/p' | head -1)"   # accounts with a role table
  [ -n "$id" ] || id="$(printf '%s' "$body" | sed -n 's/^{"id":\([0-9]*\).*/\1/p')"          # plain accounts
  if [ "$code" = 201 ]; then
    inpe="$(printf '%s' "$body" | sed -n 's/.*"inpe":"\([^"]*\)".*/\1/p')"   # MEDECIN / PHARMACIEN only
    echo "  created  $label  CIN $cin  (uid $id${inpe:+, INPE $inpe})"
  elif [ "$code" = 409 ] && printf '%s' "$body" | grep -qE 'ROLE_DEJA_ATTRIBUE|IDENTIFIANT_DEJA_UTILISE'; then
    # role already given, or this account's matricule (derived from its CIN) already taken: created before
    echo "  exists   $label  CIN $cin  (created by an earlier run)"
  else
    echo "  FAILED   $label  CIN $cin  HTTP $code: $body" >&2; FAILED=1
  fi
}

FAILED=0
echo "Creating test accounts on $BASE"

create "ANALYSTE_CERT 1" analystes-cert T900101 '{
  "compte": {"nom": "Analyste1", "prenom": "Test S3", "cin": "T900101", "email": "achrafes764@gmail.com"},
  "matricule_cert": "CERT-T900101", "equipe_affectation": "TRIAGE"}'

create "ANALYSTE_CERT 2" analystes-cert T900102 '{
  "compte": {"nom": "Analyste2", "prenom": "Test S3", "cin": "T900102", "email": "achrafes201918@gmail.com"},
  "matricule_cert": "CERT-T900102", "equipe_affectation": "FORENSIC"}'

create "DECLARANT_HOPITAL" declarants-hopital T900103 '{
  "compte": {"nom": "Declarant", "prenom": "Test S3", "cin": "T900103", "email": "achrafes283@gmail.com"},
  "matricule_professionnel": "RSSI-T900103",
  "affectations": [{"etablissement_id": "CHU-RAB-01", "service_affectation": "RSSI"},
                   {"etablissement_id": "CHU-FES-01", "service_affectation": "RSSI"}]}'

create "AGENT_AGENCE" agents-agence T900104 '{
  "compte": {"nom": "Agent", "prenom": "Test S3", "cin": "T900104", "email": "achrafes125432160@gmail.com"},
  "matricule_agence": "AG-T900104", "unite_affectation": "AI_GRC"}'

echo "ms-recherche test accounts (G3): one account per role, so each role can be tested on its own"
create "CHERCHEUR (Douae Moeniss)" chercheurs R900001 '{
  "nom": "Moeniss", "prenom": "Douae", "cin": "R900001", "email": "douae.moeniss@gmail.com"}'
create "COMITE_RECHERCHE (Douae Moeniss)" membres-comite-recherche R900002 '{
  "nom": "Moeniss", "prenom": "Douae", "cin": "R900002", "email": "moeniss.douae@etu.uae.ac.ma"}'

echo "G5/G4 demo doctor: one affectation (CHU-RAB-01), so etablissement_actif = CHU-RAB-01 without etablissement_id"
DEMO_DOCTOR_EMAIL="${DEMO_DOCTOR_EMAIL:-}"
if [ -n "$DEMO_DOCTOR_EMAIL" ]; then
  create "MEDECIN demo G5/G4" medecins D900001 '{
  "compte": {"nom": "Demo", "prenom": "Medecin", "cin": "D900001", "email": "'"$DEMO_DOCTOR_EMAIL"'"},
  "specialite": "Médecine interne",
  "affectations": [{"etablissement_id": "CHU-RAB-01", "service_affectation": "Médecine interne"}]}'
else
  echo "  skipped  MEDECIN demo G5/G4  CIN D900001  (set DEMO_DOCTOR_EMAIL to create it)"
fi

echo "G1 security referent (G1-8): send the uid printed below to G4 (S3)"
create "G1 referent (AGENT_AMO)" agents-amo G100001 '{
  "nom": "Nyirenda", "prenom": "Amos", "cin": "G100001", "email": "nyirendaamos22@gmail.com"}'

[ "$FAILED" = 0 ] && echo "Done." || { echo "Some accounts failed (see above)." >&2; exit 1; }
