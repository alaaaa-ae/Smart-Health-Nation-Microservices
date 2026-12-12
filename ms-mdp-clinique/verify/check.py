"""End-to-end checks against the g4-verify stack. Dev secrets only.

python -I check.py      Mode A: real ms-identite-ins tokens
python -I check.py m4   Mode B: S3 forensic AuditEvent read, dev-minted tokens
python -I check.py hors Mode C: ACCES_HORS_ETABLISSEMENT queued from real reads, dev-minted tokens
python -I check.py integration
                        Real G1 and real S3 (compose.integration.yml): staff login, both alerts delivered,
                        S3's investigation reading our audit log
python -I check.py topicb
                        G5's discharge sample on Topic B, dev-minted tokens
python -I check.py g5   G5's real discharge service (compose.g5.yml): doctor, reception, Topic B, real tokens
python -I check.py login-setup
                        Setup only, for the browser login rehearsal (login.mjs runs it itself)
python -I check.py selector-setup
                        Setup only, for the check from G1's space selector (selector-login.mjs runs it itself)
"""
import base64
import datetime
import hashlib
import http.cookiejar
import json
import os
import re
import secrets
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

ID = "http://localhost:8001"
MDP = "http://localhost:8012"
S3 = "http://localhost:8011"
DISCHARGE = "http://localhost:8014"   # G5's service, g4-verify-g5 only
GATEWAY = "http://localhost:8080"   # g4-login only
PORTAL = "http://localhost:5174"    # g4-login only
SELECTOR = "http://localhost:5173"  # g4-login with compose.selector.yml
BASE = MDP + "/fhir/v1/mdp"
COMPOSE = ["docker", "compose", "-f", os.path.join(os.path.dirname(os.path.abspath(__file__)), "compose.yml")]
INS = "INS-MA-2026-77120345"   # a G1 seeded identity
CIN = "CD789012"
OTHER = "INS-0000000001"       # our seeded Salma: "somebody else"
KEY = "patient-900/consult-900/bilan-sanguin.pdf"
PDF = b"%PDF-1.4 g4-verify test file\n"
REDIRECT = "http://localhost:3000/callback"
TOPIC_A = "g4.dossier.research-consented"
failures = []


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


jar = http.cookiejar.CookieJar()
browser = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar), NoRedirect)


def call(method, url, token=None, body=None, form=None, basic=None, opener=None, extra=None):
    headers, data = dict(extra or {}), None
    if token:
        headers["Authorization"] = "Bearer " + token
    if basic:
        headers["Authorization"] = "Basic " + base64.b64encode(basic.encode()).decode()
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
    if form is not None:
        headers["Content-Type"], data = "application/x-www-form-urlencoded", urllib.parse.urlencode(form).encode()
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with (opener or urllib.request.build_opener(NoRedirect)).open(request, timeout=30) as response:
            return response.status, response.headers, response.read()
    except urllib.error.HTTPError as error:
        return error.code, error.headers, error.read()


def check(label, ok, detail=""):
    print(("PASS " if ok else "FAIL ") + label + (("  -> " + str(detail)) if detail else ""))
    if not ok:
        failures.append(label)


def compose(*args, stdin=None):
    result = subprocess.run(COMPOSE + list(args), input=stdin, capture_output=True)
    out = result.stdout.decode("utf-8", "replace")
    if result.returncode != 0:
        raise RuntimeError(" ".join(args) + "\n" + out + result.stderr.decode("utf-8", "replace"))
    return out


def mongo(script):
    return compose("exec", "-T", "mongo", "mongosh", "mdp", "--quiet", "--eval", script).strip()


def wait(url):
    for _ in range(90):
        try:
            if call("GET", url)[0] == 200:
                return
        except OSError:
            pass
        time.sleep(2)
    raise RuntimeError("not ready: " + url)


def client_token(client, secret, scope=None):
    form = {"grant_type": "client_credentials"}
    if scope:
        form["scope"] = scope
    status, _, body = call("POST", ID + "/oauth2/token", basic=client + ":" + secret, form=form)
    assert status == 200, (status, body)
    return json.loads(body)["access_token"]


def claims(token):
    part = token.split(".")[1]
    return json.loads(base64.urlsafe_b64decode(part + "=" * (-len(part) % 4)))


def csrf(page):
    found = re.search(rb'name="_csrf"[^>]*value="([^"]+)"', page)
    return {"_csrf": found.group(1).decode()} if found else {}


def local(location):
    parts = urllib.parse.urlsplit(location)
    return ID + parts.path + (("?" + parts.query) if parts.query else "")


def login(cin=CIN, **authorize_extra):
    """The real CIN + one-time code login. The code is read from the identity log."""
    jar.clear()
    verifier = secrets.token_urlsafe(48)
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
    authorize = ID + "/oauth2/authorize?" + urllib.parse.urlencode({
        "response_type": "code", "client_id": "platform-dev-client", "scope": "openid", "redirect_uri": REDIRECT,
        "code_challenge": challenge, "code_challenge_method": "S256", "state": "x", **authorize_extra})
    call("GET", authorize, opener=browser)
    page = call("GET", ID + "/login", opener=browser)[2]
    status, _, body = call("POST", ID + "/login/otp/send", form={"cin": cin, **csrf(page)}, opener=browser)
    assert status == 302, (status, body[:300])
    time.sleep(2)
    codes = re.findall(r"One-time password for \S+ \(account \d+\): (\d+)",
                       compose("logs", "--no-color", "ms-identite-ins"))
    assert codes, "no one-time code in the identity log"
    page = call("GET", ID + "/login/otp", opener=browser)[2]
    status, headers, body = call("POST", ID + "/login/otp", form={"code": codes[-1], **csrf(page)}, opener=browser)
    assert status == 302, (status, body[:300])
    status, headers, body = call("GET", local(headers["Location"]), opener=browser)
    assert status == 302 and headers["Location"].startswith(REDIRECT), (status, headers.get("Location"))
    code = urllib.parse.parse_qs(urllib.parse.urlsplit(headers["Location"]).query)["code"][0]
    status, _, body = call("POST", ID + "/oauth2/token", basic="platform-dev-client:dev-secret", form={
        "grant_type": "authorization_code", "code": code, "redirect_uri": REDIRECT, "code_verifier": verifier})
    assert status == 200, (status, body)
    return json.loads(body)["access_token"]


def stored_consent(patient_id):
    return json.loads(mongo(
        "const c = db.patients.findOne({_id:'%s'}).research_consent;"
        "print(JSON.stringify({granted:c.granted, by:c.updated_by, at:c.updated_at}))" % patient_id))


def topic_a():
    """(number of messages, their keys) on Topic A."""
    out = compose("exec", "-T", "kafka", "/opt/kafka/bin/kafka-get-offsets.sh", "--bootstrap-server",
                  "localhost:9092", "--topic", TOPIC_A)
    return int(out.strip().splitlines()[-1].rsplit(":", 1)[1])


def dispense(identifier, prescription="pres-900"):
    """A G2 sale on Topic C: a durable change of the patient's dossier, as G2 would send it."""
    message = {"resourceType": "MedicationDispense", "identifier": [{"value": identifier}],
               "authorizingPrescription": [{"reference": "MedicationRequest/" + prescription}],
               "performer": [{"actor": {"reference": "Practitioner/INPE000000087"},
                              "onBehalfOf": {"reference": "Organization/PHARM-RAB-012"}}],
               "whenHandedOver": "2026-12-08T10:00:00+01:00", "quantity": {"value": 10},
               "medicationCodeableConcept": {"coding": [{"code": "C08CA01"}], "text": "Amlodipine 5 mg"},
               "daysSupply": {"value": 10}}
    compose("exec", "-T", "kafka", "/opt/kafka/bin/kafka-console-producer.sh", "--bootstrap-server",
            "localhost:9092", "--topic", "g2.dispensation.private.completed", stdin=(json.dumps(message) + "\n").encode())
    for _ in range(30):
        if mongo("print(db.consultations.countDocuments({'prescriptions.dispensations.identifier':'%s'}))"
                 % identifier) == "1":
            time.sleep(4)
            return
        time.sleep(1)
    raise RuntimeError("dispensation not stored: " + identifier)


