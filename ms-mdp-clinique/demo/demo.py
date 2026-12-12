"""Drives the demo video of ms-mdp-clinique. Dev secrets, throwaway data. What to run and click: RUNBOOK.md.

python demo.py up N          (N: 1 to 6) stop any take, start this one and load its data
python demo.py down        stop everything and drop the data
python demo.py codes       print each one-time login code as it is sent (leave running in its own window)
python demo.py audit [N]   the last N entries of our access log
python demo.py topic A|B|C what is on a Kafka topic
take 2:  python demo.py reception        the receptionist opens patient dossiers
         python demo.py alerts           our alerts, until S3 has accepted them
take 3:  python demo.py discharge        the doctor prepares the discharge in G5's service
         python demo.py departure        reception confirms the departure: G5 publishes, we apply
         (the dispensation is clicked in G2's pharmacy, no command: topic C then shows its message)
         python demo.py research         what G3's research warehouse stored from Topic A
take 5:  (up 5 registers the AI through S1's API and writes the files to upload into files/)
take 6:  (up 6 registers and certifies the AI through S1's and S2's own APIs, then prints its S1 identifier)
"""
import datetime
import json
import os
import re
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
SERVICE = os.path.dirname(HERE)
sys.path.insert(0, os.path.join(SERVICE, "verify"))
import check as stack   # noqa: E402  the harness helpers: HTTP, real G1 login, mongo, seed data

# On Windows "localhost" tries IPv6 first and waits about 2 s per call: the stack listens on IPv4 only.
stack.ID, stack.MDP, stack.DISCHARGE = (url.replace("localhost", "127.0.0.1")
                                        for url in (stack.ID, stack.MDP, stack.DISCHARGE))

PROJECT = "mdp-demo"
API = "http://127.0.0.1:8080/fhir/v1/mdp"   # everything a person does goes through G1's gateway
TAKES = {"1": ["demo/compose.take1.yml"],
         "2": ["verify/compose.integration.yml", "demo/compose.take2.yml"],
         "3": ["verify/compose.g5.yml", "demo/compose.take3.yml"],
         "4": ["demo/compose.take4.yml"],
         "5": ["demo/compose.take4.yml", "demo/compose.s2.yml"],
         "6": ["verify/compose.integration.yml", "demo/compose.take2.yml", "demo/compose.take4.yml",
               "demo/compose.s2.yml", "demo/compose.take6.yml"]}
READY = {"1": ["http://127.0.0.1:5173/"],
         "2": ["http://127.0.0.1:8011/actuator/health", "http://127.0.0.1:5176/"],
         "3": ["http://127.0.0.1:8014/actuator/health", "http://127.0.0.1:8004/actuator/health",
               "http://127.0.0.1:5173/"],
         "4": ["http://127.0.0.1:8009/actuator/health", "http://127.0.0.1:5175/"],
         "5": ["http://127.0.0.1:8009/actuator/health", "http://127.0.0.1:8010/actuator/health/readiness",
               "http://127.0.0.1:5175/"],
         "6": ["http://127.0.0.1:8009/actuator/health", "http://127.0.0.1:8010/actuator/health/readiness",
               "http://127.0.0.1:8011/actuator/health", "http://127.0.0.1:5175/", "http://127.0.0.1:5176/"]}
STATE = os.path.join(HERE, ".state.json")
SALMA_CIN, DOCTOR_CIN, DESK_CIN, ANALYST_CIN = "CD789012", "MD700001", "RC700001", "AN700002"
PHARMACIST_CIN, OFFICE = "PH700001", "PHARM-RAB-012"
RESEARCHER_CIN, AGENT_CIN = "CH700001", "AG700001"
COMMITTEE_CIN, RSSI_CIN = "CM700001", "RS700001"
GATEWAY = "http://127.0.0.1:8080"
FILES = os.path.join(HERE, "files")
TEST_SET = b"image,label\nimg-1,0\nimg-2,1\nimg-3,0\nimg-4,1\n"
STAY = "cons-900"
FIRST = ["Amina", "Youssef", "Khadija", "Omar", "Salwa", "Hamza", "Nadia", "Mehdi", "Imane", "Karim"]
LAST = ["Idrissi", "Berrada", "Tazi", "El Fassi", "Chraibi"]


def say(text=""):
    print(text, flush=True)


def state(**changes):
    data = json.load(open(STATE, encoding="utf-8")) if os.path.exists(STATE) else {}
    if changes:
        data.update(changes)
        json.dump(data, open(STATE, "w", encoding="utf-8"))
    return data


def use(take):
    paths = ["verify/compose.yml", "demo/compose.base.yml"] + TAKES[take]
    stack.COMPOSE[:] = ["docker", "compose", "-p", PROJECT]
    for path in paths:
        stack.COMPOSE.extend(["-f", os.path.join(SERVICE, path)])