def seed_patient(backoffice):
    """A real G1 patient account, and our seed patient cloned under its INS (pat-900) with one file."""
    status, _, body = call("POST", ID + "/api/v1/ins/comptes/patients", token=backoffice,
                           body={"ins": INS, "email": "salma.verify@example.ma", "telephone": "+212611111111"})
    check("G1 creates the patient account from the INS", status in (200, 201, 409), (status, body[:200]))
    mongo("""
      db.patients.deleteOne({_id:'pat-900'}); db.consultations.deleteOne({_id:'cons-900'});
      const p = db.patients.findOne({_id:'pat-001'});
      Object.assign(p, {_id:'pat-900', ins:'%s', cin:'%s',
        research_consent:{granted:false, updated_at:new Date('2026-01-01'), updated_by:'patient'}});
      db.patients.insertOne(p);
      const c = db.consultations.findOne({_id:'cons-042'});
      const key = c.patient_id !== undefined ? 'patient_id' : 'patientId';
      c._id = 'cons-900'; c[key] = 'pat-900';
      c.prescriptions = [Object.assign(c.prescriptions[0], {id:'pres-900', dispensations:[]})];
      c.attached_documents = [Object.assign(c.attached_documents[0], {id:'doc-cons900-01', storage_key:'%s'})];
      db.consultations.insertOne(c);
    """ % (INS, CIN, KEY))
    for key in (KEY,):
        compose("exec", "-T", "minio", "sh", "-c",
                "mc alias set s4 http://localhost:9000 minioadmin minioadmin >/dev/null && "
                "mc pipe --attr Content-Type=application/pdf s4/s4-dossiers/" + key, stdin=PDF)


def main():
    wait(ID + "/actuator/health")
    wait(MDP + "/health")

    print("--- setup ---")
    backoffice = client_token("platform-backoffice", "backoffice-secret", "comptes.gestion")
    seed_patient(backoffice)

    patient = login()
    c = claims(patient)
    check("real login: PATIENT token carrying the INS", c.get("roles") == ["PATIENT"] and c.get("ins") == INS,
          {k: c.get(k) for k in ("iss", "aud", "uid", "roles", "ins")})

    print("--- task 2: reads ---")
    status, _, body = call("GET", BASE + "/Patient/%s/$everything" % INS, token=patient)
    types = sorted({e["resource"]["resourceType"] for e in json.loads(body).get("entry", [])}) if status == 200 else []
    check("own $everything = 200", status == 200 and "Patient" in types, (status, types))
    status, headers, body = call("GET", BASE + "/files/" + KEY, token=patient)
    check("own file download = 200 with the right bytes", status == 200 and body == PDF,
          (status, headers.get("Content-Type"), len(body)))

    print("--- task 2: consent ---")
    consent_url = BASE + "/patient/%s/research-consent"
    before = topic_a()
    status, _, body = call("PUT", consent_url % INS, token=patient, body={"granted": True})
    check("consent ON = 200", status == 200 and json.loads(body)["granted"] is True, body.decode())
    stored = stored_consent("pat-900")
    check("Mongo: granted=true, updated_by=patient", stored["granted"] is True and stored["by"] == "patient", stored)
    time.sleep(4)
    check("the toggle itself publishes nothing on Topic A", topic_a() == before, (before, topic_a()))
    dispense("g4-verify-on")
    check("next dossier change IS published on Topic A", topic_a() == before + 1, (before, topic_a()))

    status, _, body = call("PUT", consent_url % INS, token=patient, body={"granted": False})
    check("consent OFF = 200", status == 200 and json.loads(body)["granted"] is False, body.decode())
    stored = stored_consent("pat-900")
    check("Mongo: granted=false", stored["granted"] is False, stored)
    published = topic_a()
    dispense("g4-verify-off")
    check("after OFF a dossier change is NOT published", topic_a() == published, (published, topic_a()))

    status, _, body = call("PUT", consent_url % INS, token=patient, body={"granted": "true"})
    check('granted as the string "true" = 400', status == 400, status)

    print("--- consent read ---")
    for granted in (True, False):
        call("PUT", consent_url % INS, token=patient, body={"granted": granted})
        status, _, body = call("GET", consent_url % INS, token=patient)
        answer, stored = json.loads(body), stored_consent("pat-900")
        check("GET own consent = 200, granted=%s as stored" % granted,
              status == 200 and set(answer) == {"ins", "granted", "updated_at", "updated_by"}
              and answer["ins"] == INS and answer["granted"] is granted and stored["granted"] is granted
              and answer["updated_by"] == stored["by"] and answer["updated_at"][:19] == stored["at"][:19],
              body.decode())
    for label, status, expected in (
            ("another patient's consent", call("GET", consent_url % OTHER, token=patient)[0], 403),
            ("without a token", call("GET", consent_url % INS)[0], 401),
            ("with a machine token", call("GET", consent_url % INS, token=backoffice)[0], 403)):
        check("GET consent: %s = %d" % (label, expected), status == expected, status)
    reads = json.loads(mongo(
        "print(JSON.stringify(db.audit_events.find({scope:'consent.read'}).sort({recorded:1}).toArray()"
        ".map(e => [e.action, e.outcome, e.reason])))"))
    check("consent reads audited as R (2 successes, 2 refusals)",
          reads.count(["R", "0", "patient_self_read"]) == 2 and reads.count(["R", "4", "permission_denied"]) == 2
          and len(reads) == 4, reads)

    print("--- OpenAPI ---")
    status, _, body = call("GET", MDP + "/docs/openapi.json")
    paths = json.loads(body)["paths"] if status == 200 else {}
    operations = paths.get("/fhir/v1/mdp/patient/{ins}/research-consent", {})
    for method, codes in (("get", {"200", "401", "403"}), ("put", {"200", "400", "401", "403", "404"})):
        responses = operations.get(method, {}).get("responses", {})
        check("openapi %s: responses %s with a 200 example" % (method.upper(), sorted(codes)),
              set(responses) == codes
              and "examples" in responses["200"]["content"]["application/json"], sorted(responses))
    request_body = operations.get("put", {}).get("requestBody", {}).get("content", {}).get("application/json", {})
    check("openapi PUT: request body example", "examples" in request_body, request_body.get("examples"))

    print("--- task 2: another patient's dossier ---")
    other_before = stored_consent("pat-001")
    for label, path in (("$everything", "/Patient/%s/$everything" % OTHER), ("Patient", "/Patient/pat-001"),
                        ("file", "/files/patient-001/consult-042/bilan-sanguin.pdf")):
        status = call("GET", BASE + path, token=patient)[0]
        check("other patient's %s = 403" % label, status == 403, status)
    status, _, body = call("PUT", consent_url % OTHER, token=patient, body={"granted": False})
    check("other patient's consent = 403", status == 403, body.decode())
    check("the other consent is untouched", stored_consent("pat-001") == other_before, other_before)
    status = call("PUT", consent_url % INS, body={"granted": True})[0]
    check("consent without a token = 401", status == 401, status)
    status = call("PUT", consent_url % INS, token=backoffice, body={"granted": True})[0]
    check("consent with a machine token = 403", status == 403, status)

    print("--- audit journal (consent) ---")
    events = json.loads(mongo(
        "print(JSON.stringify(db.audit_events.find({scope:'consent.write'}).sort({recorded:1}).toArray()"
        ".map(e => [e.action, e.outcome, e.reason, e.agent.identity, e.agent.role || null,"
        " e.entity.patient_id || e.entity.patientId || null])))"))
    for event in events:
        print("     ", event)
    reasons = [(e[1], e[2]) for e in events]
    check("audited: granted, revoked and two refusals",
          reasons.count(("0", "research_consent_granted")) >= 1 and reasons.count(("0", "research_consent_revoked")) >= 1
          and reasons.count(("4", "permission_denied")) >= 2, len(events))

    print("--- task 3: /stats ---")
    hub = client_token("entrepot-omop", "entrepot-secret", "stats.read")
    c = claims(hub)
    print("      entrepot-omop token:", {k: c.get(k) for k in ("sub", "aud", "scope")})
    status, _, body = call("GET", BASE + "/stats", token=hub)
    check("entrepot-omop (stats.read) = 200", status == 200 and json.loads(body)["source"] == "dpi", body.decode())
    status = call("GET", BASE + "/stats", token=patient)[0]
    check("patient token (no scope) = 403", status == 403, status)
    status = call("GET", BASE + "/stats", token=backoffice)[0]
    check("machine token with another scope = 403", status == 403, status)
    status = call("GET", BASE + "/stats")[0]
    check("no token = 401", status == 401, status)
    status = call("GET", BASE + "/stats", token="not-a-jwt")[0]
    check("garbage token = 401", status == 401, status)

    print()
    print("ALL PASSED" if not failures else "FAILED: %s" % failures)
    sys.exit(1 if failures else 0)


def login_setup():
    """Prepares the g4-login stack (compose.login.yml) for the browser rehearsal, login.mjs."""
    COMPOSE[2:2] = ["-p", "g4-login"]
    COMPOSE.extend(["-f", os.path.join(os.path.dirname(os.path.abspath(__file__)), "compose.login.yml")])
    for url in (ID + "/actuator/health", MDP + "/health", GATEWAY + "/actuator/health/liveness",
                GATEWAY + "/.well-known/openid-configuration", PORTAL + "/"):
        wait(url)
    seed_patient(client_token("platform-backoffice", "backoffice-secret", "comptes.gestion"))
    issuer = json.loads(call("GET", GATEWAY + "/.well-known/openid-configuration")[2])["issuer"]
    check("issuer served through the gateway is its public URL", issuer == "http://gateway.lan:8080", issuer)
    sys.exit(1 if failures else 0)


def discharge_report():
    """A G5 discharge of pat-900's stay on Topic B, so its visit report has the multi-line sections G5's documents give."""
    number = int(time.time())   # a new eventId each run: a repeated one is ignored
    documents = [
        ("report", "Compte rendu médical validé", {"validatedBy": "INPE000000001", "draft": {
            "motif_consultation": "Douleur thoracique à l'effort depuis trois jours, sans irradiation, avec un "
                                  "essoufflement qui cède au repos et une tension élevée mesurée à plusieurs reprises "
                                  "au domicile.",
            "histoire_clinique": "Début il y a trois jours.\nAggravation à la montée des escaliers.\nPas de fièvre.",
            "conclusion_clinique": "Sortie autorisée"}}),
        ("prescription", "Ordonnance de sortie", {"prescriptionRequired": True, "medications": [
            {"medicationName": "Paracétamol", "dose": "1 g", "frequency": "3 par jour", "duration": "5 jours"},
            {"medicationName": "Amlodipine", "dose": "5 mg", "frequency": "1 par jour",
             "instructions": "Le matin, à la même heure"}]}),
        ("instructions", "Consignes de sortie validées", {
            "warningSigns": ["Douleur qui revient au repos", "Essoufflement soudain"], "followUpRequired": True,
            "followUpDate": "2026-12-24"}),
        ("decision", "Décision médicale de sortie validée", {"observations": "Patient stable"}),
    ]
    entries = [
        {"resource": {"resourceType": "Patient", "id": "pat-900", "identifier": [{"value": INS}]}},
        {"resource": {"resourceType": "Encounter", "id": "cons-900", "status": "finished",
                      "class": {"code": "AMB"}, "subject": {"reference": "Patient/pat-900"}}},
    ] + [{"resource": {
        "resourceType": "DocumentReference", "id": "g5-" + kind, "status": "current",
        "type": {"text": title}, "context": {"encounter": [{"reference": "Encounter/cons-900"}]},
        "content": [{"attachment": {"contentType": "application/json", "title": title, "data": base64.b64encode(
            json.dumps(content, ensure_ascii=False).encode("utf-8")).decode()}}]}}
        for kind, title, content in documents]
    finalize({"eventId": "verify-selector-%d" % number, "eventType": "g5.discharge.final-bundle.finalized",
              "schemaVersion": 1, "occurredAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
              "dischargeId": number, "bundle": {"resourceType": "Bundle", "type": "collection", "entry": entries}})
    stored = lambda: mongo("const c = db.consultations.findOne({_id:'cons-900'});"
                           "print(c.compte_rendu ? c.compte_rendu.sections.length : 0)")
    check("the discharge report is stored on the patient's consultation", wait_for(lambda: stored() == "4", 90),
          stored() + " sections")


def selector_setup():
    """login-setup's stack plus G1's space selector (compose.selector.yml), for selector-login.mjs."""
    here = os.path.dirname(os.path.abspath(__file__))
    COMPOSE[2:2] = ["-p", "g4-login"]
    for name in ("compose.login.yml", "compose.selector.yml"):
        COMPOSE.extend(["-f", os.path.join(here, name)])
    for url in (ID + "/actuator/health", MDP + "/health", GATEWAY + "/actuator/health/liveness",
                GATEWAY + "/.well-known/openid-configuration", PORTAL + "/", SELECTOR + "/"):
        wait(url)
    backoffice = client_token("platform-backoffice", "backoffice-secret", "comptes.gestion")
    seed_patient(backoffice)
    # A second G1 identity (CIN AB123456) we hold no dossier for, and a doctor.
    status, _, body = call("POST", ID + "/api/v1/ins/comptes/patients", token=backoffice,
                           body={"ins": "INS-MA-2026-88492014", "email": "youssef.verify@example.ma",
                                 "telephone": "+212622222222"})
    check("G1 creates the patient account we hold no dossier for", status in (200, 201, 409), (status, body[:200]))
    mongo("db.patients.deleteOne({_id:'pat-ins-88492014'})")   # our dev seed holds this one
    ours =mongo("print(db.patients.countDocuments({ins:'INS-MA-2026-88492014'}))")
    check("we hold no dossier for that INS", ours == "0", ours)
    status, _, body = call("POST", ID + "/api/v1/ins/comptes/medecins", token=backoffice, body={
        "compte": {"nom": "Verify", "prenom": "Mehdi", "cin": "MD700001", "email": "mehdi.verify@example.ma"},
        "specialite": "Médecine interne",
        "affectations": [{"etablissement_id": "CHU-RAB-01", "service_affectation": "Médecine interne"}]})
    check("G1 creates the doctor account", status in (201, 409), (status, body[:300]))
    discharge_report()
    sys.exit(1 if failures else 0)


def mint(**claims_wanted):
    status, _, body = call("POST", MDP + "/dev/mint-token", body=claims_wanted)
    assert status == 200, (status, body)
    return json.loads(body)["access_token"]


def forensic():
    """S3's M4 query as ms-macert-soc. G1 has not created that client yet, hence the dev minter."""
    wait(MDP + "/health")
    soc = mint(sub="ms-macert-soc")
    c = claims(soc)
    check("minted token: sub=ms-macert-soc, no uid, roles or scope",
          c.get("sub") == "ms-macert-soc" and not any(c.get(k) for k in ("uid", "roles", "scope")), c)

    # Real events first: a receptionist (uid 501) opens a dossier three times and is refused once.
    desk = mint(uid="501", roles=["RECEPTIONNISTE"], etablissement_actif="CHU-RAB-01")
    for _ in range(3):
        assert call("GET", BASE + "/Patient/pat-001", token=desk)[0] == 200
    assert call("GET", BASE + "/Observation?patient=pat-001", token=desk)[0] == 403
    # Then volume for paging: 450 copies of one of them for uid 777, one second apart.
    mongo("""
      db.audit_events.deleteMany({'agent.identity':'777'});
      const e = db.audit_events.findOne({'agent.identity':'501', outcome:'0'});
      const start = Date.parse('2026-03-01T00:00:00Z');
      db.audit_events.insertMany(Array.from({length:450}, (_, i) => Object.assign({}, e,
        {_id:'aud-m4-' + i, recorded:new Date(start + i * 1000), agent:Object.assign({}, e.agent, {identity:'777'})})));
    """)

    search = BASE + "/AuditEvent"
    window = [("date", "ge2026-01-01"), ("date", "le2030-12-31")]

    def query(params):
        status, _, body = call("GET", search + "?" + urllib.parse.urlencode(params), token=soc)
        return status, json.loads(body) if body else {}

    def next_of(bundle):
        return next((l["url"] for l in bundle.get("link") or [] if l["relation"] == "next"), None)

    status, bundle = query([("agent", "501")] + window)
    resources = [e["resource"] for e in bundle.get("entry") or []]
    check("agent + window = 200 with the 4 real events", status == 200 and bundle.get("total") == 4
          and len(resources) == 4, (status, bundle.get("total"), [r.get("outcome") for r in resources]))
    check("one page only: no next link", next_of(bundle) is None, next_of(bundle))
    print("      sample:", json.dumps(resources[0])[:600] if resources else None)

    for label, params in (
            ("no agent", window), ("blank agent", [("agent", " ")] + window),
            ("no date", [("agent", "777")]), ("lower bound only", [("agent", "777"), window[0]]),
            ("upper bound only", [("agent", "777"), window[1]])):
        status = query(params)[0]
        check("%s = 400" % label, status == 400, status)

    for asked, served in ((None, 50), (200, 200), (1000, 200)):
        status, bundle = query([("agent", "777")] + window + ([("_count", asked)] if asked else []))
        check("_count=%s serves %d of 450" % (asked, served),
              status == 200 and bundle["total"] == 450 and len(bundle["entry"]) == served,
              (status, bundle.get("total"), len(bundle.get("entry") or [])))

    # Follow next as given, to the end. The +01:00 offset must survive the link.
    offset = [("agent", "777"), ("date", "ge2026-03-01T01:00:00+01:00"), ("date", "le2026-12-31T00:00:00+01:00"),
              ("_count", 1000)]
    url, ids, sizes, links = search + "?" + urllib.parse.urlencode(offset), [], [], []
    while url and len(sizes) < 10:
        status, _, body = call("GET", url, token=soc)
        assert status == 200, (status, url, body)
        bundle = json.loads(body)
        sizes.append(len(bundle.get("entry") or []))
        ids += [e["resource"]["id"] for e in bundle.get("entry") or []]
        url = next_of(bundle)
        if url:
            links.append(url)
    check("next links are absolute", bool(links) and all(l.startswith(search + "?") for l in links), links[:1])
    check("following next: pages 200, 200, 50 with no event twice or missing",
          sizes == [200, 200, 50] and len(set(ids)) == 450, (sizes, len(set(ids))))
    status, bundle = query(offset + [("_page", 2)])
    check("_page=2 is the last page (pages start at 0)",
          status == 200 and len(bundle["entry"]) == 50 and next_of(bundle) is None, len(bundle.get("entry") or []))

    request = urllib.request.Request(search + "?" + urllib.parse.urlencode(offset), headers={
        "Authorization": "Bearer " + soc, "X-Forwarded-Proto": "https",
        "X-Forwarded-Host": "gateway.example", "X-Forwarded-Port": "443"})
    with urllib.request.urlopen(request, timeout=30) as response:
        link = next_of(json.loads(response.read()))
    check("behind a proxy, next uses X-Forwarded-*",
          link.startswith("https://gateway.example") and "/fhir/v1/mdp/AuditEvent?" in link, link)

    for path in ("/Patient?identifier=" + OTHER, "/Patient/pat-001", "/Patient/pat-001/$everything",
                 "/Encounter?patient=pat-001", "/Encounter/cons-042", "/Observation?patient=pat-001",
                 "/Condition?patient=pat-001", "/AllergyIntolerance?patient=pat-001",
                 "/MedicationRequest?patient=pat-001&status=active", "/MedicationDispense?patient=pat-001",
                 "/DiagnosticReport?patient=pat-001", "/DocumentReference?patient=pat-001",
                 "/Composition?patient=pat-001", "/files/patient-001/consult-042/bilan-sanguin.pdf",
                 "/patient/%s/research-consent" % OTHER, "/stats"):
        status = call("GET", BASE + path, token=soc)[0]
        check("ms-macert-soc GET %s = 403" % path, status == 403, status)
    status = call("PUT", BASE + "/patient/%s/research-consent" % OTHER, token=soc, body={"granted": True})[0]
    check("ms-macert-soc PUT consent = 403", status == 403, status)
    status = call("POST", BASE + "/Encounter", token=soc, body={"resourceType": "Encounter"})[0]
    check("ms-macert-soc POST Encounter = 403", status == 403, status)
    status = call("GET", search + "?" + urllib.parse.urlencode([("agent", "501")] + window), token=desk)[0]
    check("a receptionist on AuditEvent = 403", status == 403, status)

    mine = json.loads(mongo(
        "print(JSON.stringify([db.audit_events.countDocuments({'agent.identity':'ms-macert-soc', reason:'forensic_search',"
        " outcome:'0'}), db.audit_events.countDocuments({'agent.identity':'ms-macert-soc', outcome:'4'})]))"))
    check("S3's searches and refusals are themselves audited", mine[0] > 0 and mine[1] > 0, mine)

    print()
    print("ALL PASSED" if not failures else "FAILED: %s" % failures)
    sys.exit(1 if failures else 0)