def current(*wanted):
    take = state().get("take")
    if take not in TAKES:
        sys.exit("No take is up. Start one: python demo.py up 1..6")
    if wanted and take not in wanted:
        sys.exit("This command belongs to take %s, and take %s is up." % ("/".join(wanted), take))
    use(take)
    return take


def down():
    subprocess.run(["docker", "compose", "-p", PROJECT, "down", "-v", "--remove-orphans"], check=True)
    if os.path.exists(STATE):
        os.remove(STATE)


def staff(backoffice, kind, cin, prenom, nom, extra):
    status, _, body = stack.call("POST", stack.ID + "/api/v1/ins/comptes/" + kind, token=backoffice, body={
        "compte": {"nom": nom, "prenom": prenom, "cin": cin, "email": prenom.lower() + ".demo@example.ma"}, **extra})
    stack.check("G1 account: %s %s (%s)" % (prenom, nom, kind), status in (201, 409), (status, body[:200]))


def doctor_account(backoffice):
    staff(backoffice, "medecins", DOCTOR_CIN, "Mehdi", "Alami", {"specialite": "Médecine interne", "affectations": [
        {"etablissement_id": "CHU-RAB-01", "service_affectation": "Médecine interne"}]})


def desk_account(backoffice):
    staff(backoffice, "receptionnistes", DESK_CIN, "Rim", "Bennani", {"etablissement_id": "CHU-RAB-01"})


def governance_accounts(backoffice):
    status, _, body = stack.call("POST", stack.ID + "/api/v1/ins/comptes/chercheurs", token=backoffice, body={
        "nom": "Tahiri", "prenom": "Yasmine", "cin": RESEARCHER_CIN, "email": "yasmine.demo@example.ma"})
    stack.check("G1 account: Yasmine Tahiri (chercheurs)", status in (201, 409), (status, body[:200]))
    staff(backoffice, "agents-agence", AGENT_CIN, "Karim", "Ziani",
          {"matricule_agence": "AGC-DEMO-1", "unite_affectation": "AI_GRC"})


def api(label, method, path, token, body=None):
    status, _, raw = stack.call(method, GATEWAY + path, token=token, body=body)
    if status not in (200, 201, 204):
        sys.exit("%s: %s %s answered %s %s" % (label, method, path, status, raw[:800].decode("utf-8", "replace")))
    stack.check(label, True)
    return json.loads(raw) if raw else {}


def upload(label, path, token, fields, filename, content):
    boundary = "mdp-demo-boundary"
    parts = [b'Content-Disposition: form-data; name="%s"\r\n\r\n%s' % (k.encode(), v.encode("utf-8"))
             for k, v in fields.items()]
    parts.append(b'Content-Disposition: form-data; name="file"; filename="%s"\r\n'
                 b'Content-Type: application/octet-stream\r\n\r\n%s' % (filename.encode(), content))
    data = b"".join(b"--%s\r\n%s\r\n" % (boundary.encode(), part) for part in parts)
    request = urllib.request.Request(GATEWAY + path, data=data + b"--%s--\r\n" % boundary.encode(), method="POST",
                                     headers={"Authorization": "Bearer " + token,
                                              "Content-Type": "multipart/form-data; boundary=" + boundary})
    with urllib.request.urlopen(request, timeout=30) as response:   # raises on a refusal
        stack.check(label, response.status == 201, response.status)
        return json.loads(response.read())


def registered_ai(researcher, agent):
    """What take 4 shows on the screens, through the same API with the same kind of accounts."""
    s1 = "/api/v1/ai-grc/ai-systems"
    ai = api("S1: the researcher declares RadioScan", "POST", s1, researcher, {
        "name": "RadioScan", "version": "2.0", "organization": "CHU Ibn Sina Rabat", "publicSector": True,
        "intendedUse": "Aide à la lecture des radiographies du thorax.",
        "trainingDataSource": "Radiographies anonymisées du CHU, 2022 à 2025.",
        "questionnaire": {"influencesClinicalDecision": True, "humanOversight": True, "patientImpact": "LOW"}})["aiId"]
    api("S1: the agency claims it", "POST", "%s/%s/claim" % (s1, ai), agent)
    api("S1: risk class validated", "POST", "%s/%s/risk-classification/validate" % (s1, ai), agent,
        {"riskClass": "MEDIUM"})
    for code in ("RESPONSIBILITY", "EXPLAINABILITY", "HUMAN_OVERSIGHT"):
        api("S1: requirement " + code, "PATCH", "%s/%s/requirements/%s" % (s1, ai, code), agent, {"status": "COMPLIANT"})
    api("S1: published", "POST", "%s/%s/publish" % (s1, ai), agent)
    return ai