def queued_alerts():
    return json.loads(mongo("print(JSON.stringify(db.macert_alerts.find({type:'ACCES_HORS_ETABLISSEMENT'}).toArray()))"))


def out_of_establishment():
    """A receptionist reads a patient followed only elsewhere. No S3 here: the check stops at the outbox row."""
    wait(MDP + "/health")
    mongo("""
      db.macert_alerts.deleteMany({}); db.audit_events.deleteMany({});
      db.patients.deleteMany({_id:{$in:['pat-910','pat-911']}}); db.consultations.deleteOne({_id:'cons-910'});
      for (const n of ['910', '911']) {
        const p = db.patients.findOne({_id:'pat-001'});
        Object.assign(p, {_id:'pat-' + n, ins:'INS-VERIFY-' + n, cin:'VERIFY' + n});
        db.patients.insertOne(p);
      }
      const c = db.consultations.findOne({_id:'cons-042'});
      Object.assign(c, {_id:'cons-910', patient_id:'pat-910', status:'finished', prescriptions:[], attached_documents:[],
        doctor:{inpe:'INPE000000910', nom:'Verify', prenom:'Doc'},
        organization:{id:'CHU-FES-01', nom:'CHU Fes', type:'hospital'}});
      db.consultations.insertOne(c);
    """)
    readers = [
        ("receptionist at CHU-RAB-01 reads a CHU-FES-01 patient", "pat-910",
         dict(uid="601", roles=["RECEPTIONNISTE"], etablissement_actif="CHU-RAB-01")),
        ("receptionist at CHU-FES-01 reads the same patient", "pat-910",
         dict(uid="602", roles=["RECEPTIONNISTE"], etablissement_actif="CHU-FES-01")),
        ("doctor who treated them, active at CHU-RAB-01", "pat-910",
         dict(uid="603", roles=["MEDECIN"], inpe="INPE000000910", etablissement_actif="CHU-RAB-01")),
        ("receptionist reads a patient with no consultation", "pat-911",
         dict(uid="604", roles=["RECEPTIONNISTE"], etablissement_actif="CHU-RAB-01")),
    ]
    for label, patient, wanted in readers:
        status = call("GET", BASE + "/Patient/" + patient, token=mint(**wanted))[0]
        check(label + ": read = 200", status == 200, status)

    time.sleep(75)   # at least one scan while the reads are younger than the settle delay
    check("nothing queued while the reads are recent", queued_alerts() == [], queued_alerts())

    # Rather than waiting 20 minutes with the default delays, age the log entries by 25.
    mongo("db.audit_events.updateMany({}, [{$set:{recorded:{$subtract:['$recorded', 25 * 60 * 1000]}}}])")
    for _ in range(50):
        if queued_alerts():
            break
        time.sleep(2)
    time.sleep(65)   # one more scan: no second alert
    rows = queued_alerts()
    check("exactly one alert, for the CHU-RAB-01 receptionist", [r["compte_uid"] for r in rows] == ["601"],
          [r["compte_uid"] for r in rows])
    if rows:
        row, body = rows[0], json.loads(rows[0]["payload"])
        print("     " + row["payload"])
        reference = mongo("print(db.audit_events.findOne({'agent.identity':'601'})._id)")
        check("row: rule HORS_ETAB, key prefix, waiting for S3",
              row["rule"] == "HORS_ETAB" and row["_id"].startswith("mdp-ACCES_HORS_ETABLISSEMENT-601-")
              and row["status"] == "PENDING", (row["_id"], row["status"], row.get("last_error")))
        check("body: MOYEN, COMPTE, the reader's establishment, the read as reference",
              body["gravite_estimee"] == "MOYEN" and body["cible"] == "COMPTE"
              and body["etablissement_id"] == "CHU-RAB-01" and body["references"] == [reference], body)
        check("description accents stored intact", "établissement" in body["description"])
        check("body names no patient and not where they are followed",
              not any(word in row["payload"] for word in ("pat-", "INS-", "VERIFY", "CHU-FES")))

    print()
    print("ALL PASSED" if not failures else "FAILED: %s" % failures)
    sys.exit(1 if failures else 0)


def alert_rows():
    return json.loads(mongo("print(JSON.stringify(db.macert_alerts.find().toArray()))"))


def wait_for(condition, seconds):
    deadline = time.time() + seconds
    while time.time() < deadline:
        if condition():
            return True
        time.sleep(3)
    return bool(condition())


def staff_account(backoffice, kind, cin, prenom, extra):
    status, _, body = call("POST", ID + "/api/v1/ins/comptes/" + kind, token=backoffice, body={
        "compte": {"nom": "Verify", "prenom": prenom, "cin": cin, "email": prenom.lower() + ".verify@example.ma"},
        **extra})
    check("G1 creates the %s account" % kind, status == 201, (status, body[:300]))


def integration():
    """Real G1, real S3 and ms-mdp-clinique on one network, no gateway, no dev-minted token."""
    COMPOSE[2:2] = ["-p", "g4-integration"]
    COMPOSE.extend(["-f", os.path.join(os.path.dirname(os.path.abspath(__file__)), "compose.integration.yml")])
    for url in (ID + "/actuator/health", MDP + "/health", S3 + "/actuator/health"):
        wait(url)

    print("--- setup ---")
    backoffice = client_token("platform-backoffice", "backoffice-secret", "comptes.gestion")
    staff_account(backoffice, "receptionnistes", "RC700001", "Rim", {"etablissement_id": "CHU-RAB-01"})
    staff_account(backoffice, "analystes-cert", "AN700002", "Anas",
                  {"matricule_cert": "CERT-VERIFY-1", "equipe_affectation": "TRIAGE"})
    # pat-910 is followed only at CHU-FES-01. pat-920..969 have no consultation: volume for ACCES_ANORMAL only.
    mongo("""
      db.macert_alerts.deleteMany({}); db.audit_events.deleteMany({});
      const base = db.patients.findOne({_id:'pat-001'});
      for (const n of [910, ...Array.from({length:50}, (_, i) => 920 + i)]) {
        db.patients.deleteOne({_id:'pat-' + n});
        db.patients.insertOne(Object.assign({}, base, {_id:'pat-' + n, ins:'INS-VERIFY-' + n, cin:'VERIFY' + n}));
      }
      db.consultations.deleteOne({_id:'cons-910'});
      const c = db.consultations.findOne({_id:'cons-042'});
      Object.assign(c, {_id:'cons-910', patient_id:'pat-910', status:'finished', prescriptions:[], attached_documents:[],
        doctor:{inpe:'INPE000000910', nom:'Verify', prenom:'Doc'},
        organization:{id:'CHU-FES-01', nom:'CHU Fes', type:'hospital'}});
      db.consultations.insertOne(c);
    """)
    home = mongo("print(db.consultations.findOne({_id:'cons-042'}).organization.id)")
    check("control patient pat-001 is followed at CHU-RAB-01", home == "CHU-RAB-01", home)

    print("--- B1: real staff token ---")
    desk = login("RC700001")
    c = claims(desk)
    check("real login: RECEPTIONNISTE active at CHU-RAB-01", c.get("roles") == ["RECEPTIONNISTE"]
          and c.get("etablissement_actif") == "CHU-RAB-01",
          {k: c.get(k) for k in ("iss", "uid", "roles", "etablissement_actif")})
    uid = c["uid"]
    for patient in ("pat-001", "pat-910"):
        status = call("GET", BASE + "/Patient/" + patient, token=desk)[0]
        check("reads %s = 200" % patient, status == 200, status)
    statuses = [call("GET", BASE + "/Patient/pat-%d" % n, token=desk)[0]
                for _ in range(2) for n in range(920, 970)]
    check("reads 50 more patients, twice each = 200", statuses == [200] * 100, sorted(set(statuses)))
    foreign = mongo("print(db.audit_events.findOne({'entity.patient_id':'pat-910'})._id)")

    types = lambda: sorted(r["type"] for r in alert_rows())
    check("ACCES_ANORMAL queued", wait_for(lambda: "ACCES_ANORMAL" in types(), 150), types())
    # Age the log by 25 minutes instead of waiting out the settle and collect delays.
    mongo("db.audit_events.updateMany({}, [{$set:{recorded:{$subtract:['$recorded', 25 * 60 * 1000]}}}])")
    check("ACCES_HORS_ETABLISSEMENT queued", wait_for(lambda: "ACCES_HORS_ETABLISSEMENT" in types(), 150), types())

    print("--- B3: delivery to the real S3 ---")
    wait_for(lambda: all(r["status"] == "SENT" for r in alert_rows()), 120)
    rows = {r["type"]: r for r in alert_rows()}
    check("exactly one alert of each type", len(alert_rows()) == 2 and len(rows) == 2, types())
    for kind, row in sorted(rows.items()):
        check("%s: SENT by our sender" % kind, row["status"] == "SENT" and row["compte_uid"] == uid,
              (row["status"], row["attempts"], row.get("last_error"), row.get("rule")))
    if "ACCES_HORS_ETABLISSEMENT" in rows:
        body = json.loads(rows["ACCES_HORS_ETABLISSEMENT"]["payload"])
        check("out-of-establishment names only the CHU-FES-01 read", body["references"] == [foreign]
              and body["etablissement_id"] == "CHU-RAB-01" and body["gravite_estimee"] == "MOYEN",
              (body["references"], foreign, body["etablissement_id"], body["gravite_estimee"]))

    service = client_token("ms-mdp-clinique", "mdp-clinique-secret")
    c = claims(service)
    check("G1 token of ms-mdp-clinique: its sub, no scope", c.get("sub") == "ms-mdp-clinique" and not c.get("scope"),
          {k: c.get(k) for k in ("sub", "aud", "scope")})
    received = {}
    for kind, row in sorted(rows.items()):
        # The same key and bytes again: S3 answers what it answered our sender, without storing a second event.
        status, _, body = call("POST", S3 + "/api/v1/macert/evenements", token=service,
                               body=row["payload"].encode("utf-8"), extra={"Idempotency-Key": row["_id"]})
        received[kind] = json.loads(body)
        check("%s: S3 answers 202" % kind, status == 202, (status, body.decode("utf-8", "replace")))
        status, _, body = call("GET", S3 + "/api/v1/macert/evenements/" + str(received[kind].get("evenement_id")),
                               token=service)
        check("%s: S3 holds it as ours" % kind, status == 200 and json.loads(body)["source"] == "ms-mdp-clinique"
              and json.loads(body)["type"] == kind, (status, body.decode("utf-8", "replace")))

    print("--- B2: S3 reads our audit log ---")
    analyst = login("AN700002")
    check("real login: ANALYSTE_CERT", claims(analyst).get("roles") == ["ANALYSTE_CERT"], claims(analyst).get("roles"))
    status, _, body = call("GET", S3 + "/api/v1/macert/evenements?source=ms-mdp-clinique", token=analyst)
    check("S3 stored 2 events, so the repeats added none", status == 200 and json.loads(body)["total"] == 2,
          (status, json.loads(body).get("total")))
    numero = received.get("ACCES_HORS_ETABLISSEMENT", {}).get("incident_id")
    status, _, body = call("POST", "%s/api/v1/macert/incidents/%s/qualification" % (S3, numero), token=analyst,
                           body={"type": "FUITE_DONNEES", "gravite": "GRAVE", "justification": "Local check"},
                           extra={"Idempotency-Key": "verify-qualification"})
    check("analyst qualifies the incident", status == 200, (status, body.decode("utf-8", "replace")))
    now = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0)
    events = int(mongo("print(db.audit_events.countDocuments({'agent.identity':'%s'}))" % uid))
    status, _, body = call("POST", "%s/api/v1/macert/incidents/%s/audits" % (S3, numero), token=analyst, body={
        "compte_uid": uid, "debut": (now - datetime.timedelta(days=2)).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "fin": (now + datetime.timedelta(minutes=1)).strftime("%Y-%m-%dT%H:%M:%SZ"), "motif": "Local check"},
        extra={"Idempotency-Key": "verify-audit"})
    audit = json.loads(body)
    acces = audit.get("acces") or []
    check("S3's investigation = 201 with all %d accesses (more than one page)" % events,
          status == 201 and events > 100 and audit.get("nb_resultats") == events and len(acces) == events,
          (status, audit.get("nb_resultats"), len(acces), audit if status != 201 else ""))
    check("S3 reads date, action, dossier, establishment and IP from our Bundle", bool(acces) and all(
        a.get("date") and a.get("action") == "R" and str(a.get("dossier_ref")).startswith("Patient/")
        and a.get("etablissement_id") == "CHU-RAB-01" and a.get("ip") for a in acces), acces[:1])
    searches = mongo("print(db.audit_events.countDocuments({'agent.identity':'ms-macert-soc',"
                     " reason:'forensic_search', outcome:'0'}))")
    check("we audited S3's pages under sub=ms-macert-soc", int(searches) >= 2, searches)
    soc = client_token("ms-macert-soc", "macert-soc-secret")
    window = urllib.parse.urlencode([("agent", uid), ("date", "ge2026-01-01"), ("date", "le2030-12-31")])
    for label, path, expected in (("AuditEvent", "/AuditEvent?" + window, 200), ("a Patient", "/Patient/pat-001", 403)):
        status = call("GET", BASE + path, token=soc)[0]
        check("S3's G1 token on %s = %d" % (label, expected), status == expected, status)

    status = call("POST", ID + "/oauth2/token", basic="ms-macert-soc:macert-soc-secret",
                  form={"grant_type": "client_credentials", "scope": "comptes.gestion"})[0]
    print("NOTE (S3's setting, not ours): G1 answers %d to ms-macert-soc asking for scope comptes.gestion" % status)

    print()
    print("ALL PASSED" if not failures else "FAILED: %s" % failures)
    sys.exit(1 if failures else 0)


def offset(topic):
    out = compose("exec", "-T", "kafka", "/opt/kafka/bin/kafka-get-offsets.sh", "--bootstrap-server",
                  "localhost:9092", "--topic", topic)
    return int(out.strip().splitlines()[-1].rsplit(":", 1)[1])


def finalize(message):
    compose("exec", "-T", "kafka", "/opt/kafka/bin/kafka-console-producer.sh", "--bootstrap-server",
            "localhost:9092", "--topic", "g5.discharge.finalized", stdin=(json.dumps(message) + "\n").encode())


def handled():
    """True once ms-mdp-clinique has committed every Topic B message, whether applied or dead-lettered."""
    out = compose("exec", "-T", "kafka", "/opt/kafka/bin/kafka-consumer-groups.sh", "--bootstrap-server",
                  "localhost:9092", "--describe", "--group", "ms-mdp-clinique")
    rows = [line.split() for line in out.splitlines() if line.strip()]
    header = next((row for row in rows if "LAG" in row), None)
    if header is None:
        return False
    topic, lag = header.index("TOPIC"), header.index("LAG")
    lags = [row[lag] for row in rows if len(row) > lag and row[topic] == "g5.discharge.finalized"]
    return bool(lags) and all(lag == "0" for lag in lags)


def applied(event):
    """Waits for Topic B to be handled, then says whether the event was applied."""
    wait_for(handled, 60)
    return mongo("print(db.topic_b_events.countDocuments({_id:'%s'}))" % event) == "1"