def committee_account(backoffice):
    staff(backoffice, "membres-comite-certification", COMMITTEE_CIN, "Samira", "Lahlou",
          {"matricule_agence": "AGC-DEMO-2", "qualite": "Radiologue", "date_debut_mandat": "2026-01-01"})


def dossier_files():
    """The three files take 5 uploads on S2's screens (made here: nothing binary in the repository)."""
    os.makedirs(FILES, exist_ok=True)
    documents = {"documentation-technique.pdf": "Documentation technique", "tests-internes.pdf": "Tests internes"}
    for name, title in documents.items():
        with open(os.path.join(FILES, name), "wb") as out:
            out.write(one_page_pdf([title + " - RadioScan 2.0", "", "Document de démonstration (données fictives)."]))
    with open(os.path.join(FILES, "jeu-thorax.csv"), "wb") as out:
        out.write(TEST_SET)


def certified_ai():
    """What takes 4 and 5 show on the screens, done beforehand through the same APIs with the same kind of accounts:
    S1 registers RadioScan, S2 certifies it."""
    researcher, agent = stack.login(RESEARCHER_CIN), stack.login(AGENT_CIN)
    committee = stack.login(COMMITTEE_CIN)
    ai = registered_ai(researcher, agent)

    s2 = "/api/v1/certification"
    dossier = api("S2: certification file opened", "POST", s2 + "/dossiers", researcher, {"aiId": ai})
    base = "%s/dossiers/%s" % (s2, dossier.get("dossierId") or dossier["id"])
    for kind, title in (("TECHNICAL_DOC", "Documentation technique"), ("INTERNAL_TEST_RESULTS", "Tests internes")):
        upload("S2: document " + kind, base + "/documents", researcher, {"docType": kind}, kind.lower() + ".pdf",
               one_page_pdf([title + " - RadioScan 2.0", "", "Document de démonstration (données fictives)."]))
    api("S2: file submitted", "POST", base + "/submit", researcher)
    test_set = upload("S2: sealed test set", s2 + "/test-sets", agent,
                      {"name": "Thorax - jeu de démonstration", "taskType": "CLASSIFICATION", "recordCount": "4"},
                      "thorax.csv", TEST_SET)
    api("S2: the evaluator claims it", "POST", base + "/claim", agent)
    api("S2: file accepted", "POST", base + "/accept", agent)
    evaluation = api("S2: manual evaluation", "POST", base + "/evaluations", agent,
                     {"mode": "MANUAL", "testSetId": test_set.get("testSetId") or test_set["id"]})
    number = "%s/evaluations/%s" % (s2, evaluation.get("evaluationId") or evaluation["id"])
    api("S2: results entered", "PUT", number + "/results", agent, {
        "metrics": {"sensitivity": 0.91, "specificity": 0.89},
        "bias": {"attribute": "sexe", "maxGap": 0.03}, "robustness": {"perturbation": "bruit", "drop": 0.04}})
    api("S2: evaluation finalized", "POST", number + "/finalize", agent)
    api("S2: the committee certifies", "POST", base + "/decision", committee,
        {"outcome": "CERTIFIED", "justification": "Seuils atteints pour la classe de risque."})
    return ai


def pharmacy(backoffice):
    """G2's side of take 3: a pharmacist account at G1, and in G2's own database the office, the pharmacist's
    assignment and some stock (nothing there comes from us)."""
    status, _, body = stack.call("POST", stack.ID + "/api/v1/ins/comptes/pharmaciens", token=backoffice, body={
        "nom": "Mansouri", "prenom": "Hind", "cin": PHARMACIST_CIN, "email": "hind.demo@example.ma"})
    stack.check("G1 account: Hind Mansouri (pharmaciens)", status in (201, 409), (status, body[:200]))
    who = stack.claims(stack.login(PHARMACIST_CIN))
    rows = """
        INSERT INTO pharmacy_office (code, name, address, region_code, province_code, latitude, longitude, sector)
        VALUES ('{office}', 'Pharmacie Agdal', 'Avenue de France, Rabat', 'RABAT-SALE-KENITRA', 'RAB',
                33.99, -6.85, 'PRIVATE');
        INSERT INTO pharmacist_assignment (id, pharmacy_code, pharmacist_uid, inpe)
        VALUES (gen_random_uuid(), '{office}', '{uid}', '{inpe}');
        INSERT INTO medication_catalog (id, system, code, international_nonproprietary_name, brand_name, strength,
                pharmaceutical_form, atc_code, dispensing_unit, product_class, ordonnance_requise)
        VALUES (gen_random_uuid(), 'DEMO', 'PARA-500', 'Paracétamol', 'Paracétamol Démo', '500 mg', 'comprimé',
                'N02BE01', 'comprimé', 'Médicament', false),
               (gen_random_uuid(), 'DEMO', 'AMOX-500', 'Amoxicilline', 'Amoxicilline Démo', '500 mg', 'gélule',
                'J01CA04', 'gélule', 'Médicament', true);
        INSERT INTO pharmacy_inventory (pharmacy_code, medication_id, quantity, updated_at)
        SELECT '{office}', id, 100, now() FROM medication_catalog WHERE system = 'DEMO';
        INSERT INTO pharmacy_inventory_movement (pharmacy_code, medication_id, kind, new_quantity, reason, actor_uid,
                occurred_at)
        SELECT pharmacy_code, medication_id, 'INITIAL', quantity, 'Initialisation de démonstration', 'demo-setup',
               updated_at FROM pharmacy_inventory;
    """.format(office=OFFICE, uid=who["uid"], inpe=who["inpe"])
    stack.compose("exec", "-T", "-e", "PGCLIENTENCODING=UTF8", "pharmacy-db", "psql", "-U", "pharmacy", "-d",
                  "pharmacy", "-q", "-1", "-v", "ON_ERROR_STOP=1", stdin=rows.encode("utf-8"))


def routed(path, token):
    """Waits until the gateway has found the service in the registry (until then it answers 503)."""
    if not stack.wait_for(lambda: stack.call("GET", "http://127.0.0.1:8080" + path, token=token)[0] != 503, 120):
        sys.exit("The gateway does not reach %s. Look at http://localhost:8761" % path)


def one_page_pdf(lines):
    """A real one-page PDF, so that the file the patient downloads opens (the harness stores a placeholder)."""
    text = "".join("(%s) Tj T* " % line.replace("\\", "").replace("(", "\\(").replace(")", "\\)") for line in lines)
    stream = ("BT /F1 14 Tf 60 770 Td 24 TL %sET" % text).encode("cp1252")
    objects = [b"<</Type/Catalog/Pages 2 0 R>>", b"<</Type/Pages/Kids[3 0 R]/Count 1>>",
               b"<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Contents 4 0 R/Resources<</Font<</F1 5 0 R>>>>>>",
               b"<</Length %d>>stream\n%s\nendstream" % (len(stream), stream),
               b"<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>"]
    out, offsets = b"%PDF-1.4\n", []
    for number, body in enumerate(objects, 1):
        offsets.append(len(out))
        out += b"%d 0 obj\n%s\nendobj\n" % (number, body)
    table = b"".join(b"%010d 00000 n \n" % offset for offset in offsets)
    return out + b"xref\n0 %d\n0000000000 65535 f \n%strailer\n<</Size %d/Root 1 0 R>>\nstartxref\n%d\n%%%%EOF\n" % (
        len(objects) + 1, table, len(objects) + 1, len(out))