def topic_b():
    """G5's sample payload (the test fixture) through the real broker, MongoDB and MinIO."""
    COMPOSE[2:2] = ["-p", "g4-verify-topicb"]
    wait(MDP + "/health")
    here = os.path.dirname(os.path.abspath(__file__))
    with open(os.path.join(here, "..", "src", "test", "resources", "topic-b", "discharge-finalized.json"),
              encoding="utf-8") as fixture:
        sample = json.load(fixture)
    dossier = lambda collection, key: json.loads(mongo("print(JSON.stringify(db.%s.findOne({_id:'%s'})))"
                                                       % (collection, key)))
    audits = lambda: int(mongo("print(db.audit_events.countDocuments({scope:'dossier.sync', outcome:'0'}))"))

    print("--- G5's sample, as sent: a new dossier ---")
    event = sample["eventId"]
    finalize(sample)
    check("the event is applied", applied(event))
    patient, encounter = dossier("patients", "patient-demo-01"), dossier("consultations", "encounter-demo-01")
    print("      patient:     ", json.dumps(patient, ensure_ascii=False))
    print("      consultation:", json.dumps(encounter, ensure_ascii=False))
    check("patient stored under the bundle id with its INS, no consent",
          patient and patient["ins"] == "INS-FICTIF-001" and patient["research_consent"]["granted"] is False)
    check("encounter stored finished / IMP with the decoded report", encounter and encounter["status"] == "finished"
          and encounter["class"] == "IMP" and encounter["compte_rendu"]["sections"][0]["text"] == "Document fictif")
    token = mint(uid="900", roles=["PATIENT"], ins="INS-FICTIF-001")
    status, _, body = call("GET", BASE + "/Patient/INS-FICTIF-001/$everything", token=token)
    types = sorted(e["resource"]["resourceType"] for e in json.loads(body).get("entry", [])) if status == 200 else []
    check("$everything reads the partial dossier back", status == 200 and types == ["Composition", "Encounter", "Patient"],
          (status, types))

    print("--- an existing dossier, with a file ---")
    mongo("""
      const p = db.patients.findOne({_id:'pat-001'});
      Object.assign(p, {_id:'pat-920', ins:'INS-FICTIF-002', cin:'VERIFY920',
        research_consent:{granted:true, updated_at:new Date('2026-01-01'), updated_by:'patient'}});
      db.patients.insertOne(p);
      const c = db.consultations.findOne({_id:'cons-042'});
      c._id = 'cons-920'; c.patient_id = 'pat-920'; c.attached_documents = [];
      c.compte_rendu_history = [{title:'version 1'}];
      c.prescriptions = [Object.assign(c.prescriptions[0], {id:'pres-920',
        dispensations:[{id:'disp-pres920-01', identifier:'verify-920', status:'completed'}]})];
      db.consultations.insertOne(c);
    """)
    before_patient, before = dossier("patients", "pat-920"), dossier("consultations", "cons-920")
    published = topic_a()
    update = json.loads(json.dumps(sample).replace("patient-demo-01", "g5-patient-920")
                        .replace("encounter-demo-01", "cons-920").replace("INS-FICTIF-001", "INS-FICTIF-002"))
    update["eventId"] = "verify-existing"
    update["bundle"]["entry"].append({"resource": {
        "resourceType": "DocumentReference", "id": "ordonnance-920", "status": "current",
        "content": [{"attachment": {"contentType": "application/pdf", "title": "Ordonnance de sortie",
                                    "data": base64.b64encode(PDF).decode()}}]}})
    finalize(update)
    check("the event is applied", applied("verify-existing"))
    after_patient, after = dossier("patients", "pat-920"), dossier("consultations", "cons-920")
    check("matched by INS: no second patient", dossier("patients", "g5-patient-920") is None)
    check("patient unchanged: demographics, insurance, consent", after_patient == before_patient,
          sorted(k for k in before_patient if before_patient[k] != after_patient.get(k)))
    check("dispensations, prescriptions, history and start date kept",
          all(after[k] == before[k] for k in ("prescriptions", "compte_rendu_history", "startDate", "doctor")))
    key = "patient-pat-920/consult-cons-920/g5-ordonnance-920.pdf"
    check("PDF listed on the consultation", [d.get("storage_key") for d in after["attached_documents"]] == [key],
          after["attached_documents"])
    status, _, body = call("GET", BASE + "/files/" + key,
                           token=mint(uid="920", roles=["PATIENT"], ins="INS-FICTIF-002"))
    check("PDF in MinIO, downloaded through our API with the same bytes", status == 200 and body == PDF, status)
    check("consented: one publication on Topic A", wait_for(lambda: topic_a() == published + 1, 30),
          (published, topic_a()))

    print("--- redelivery ---")
    count, published = audits(), topic_a()
    dead = offset("g5.discharge.finalized.dlq")
    finalize(update)
    check("the redelivery is handled, not dead-lettered",
          wait_for(handled, 60) and offset("g5.discharge.finalized.dlq") == dead)
    check("nothing audited or published again", audits() == count and topic_a() == published,
          (count, audits(), published, topic_a()))

    print("--- as G5's publisher builds it: our whole dossier plus its four JSON documents ---")
    mongo("""
      const c = db.consultations.findOne({_id:'cons-920'});
      c._id = 'cons-921'; c.prescriptions = []; c.compte_rendu_history = [];
      c.attached_documents = [{id:'doc-921', type:'lab_report', format:'pdf', storage_key:'verify/doc-921.pdf'}];
      db.consultations.insertOne(c);
      db.consultations.updateOne({_id:'cons-920'}, {$push:{prescriptions:
        {id:'pres-919', medicament:'Amlodipine 5 mg', status:'active', dispensations:[]}}});
    """)
    token = mint(uid="920", roles=["PATIENT"], ins="INS-FICTIF-002")
    everything = json.loads(call("GET", BASE + "/Patient/INS-FICTIF-002/$everything", token=token)[2])
    check("every resource we export has an id (G5 refuses the dossier otherwise)",
          all(e["resource"].get("id") for e in everything["entry"]))
    before_patient = dossier("patients", "pat-920")
    before, old_stay = dossier("consultations", "cons-920"), dossier("consultations", "cons-921")
    documents = [
        ("report", "Compte rendu médical validé", {"validatedBy": "INPE000000001", "draft": {
            "motif_consultation": "Douleur thoracique", "conclusion_clinique": "Sortie autorisée"}}),
        ("prescription", "Ordonnance de sortie", {"prescriptionRequired": True, "medications": [
            {"id": "1", "medicationName": "Paracétamol", "dose": "1 g", "frequency": "3 par jour"}]}),
        ("instructions", "Consignes de sortie validées", {"warningSigns": "Fièvre", "followUpRequired": False}),
        ("decision", "Décision médicale de sortie validée", {"dischargeId": 900002, "observations": "Patient stable"}),
    ]
    published_bundle = dict(everything, type="collection", entry=everything["entry"] + [{"resource": {
        "resourceType": "DocumentReference", "id": "g5-" + kind, "status": "current", "docStatus": "final",
        "identifier": {"system": "urn:g5:discharge-document", "value": "900002:" + kind.upper()},
        "type": {"text": title}, "date": "2026-12-10T10:00:00Z",
        "subject": {"reference": "Patient/pat-920"}, "context": {"encounter": [{"reference": "Encounter/cons-920"}]},
        "content": [{"attachment": {"contentType": "application/json", "title": title, "data": base64.b64encode(
            json.dumps(content, ensure_ascii=False).encode("utf-8")).decode()}}]}}
        for kind, title, content in documents])
    message = dict(sample, eventId="verify-g5-shape", dischargeId=900002, bundle=published_bundle)
    print("      message size: %d bytes" % len(json.dumps(message)))
    finalize(message)
    check("the event is applied", applied("verify-g5-shape"))
    after_patient = dossier("patients", "pat-920")
    after, after_old = dossier("consultations", "cons-920"), dossier("consultations", "cons-921")
    sections = after["compte_rendu"]["sections"]
    for section in sections:
        print("      [%s]\n        %s" % (section["title"], section["text"].replace("\n", "\n        ")))
    check("four sections in the stay's visit report, with their content",
          [s["title"] for s in sections] == [d[1] for d in documents]
          and "Médicament : Paracétamol" in sections[1]["text"], [s["title"] for s in sections])
    changed = lambda old, new, skip=(): sorted(k for k in set(old) | set(new) if k not in skip
                                              and old.get(k) != new.get(k))
    check("patient unchanged by its own export coming back", not changed(before_patient, after_patient),
          changed(before_patient, after_patient))
    discharge_fields = ("compte_rendu", "compte_rendu_history", "prescriptions")
    check("the stay: only the visit report, its history and the prescriptions changed",
          not changed(before, after, discharge_fields), changed(before, after, discharge_fields))
    check("the discharge medicine is added, the two prescriptions held are as they were",
          after["prescriptions"][:-1] == before["prescriptions"]
          and after["prescriptions"][-1]["id"] == "pres-g5-900002-01", after["prescriptions"])
    check("the report it replaced is kept in the history",
          after["compte_rendu_history"] == before["compte_rendu_history"] + [before["compte_rendu"]])
    check("an older stay is unchanged", not changed(old_stay, after_old), changed(old_stay, after_old))

    print("--- the pharmacy and the discharge medicine ---")
    pharmacist = mint(uid="930", roles=["PHARMACIEN"])
    status, _, body = call("GET", BASE + "/MedicationRequest?patient=INS-FICTIF-002&status=active", token=pharmacist)
    listed = {e["resource"]["id"]: e["resource"] for e in json.loads(body).get("entry", [])} if status == 200 else {}
    check("a pharmacist sees it active, beside the others",
          {"pres-919", "pres-920", "pres-g5-900002-01"} <= set(listed), (status, sorted(listed)))
    medicine = listed.get("pres-g5-900002-01", {})
    print("      " + json.dumps(medicine))
    check("with its name, dosing and the departure date as validity start",
          medicine.get("medicationCodeableConcept", {}).get("text") == "Paracétamol"
          and "3 par jour" in medicine.get("dosageInstruction", [{}])[0].get("text", "")
          and medicine.get("dispenseRequest", {}).get("validityPeriod") == {"start": "2026-12-09"}, medicine)
    dispense("verify-discharge", "pres-g5-900002-01")
    handed = [p for p in dossier("consultations", "cons-920")["prescriptions"] if p["id"] == "pres-g5-900002-01"]
    check("a dispensation on Topic C is recorded against it",
          [d["identifier"] for d in handed[0]["dispensations"]] == ["verify-discharge"], handed)

    print("--- a copy taken at validation, sent after we changed the dossier ---")
    mongo("""
      const c = db.consultations.findOne({_id:'cons-920'});
      Object.assign(c, {_id:'cons-922', status:'in-progress', prescriptions:[], attached_documents:[],
        compte_rendu_history:[], doctor:{inpe:'INPE000000922', nom:'Verify', prenom:'Doc'},
        compte_rendu:{title:'Compte rendu du médecin', status:'final',
          sections:[{title:'Conclusion', text:'Texte du médecin'}]}});
      delete c.endDate;
      db.consultations.insertOne(c);
    """)
    copy = json.loads(call("GET", BASE + "/Patient/INS-FICTIF-002/$everything", token=token)[2])
    doctor = mint(uid="922", roles=["MEDECIN"], inpe="INPE000000922", etablissement_actif="CHU-RAB-01")
    status, _, body = call("PATCH", BASE + "/Encounter/cons-922", token=doctor, body={
        "resourceType": "Encounter", "status": "finished", "period": {"end": "2026-12-10T09:00:00+01:00"}})
    check("after validation the doctor finishes the stay (PATCH Encounter)", status == 200, (status, body[:300]))
    mongo("db.patients.updateOne({_id:'pat-920'}, {$set:{phone_number:'+212699999999'}})")
    before_patient, before = dossier("patients", "pat-920"), dossier("consultations", "cons-922")
    stale = dict(copy, type="collection", entry=copy["entry"] + [{"resource": {
        "resourceType": "DocumentReference", "id": "g5-report-922", "status": "current",
        "context": {"encounter": [{"reference": "Encounter/cons-922"}]},
        "content": [{"attachment": {"contentType": "text/plain", "title": "Compte rendu de sortie",
                                    "data": base64.b64encode(b"Sortie autorisee").decode()}}]}}])
    finalize(dict(sample, eventId="verify-stale", dischargeId=900003, bundle=stale))
    check("the event is applied", applied("verify-stale"))
    after_patient, after = dossier("patients", "pat-920"), dossier("consultations", "cons-922")
    check("the stay stays finished, with its end date",
          after["status"] == "finished" and after.get("endDate") == before["endDate"],
          (after["status"], after.get("endDate")))
    check("the patient's new phone number is kept", not changed(before_patient, after_patient),
          changed(before_patient, after_patient))
    check("the discharge report replaces the doctor's, which is kept in the history",
          after["compte_rendu"]["sections"][0]["text"] == "Sortie autorisee"
          and after["compte_rendu_history"] == [before["compte_rendu"]], after.get("compte_rendu_history"))

    print("--- a bundle we cannot store ---")
    broken = json.loads(json.dumps(sample))
    broken["eventId"] = "verify-broken"
    del broken["bundle"]["entry"][0]["resource"]["identifier"]
    dead = offset("g5.discharge.finalized.dlq")
    finalize(broken)
    check("the broken event is not applied", not applied("verify-broken"))
    check("dead-lettered", offset("g5.discharge.finalized.dlq") == dead + 1)
    check("refusal audited", mongo("print(db.audit_events.countDocuments({scope:'dossier.sync', outcome:'4'}))") == "1")

    print()
    print("ALL PASSED" if not failures else "FAILED: %s" % failures)
    sys.exit(1 if failures else 0)