def load(take):
    backoffice = stack.client_token("platform-backoffice", "backoffice-secret", "comptes.gestion")
    # Salma: a real G1 patient account (made first, so that the selector shows this e-mail), her dossier as pat-900.
    stack.call("POST", stack.ID + "/api/v1/ins/comptes/patients", token=backoffice,
               body={"ins": stack.INS, "email": "salma.benali@example.ma", "telephone": "+212611111111"})
    stack.seed_patient(backoffice)
    stack.mongo("db.patients.updateOne({_id:'pat-900'}, {$set:{nom:'Benali', prenom:'Salma', email:'salma.benali@example.ma'}})")  # G1's name for her
    stack.compose("exec", "-T", "minio", "sh", "-c",
                  "mc alias set s4 http://localhost:9000 minioadmin minioadmin >/dev/null && "
                  "mc pipe --attr Content-Type=application/pdf s4/s4-dossiers/" + stack.KEY, stdin=one_page_pdf([
                      "CHU Ibn Sina Rabat - Laboratoire", "", "Numération formule sanguine",
                      "Patiente : Salma Benali", "INS : " + stack.INS, "", "Résultats normaux.", "",
                      "Document de démonstration (données fictives)."]))
    if take == "1":
        doctor_account(backoffice)
    elif take == "2":
        desk_account(backoffice)
        staff(backoffice, "analystes-cert", ANALYST_CIN, "Anas", "Kettani",
              {"matricule_cert": "CERT-DEMO-1", "equipe_affectation": "TRIAGE"})
        names = [[first, last] for last in LAST for first in FIRST]
        # pat-910 is followed only at CHU-FES-01. pat-920..969 are the volume behind the abnormal-access alert.
        stack.mongo("""
          const names = %s, base = db.patients.findOne({_id:'pat-001'});
          [910, ...Array.from({length:50}, (_, i) => 920 + i)].forEach((n, i) => {
            const [prenom, nom] = names[i %% names.length];
            db.patients.insertOne(Object.assign({}, base, {_id:'pat-' + n, ins:'INS-DEMO-' + n, cin:'DEMO' + n,
              prenom, nom}));
          });
          const c = db.consultations.findOne({_id:'cons-042'});
          Object.assign(c, {_id:'cons-910', patient_id:'pat-910', status:'finished', prescriptions:[],
            attached_documents:[], doctor:{inpe:'INPE000000910', nom:'Fassi', prenom:'Nora'},
            organization:{id:'CHU-FES-01', nom:'CHU Fes', type:'hospital'}});
          db.consultations.insertOne(c);
        """ % json.dumps(names))
    elif take == "4":
        governance_accounts(backoffice)
    elif take == "5":
        governance_accounts(backoffice)
        committee_account(backoffice)
        registered_ai(stack.login(RESEARCHER_CIN), stack.login(AGENT_CIN))
        dossier_files()
    elif take == "6":
        governance_accounts(backoffice)
        committee_account(backoffice)
        staff(backoffice, "declarants-hopital", RSSI_CIN, "Nabil", "Cherkaoui",
              {"matricule_professionnel": "RSSI-DEMO-1", "affectations": [
                  {"etablissement_id": "CHU-RAB-01", "service_affectation": "RSSI"}]})
        staff(backoffice, "analystes-cert", ANALYST_CIN, "Anas", "Kettani",
              {"matricule_cert": "CERT-DEMO-1", "equipe_affectation": "TRIAGE"})
        state(ai=certified_ai())
    else:
        doctor_account(backoffice)
        desk_account(backoffice)
        pharmacy(backoffice)
        inpe =stack.claims(stack.login(DOCTOR_CIN))["inpe"]
        # Salma is an in-patient of this doctor today.
        stack.mongo("""
          db.consultations.updateOne({_id:'%s'}, {$set:{status:'in-progress', class:'IMP', type:'Hospitalisation',
            motif:'Douleur thoracique', startDate:new Date(Date.now() - 3 * 86400000),
            doctor:{inpe:'%s', nom:'Alami', prenom:'Mehdi', specialite:'Médecine interne'}}, $unset:{endDate:''}})
        """ % (STAY, inpe))


def up(take):
    if take not in TAKES:
        sys.exit("python demo.py up 1..6")
    down()
    use(take)
    say("--- building and starting take %s (the first build takes several minutes) ---" % take)
    subprocess.run(stack.COMPOSE + ["up", "-d", "--build"], check=True)
    say("--- waiting for the services ---")
    for url in [stack.ID + "/actuator/health", stack.MDP + "/health", "http://127.0.0.1:8761/actuator/health",
                "http://127.0.0.1:8080/actuator/health/liveness", "http://127.0.0.1:5174/"] + READY[take]:
        stack.wait(url)
    backoffice = stack.client_token("platform-backoffice", "backoffice-secret", "comptes.gestion")
    routed("/fhir/v1/mdp/Patient/pat-001", backoffice)
    if take == "2":
        routed("/api/v1/macert/evenements", backoffice)
    if take in ("4", "5", "6"):
        routed("/api/v1/ai-grc/registry", backoffice)
    if take in ("5", "6"):
        routed("/api/v1/certification/public/registry", backoffice)
    if take == "6":
        routed("/api/v1/macert/evenements", backoffice)
    say("--- loading the demo data ---")
    load(take)
    stack.mongo("db.audit_events.deleteMany({})")   # the access log starts empty
    if stack.failures:
        sys.exit("SETUP FAILED: %s" % stack.failures)
    state(take=take)
    say()
    say("Take %s is ready." % take)
    say("  Patient portal  http://localhost:5174   Stored data (mongo-express)  http://localhost:8081")
    say("  G1's registry   http://localhost:8761")
    if take == "1":
        say("  Space selector  http://localhost:5173   sign in with CIN %s (Salma, patient)" % SALMA_CIN)
    elif take == "2":
        say("  S3's UI         http://localhost:5176   sign in with CIN %s (Anas, CERT analyst)" % ANALYST_CIN)
        say("  Then: python demo.py reception")
    elif take == "4":
        say("  S1's screens    http://localhost:5175   CIN %s (Yasmine, researcher), then %s (Karim, agency)"
            % (RESEARCHER_CIN, AGENT_CIN))
    elif take == "5":
        say("  S2's screens    http://localhost:5175/ai-grc/my-ais")
        say("                  CIN %s (Yasmine, researcher), %s (Karim, evaluator), %s (Samira, committee)"
            % (RESEARCHER_CIN, AGENT_CIN, COMMITTEE_CIN))
        say("  Files to upload %s" % FILES)
    elif take == "6":
        say("  S3's UI         http://localhost:5176   CIN %s (Nabil, hospital RSSI), then %s (Anas, CERT analyst)"
            % (RSSI_CIN, ANALYST_CIN))
        say("  S2's screens    http://localhost:5175   CIN %s (Samira, certification committee)" % COMMITTEE_CIN)
        say("  RadioScan's identifier in S1, to paste in the declaration:  %s" % state()["ai"])
    else:
        say("  Patient portal  sign in with CIN %s (Salma), then tick the research consent" % SALMA_CIN)
        say("  Then: python demo.py discharge")
        say("  G2's pharmacy   http://localhost:5173/pharmacien/dispensation   CIN %s (Hind, pharmacist)," % PHARMACIST_CIN)
        say("                  in another browser than the portal's (else G1 signs the pharmacy in as Salma)")
    say("  Login codes:    python demo.py codes   (in a second window)")


def codes():
    current()
    say("Waiting for login codes (Ctrl+C to stop)...")
    pattern = r"One-time password for (\S+) \(account \d+\): (\d+)"
    seen = len(re.findall(pattern, stack.compose("logs", "--no-color", "ms-identite-ins")))
    try:
        while True:
            found = re.findall(pattern, stack.compose("logs", "--no-color", "ms-identite-ins"))
            for who, code in found[seen:]:
                say("  code for %s : %s" % (who, code))
            seen = len(found)
            time.sleep(1.5)
    except KeyboardInterrupt:
        pass


def audit(count=15):
    current()
    rows = json.loads(stack.mongo(
        "print(JSON.stringify(db.audit_events.find().sort({recorded:-1}).limit(%d).toArray()))" % int(count)))
    say("%-9s %-3s %-26s %-16s %-30s %s" % ("time", "op", "who", "role", "dossier", "reason"))
    for row in reversed(rows):
        agent, entity = row.get("agent") or {}, row.get("entity") or {}
        say("%-9s %-3s %-26s %-16s %-30s %s%s" % (
            str(row.get("recorded"))[11:19], row.get("action"), agent.get("identity"), agent.get("role") or "-",
            "%s %s" % (entity.get("resource") or "", entity.get("patient_id") or ""), row.get("reason"),
            "" if row.get("outcome") == "0" else "  REFUSED"))


def reception():
    current("2")
    say("The receptionist signs in at G1 (CIN + one-time code)...")
    token = stack.login(DESK_CIN)
    who = stack.claims(token)
    say("  signed in: account %s, %s, establishment %s" % (who["uid"], who["roles"][0], who["etablissement_actif"]))
    patients = ["pat-910"] + ["pat-%d" % n for n in range(920, 970)] + ["pat-001"]
    say("Opening %d patient dossiers through the gateway:" % len(patients))
    for number, patient in enumerate(patients, 1):
        status, _, body = stack.call("GET", API + "/Patient/" + patient, token=token)
        if status != 200:
            sys.exit("  %s answered %s %s" % (patient, status, body[:300]))
        name = json.loads(body)["name"][0]
        say("  %2d  %s  %-8s %s %s" % (number, status, patient, " ".join(name.get("given", [])), name.get("family")))
        time.sleep(0.05)
    say("...and once more (S3's investigation will have more than one page to read).")
    for patient in patients:
        stack.call("GET", API + "/Patient/" + patient, token=token)
    state(read_at=time.time())
    say()
    say("Done: %d dossiers by account %s. Now: python demo.py alerts" % (len(patients), who["uid"]))