def g5():
    """The real chain: G5's service reads our dossier, publishes the discharge, and we apply it."""
    COMPOSE[2:2] = ["-p", "g4-verify-g5"]
    COMPOSE.extend(["-f", os.path.join(os.path.dirname(os.path.abspath(__file__)), "compose.g5.yml")])
    for url in (ID + "/actuator/health", MDP + "/health", DISCHARGE + "/actuator/health"):
        wait(url)

    print("--- setup: real G1 accounts and a hospital stay ---")
    backoffice = client_token("platform-backoffice", "backoffice-secret", "comptes.gestion")
    staff_account(backoffice, "medecins", "MD700001", "Mehdi", {"specialite": "Médecine interne",
                  "affectations": [{"etablissement_id": "CHU-RAB-01", "service_affectation": "Médecine interne"}]})
    staff_account(backoffice, "receptionnistes", "RC700001", "Rim", {"etablissement_id": "CHU-RAB-01"})
    status, _, body = call("POST", ID + "/api/v1/ins/comptes/pharmaciens", token=backoffice, body={
        "nom": "Verify", "prenom": "Farah", "cin": "PH700001", "email": "farah.verify@example.ma"})
    check("G1 creates the pharmaciens account", status == 201, (status, body[:300]))
    doctor, desk, pharmacist = login("MD700001"), login("RC700001"), login("PH700001")
    for name, token, role in (("doctor", doctor, "MEDECIN"), ("receptionist", desk, "RECEPTIONNISTE"),
                              ("pharmacist", pharmacist, "PHARMACIEN")):
        c = claims(token)
        check("real login: %s" % name, c.get("roles") == [role],
              {k: c.get(k) for k in ("uid", "roles", "inpe", "etablissement_actif")})
    inpe = claims(doctor)["inpe"]
    ins, stay = "INS-G5-0000001", "cons-g5-01"
    mongo("""
      const p = db.patients.findOne({_id:'pat-001'});
      Object.assign(p, {_id:'pat-g5-01', ins:'%s', cin:'VERIFYG5',
        research_consent:{granted:true, updated_at:new Date('2026-01-01'), updated_by:'patient'}});
      db.patients.insertOne(p);
      const c = db.consultations.findOne({_id:'cons-042'});
      Object.assign(c, {_id:'%s', patient_id:'pat-g5-01', status:'in-progress', class:'IMP',
        type:'Hospitalisation', motif:'Douleur thoracique', startDate:new Date(Date.now() - 3 * 86400000),
        doctor:{inpe:'%s', nom:'Verify', prenom:'Mehdi', specialite:'Médecine interne'},
        compte_rendu:{title:'Note du médecin', status:'final', sections:[{title:'Admission', text:'Texte du médecin'}]},
        compte_rendu_history:[], attached_documents:[],
        prescriptions:[Object.assign(c.prescriptions[0], {id:'pres-930', status:'active', dispensations:[]})]});
      delete c.endDate;
      db.consultations.insertOne(c);
    """ % (ins, stay, inpe))
    dossier = lambda collection, key: json.loads(mongo("print(JSON.stringify(db.%s.findOne({_id:'%s'})))"
                                                       % (collection, key)))

    def g5_call(label, method, path, token, body=None, expected=(200, 201)):
        status, _, raw = call(method, DISCHARGE + path, token=token, body=body)
        ok = status in expected
        check("G5 " + label, ok, status if ok else (status, raw.decode("utf-8", "replace")[:1500]))
        if not ok:
            print(compose("logs", "--no-color", "--tail", "60", "discharge"))
            print()
            print("FAILED: %s" % failures)
            sys.exit(1)
        return json.loads(raw) if raw else {}

    print("--- doctor, through G5's API ---")
    created = g5_call("creates the discharge", "POST", "/api/v1/discharge", doctor,
                      {"encounterId": stay, "patientIns": ins})
    number = created["workflow"]["id"]
    base = "/api/v1/discharge/%s" % number
    g5_call("saves the report", "PUT", base + "/report", doctor, {
        "admissionReason": "Douleur thoracique", "mainDiagnosis": "Hypertension artérielle",
        "clinicalEvolution": "Évolution favorable", "dischargeCondition": "Stable",
        "conclusion": "Sortie autorisée"})
    g5_call("completes the report", "POST", base + "/report/complete", doctor)
    medicine = lambda n, name, code: {"id": n, "medicationName": name, "medicationCode": code, "dosage": "500 mg",
                                      "dose": "1 comprimé", "frequency": "3 fois par jour", "route": "orale",
                                      "duration": "5 jours"}
    g5_call("saves the prescription", "PUT", base + "/prescription", doctor, {
        "prescriptionRequired": True,
        "medications": [medicine("1", "Paracétamol", "N02BE01"), medicine("2", "Amoxicilline", "J01CA04")]})
    g5_call("completes the prescription", "POST", base + "/prescription/complete", doctor)
    g5_call("saves the instructions", "PUT", base + "/instructions", doctor, {
        "generalRecommendations": "Repos", "warningSigns": "Fièvre", "complicationAction": "Consulter les urgences",
        "followUpRequired": False, "noFollowUpJustification": "Pas de suivi spécifique"})
    g5_call("completes the instructions", "POST", base + "/instructions/complete", doctor)
    validated = g5_call("records the medical validation (reads our $everything)", "POST", base + "/validate", doctor,
                        {"confirmed": True, "observations": "Patient stable"})
    check("G5: waiting for departure", validated.get("status") == "WAITING_DEPARTURE", validated.get("status"))

    print("--- after G5 took its copy, the doctor finishes the stay with us ---")
    end = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    status, _, body = call("PATCH", BASE + "/Encounter/" + stay, token=doctor, body={
        "resourceType": "Encounter", "status": "finished", "period": {"end": end}})
    check("PATCH Encounter to finished = 200", status == 200, (status, body[:300]))
    before_patient, before = dossier("patients", "pat-g5-01"), dossier("consultations", stay)
    published = topic_a()

    print("--- reception, through G5's API ---")
    invoice = g5_call("generates the invoice", "POST", "/api/reception/discharges/%s/invoice" % number, desk)
    print("      invoice %s: %s %s" % (invoice.get("invoiceNumber"), invoice.get("totalAmount"), invoice.get("currency")))
    departed = g5_call("confirms the departure", "POST", "/api/reception/discharges/%s/confirm-departure" % number, desk)
    print("      " + str(departed.get("status")))
    print("      our read log for G5's calls so far (account role, reason, outcome: count):")
    for row in json.loads(mongo(
            "print(JSON.stringify(db.audit_events.aggregate([{$match:{action:'R', 'agent.identity':{$in:['%s','%s']}}},"
            "{$group:{_id:['$agent.role','$reason','$outcome'], n:{$sum:1}}}, {$sort:{_id:1}}]).toArray()))"
            % (claims(doctor)["uid"], claims(desk)["uid"]))):
        print("        %s: %d" % (row["_id"], row["n"]))

    print("--- the message G5 published ---")
    wait_for(lambda: offset("g5.discharge.finalized") >= 1, 90)
    out = compose("exec", "-T", "-e", "KAFKA_OPTS=-Dstdout.encoding=UTF-8", "kafka",
                  "/opt/kafka/bin/kafka-console-consumer.sh", "--bootstrap-server", "localhost:9092", "--topic",
                  "g5.discharge.finalized", "--from-beginning", "--max-messages", "1", "--timeout-ms", "20000",
                  "--property", "print.headers=true", "--property", "print.key=true")
    headers, key, value = next(line for line in out.splitlines() if "\t" in line).split("\t", 2)
    message = json.loads(value)
    event = message["eventId"]
    resources = [e["resource"] for e in message["bundle"]["entry"]]
    print("      key=%s  headers=%s" % (key, headers))
    print("      size: %d bytes (broker limit about 1 MB)" % len(value.encode("utf-8")))
    print("      resources: %s" % sorted(r["resourceType"] for r in resources))
    check("keyed by its eventId, one publication", key == event and offset("g5.discharge.finalized") == 1, (key, event))
    copy = next(r for r in resources if r["resourceType"] == "Encounter" and r["id"] == stay)
    check("the copy G5 sent is stale: it still says in-progress, without an end",
          copy["status"] == "in-progress" and not copy.get("period", {}).get("end"), (copy["status"], copy.get("period")))

    print("--- what we did with it ---")
    check("the event is applied", applied(event))
    after_patient, after = dossier("patients", "pat-g5-01"), dossier("consultations", stay)
    check("the stay stays finished, with its end date",
          after["status"] == "finished" and after.get("endDate") == before["endDate"],
          (after["status"], after.get("endDate")))
    changed = lambda old, new: sorted(k for k in set(old) | set(new) if old.get(k) != new.get(k))
    check("patient unchanged", not changed(before_patient, after_patient), changed(before_patient, after_patient))
    check("the stay: only the visit report, its history and the prescriptions changed",
          set(changed(before, after)) <= {"compte_rendu", "compte_rendu_history", "prescriptions"},
          changed(before, after))
    check("the doctor's earlier report is kept in the history",
          after["compte_rendu_history"] == [before["compte_rendu"]], after.get("compte_rendu_history"))

    status, _, body = call("GET", BASE + "/Patient/%s/$everything" % ins, token=doctor)
    reports = [e["resource"] for e in json.loads(body).get("entry", [])
               if e["resource"]["resourceType"] == "Composition" and stay in json.dumps(e["resource"].get("encounter"))
               ] if status == 200 else []
    sections = reports[0].get("section", []) if reports else []
    for section in sections:
        print("      [%s]\n        %s" % (section.get("title"), section["text"]["div"].replace("\n", "\n        ")))
    check("the doctor reads G5's four documents in the visit report", len(sections) == 4,
          (status, [s.get("title") for s in sections]))

    ids = ["pres-g5-%s-%02d" % (number, n) for n in (1, 2)]
    status, _, body = call("GET", BASE + "/MedicationRequest?patient=%s&status=active" % ins, token=pharmacist)
    listed = {e["resource"]["id"]: e["resource"] for e in json.loads(body).get("entry", [])} if status == 200 else {}
    check("a pharmacist sees the two discharge medicines active, beside the earlier one",
          set(ids + ["pres-930"]) <= set(listed), (status, sorted(listed)))
    for key_ in ids:
        print("      " + json.dumps(listed.get(key_), ensure_ascii=False))
    check("with G5's medicine name and dosing",
          listed.get(ids[0], {}).get("medicationCodeableConcept", {}).get("text") == "Paracétamol"
          and "3 fois par jour" in listed.get(ids[0], {}).get("dosageInstruction", [{}])[0].get("text", ""))

    entries = json.loads(mongo(
        "print(JSON.stringify(db.audit_events.find({scope:'dossier.sync'}).toArray()"
        ".map(e => [e.action, e.outcome, e.reason, e.agent.type, e.agent.identity, e.entity.patient_id])))"))
    check("one audit entry for the discharge",
          entries == [["U", "0", "dossier_ingested", "system", "groupe-e.unknown", "pat-g5-01"]], entries)
    check("consented: one publication on Topic A", wait_for(lambda: topic_a() == published + 1, 30),
          (published, topic_a()))

    print("--- redelivery of the same message ---")
    published = topic_a()
    finalize(message)
    check("the redelivery is handled, not dead-lettered",
          wait_for(handled, 60) and offset("g5.discharge.finalized.dlq") == 0)
    again = dossier("consultations", stay)
    check("nothing written, audited or published again", again == after and topic_a() == published
          and int(mongo("print(db.audit_events.countDocuments({scope:'dossier.sync'}))")) == 1,
          (changed(after, again), published, topic_a()))

    dispense("verify-g5-discharge", ids[0])
    handed = [p for p in dossier("consultations", stay)["prescriptions"] if p["id"] == ids[0]]
    check("a dispensation on Topic C is recorded against a discharge medicine",
          [d["identifier"] for d in handed[0]["dispensations"]] == ["verify-g5-discharge"], handed)

    print("--- G5's side ---")
    final = g5_call("shows the discharge to reception", "GET", "/api/reception/discharges/%s" % number, desk)
    check("G5: PUBLISHED", final["workflow"]["status"] == "PUBLISHED", final["workflow"]["status"])
    refused = mongo("print(db.audit_events.countDocuments({outcome:'4'}))")
    check("none of G5's calls was refused by us", refused == "0", refused)

    print()
    print("ALL PASSED" if not failures else "FAILED: %s" % failures)
    sys.exit(1 if failures else 0)


if __name__ == "__main__":   # demo/demo.py imports the helpers above
    {"m4": forensic, "hors": out_of_establishment, "integration": integration, "topicb": topic_b, "g5": g5,
     "login-setup": login_setup, "selector-setup": selector_setup}.get(" ".join(sys.argv[1:]), main)()