def alerts():
    current("2")
    say("Alerts ms-mdp-clinique raised for S3 (Ctrl+C to stop):")
    seen, deadline = {}, time.time() + 240
    while time.time() < deadline:
        for row in stack.alert_rows():
            line = (row["status"], row["attempts"])
            if seen.get(row["_id"]) != line:
                if row["_id"] not in seen:
                    say("  %s queued. What we send (no patient name, no INS):" % row["type"])
                    say("    " + json.dumps(json.loads(row["payload"]), ensure_ascii=False))
                say("  %-26s %s (attempts: %s)" % (row["type"], row["status"], row["attempts"]))
                seen[row["_id"]] = line
        if len(seen) >= 2 and all(status == "SENT" for status, _ in seen.values()):
            # S3's investigation form ends at the minute it is opened: let that minute be after the reads.
            next_minute = (int(state().get("read_at", 0)) // 60 + 1) * 60
            time.sleep(max(0, next_minute + 2 - time.time()))
            say()
            say("Both accepted by S3. Open http://localhost:5176 and look at the incident.")
            return
        time.sleep(3)
    sys.exit("Not both SENT after 4 minutes. Check: docker compose -p %s logs ms-mdp-clinique" % PROJECT)


def g5(label, method, path, token, body=None):
    status, _, raw = stack.call(method, stack.DISCHARGE + path, token=token, body=body)
    say("  %s  %-6s %-58s %s" % (status, method, path, label))
    if status not in (200, 201):
        sys.exit(raw.decode("utf-8", "replace")[:1500])
    return json.loads(raw) if raw else {}


def discharge():
    current("3")
    token = stack.login(DOCTOR_CIN)
    say("Dr Alami prepares Salma's discharge in G5's service (it reads our dossier through the gateway):")
    created = g5("creates the discharge", "POST", "/api/v1/discharge", token,
                 {"encounterId": STAY, "patientIns": stack.INS})
    number = created["workflow"]["id"]
    base = "/api/v1/discharge/%s" % number
    g5("report", "PUT", base + "/report", token, {
        "admissionReason": "Douleur thoracique", "mainDiagnosis": "Hypertension artérielle",
        "clinicalEvolution": "Évolution favorable", "dischargeCondition": "Stable", "conclusion": "Sortie autorisée"})
    g5("report done", "POST", base + "/report/complete", token)
    medicine = lambda n, name, code: {"id": n, "medicationName": name, "medicationCode": code, "dosage": "500 mg",
                                      "dose": "1 comprimé", "frequency": "3 fois par jour", "route": "orale",
                                      "duration": "5 jours"}
    g5("prescription", "PUT", base + "/prescription", token, {"prescriptionRequired": True, "medications": [
        medicine("1", "Paracétamol", "N02BE01"), medicine("2", "Amoxicilline", "J01CA04")]})
    g5("prescription done", "POST", base + "/prescription/complete", token)
    g5("instructions", "PUT", base + "/instructions", token, {
        "generalRecommendations": "Repos", "warningSigns": "Fièvre", "complicationAction": "Consulter les urgences",
        "followUpRequired": False, "noFollowUpJustification": "Pas de suivi spécifique"})
    g5("instructions done", "POST", base + "/instructions/complete", token)
    g5("medical validation", "POST", base + "/validate", token, {"confirmed": True, "observations": "Patient stable"})
    say("The doctor closes the stay in our dossier (PATCH Encounter, ours: G5 does not close it):")
    end = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    status, _, body = stack.call("PATCH", API + "/Encounter/" + STAY, token=token, body={
        "resourceType": "Encounter", "status": "finished", "period": {"end": end}})
    say("  %s  PATCH  /fhir/v1/mdp/Encounter/%s" % (status, STAY))
    if status != 200:
        sys.exit(body.decode("utf-8", "replace")[:600])
    state(discharge=number)
    say()
    say("Discharge %s is waiting for the departure. Now: python demo.py departure" % number)


def departure():
    current("3")
    number = state().get("discharge") or sys.exit("First: python demo.py discharge")
    consent = stack.stored_consent("pat-900")["granted"]
    say("Salma's research consent: %s" % ("GRANTED" if consent else "not granted: nothing will go on Topic A"))
    token = stack.login(DESK_CIN)
    published = stack.offset(stack.TOPIC_A)
    say("Reception, in G5's service:")
    invoice = g5("invoice", "POST", "/api/reception/discharges/%s/invoice" % number, token)
    say("       invoice %s : %s %s" % (invoice.get("invoiceNumber"), invoice.get("totalAmount"), invoice.get("currency")))
    g5("departure confirmed", "POST", "/api/reception/discharges/%s/confirm-departure" % number, token)
    say("Waiting for G5 to publish on Topic B and for us to apply it...")
    event = "g5-discharge-%s-finalized-v1" % number
    if not stack.wait_for(lambda: stack.offset("g5.discharge.finalized") >= 1, 90) or not stack.applied(event):
        sys.exit("The discharge was not applied. Check: python demo.py topic B")
    stay = json.loads(stack.mongo("print(JSON.stringify(db.consultations.findOne({_id:'%s'})))" % STAY))
    say("Applied by ms-mdp-clinique (event %s):" % event)
    say("  visit report : %s" % ", ".join(s["title"] for s in stay["compte_rendu"]["sections"]))
    say("  prescriptions: %s" % ", ".join("%s %s" % (p["id"], p.get("medicament", "")) for p in stay["prescriptions"]))
    say("  stay status  : %s (G5's copy still said in-progress: ours wins)" % stay["status"])
    if consent:
        stack.wait_for(lambda: stack.offset(stack.TOPIC_A) > published, 30)
        say("  Topic A      : %d new message(s) for the research warehouse" % (stack.offset(stack.TOPIC_A) - published))
    say()
    say("Reload the patient portal. Then: python demo.py topic B / topic A / research, then G2's pharmacy")


def messages(topic):
    out = stack.compose("exec", "-T", "-e", "KAFKA_OPTS=-Dstdout.encoding=UTF-8", "kafka",
                        "/opt/kafka/bin/kafka-console-consumer.sh", "--bootstrap-server", "localhost:9092",
                        "--topic", topic, "--from-beginning", "--timeout-ms", "8000",
                        "--property", "print.headers=true", "--property", "print.key=true")
    return [line.split("\t", 2) for line in out.splitlines() if line.count("\t") >= 2]


def topic(letter):
    current()
    name = {"A": stack.TOPIC_A, "B": "g5.discharge.finalized",
            "C": "g2.dispensation.private.completed"}.get(letter.upper())   # the demo's pharmacy is a private one
    if not name:
        sys.exit("python demo.py topic A|B|C")
    found = messages(name)
    say("Topic %s  %s : %d message(s)" % (letter.upper(), name, len(found)))
    for headers, key, value in found:
        say()
        say("  key     : %s" % key)
        if headers != "NO_HEADERS":
            say("  headers : %s" % headers.replace(",", "\n            "))
        body = json.loads(value)
        bundle = body.get("bundle", body)
        if bundle.get("resourceType") == "Bundle":
            kinds = {}
            for entry in bundle["entry"]:
                kind = entry["resource"]["resourceType"]
                kinds[kind] = kinds.get(kind, 0) + 1
            say("  FHIR Bundle, %d bytes: %s" % (len(value.encode("utf-8")),
                                                  ", ".join("%s x%d" % item for item in sorted(kinds.items()))))
        else:
            say("  " + json.dumps(body, ensure_ascii=False, indent=2).replace("\n", "\n  "))


def warehouse(*command):
    return stack.compose("exec", "-T", "data-hub-postgres", *command)


def sql(query):
    out = warehouse("psql", "-U", "hdh", "-d", "hdh", "-At", "-F", "|", "-c", query)
    return [line.split("|") for line in out.splitlines()]


def research():
    current("3")
    published = stack.offset(stack.TOPIC_A)
    if not published:
        sys.exit("Nothing on Topic A yet: tick the research consent, then discharge and departure.")
    logged = lambda: int(sql("select count(*) from admin.journal_ingestion")[0][0])
    if not stack.wait_for(lambda: logged() >= published, 60):
        sys.exit("G3 has not processed Topic A. Check: docker compose -p %s logs ms-entrepot-omop-kafka" % PROJECT)
    say("G3's research warehouse (ms-entrepot-omop), read from its database.")
    say()
    say("Its ingestion log:")
    say("  %-9s %-7s %-12s %-9s %s" % ("time", "from", "pseudonym", "status", "region"))
    for row in sql("select to_char(recu_le at time zone 'UTC','HH24:MI:SS'), source, pseudonyme, statut, "
                   "array_to_string(regions, ',') from admin.journal_ingestion order by id"):
        say("  %-9s %-7s %-12s %-9s %s" % tuple(row))
    say()
    say("The person it stored:")
    for pseudonym, gender, born in sql("select person_source_value, gender_concept_id, year_of_birth "
                                       "from region_rabat.person"):
        say("  %s   gender concept %s   born %s" % (pseudonym, gender, born))
    tables = ["visit_occurrence", "condition_occurrence", "measurement", "drug_exposure", "procedure_occurrence"]
    counts = sql(" union all ".join("select '%s', count(*) from region_rabat.%s" % (t, t) for t in tables))
    say("Rows in region_rabat: " + ", ".join("%s %s" % tuple(row) for row in counts))
    say()
    dump = warehouse("pg_dump", "-U", "hdh", "-d", "hdh", "--data-only").lower()
    identity = ["Salma", "Benali", stack.INS, SALMA_CIN, "salma.benali@example.ma", "611111111"]
    found = [value for value in identity if value.lower() in dump]
    say("Searched G3's whole database for her name, INS, CIN, e-mail and phone: %s"
        % ("FOUND %s" % ", ".join(found) if found else "none of them is there."))
    if found:
        sys.exit(1)


COMMANDS = {"up": up, "down": down, "codes": codes, "audit": audit, "reception": reception, "alerts": alerts,
            "discharge": discharge, "departure": departure, "topic": topic, "research": research}

if __name__ == "__main__":
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(encoding="utf-8", errors="replace")
    if len(sys.argv) < 2 or sys.argv[1] not in COMMANDS:
        sys.exit(__doc__)
    COMMANDS[sys.argv[1]](*sys.argv[2:])
