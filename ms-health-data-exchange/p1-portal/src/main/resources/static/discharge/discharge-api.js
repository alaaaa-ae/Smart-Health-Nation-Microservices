(function (root) {
  "use strict";
  const types = ["REPORT", "PRESCRIPTION", "MEDICAL_DECISION", "INSTRUCTIONS"];
  const makeSteps = statuses => types.map((stepType, i) => ({ id: i + 1, stepType, status: statuses[i], completedAt: null, completedBy: null, updatedAt: null }));
  const fixture = (id, name, encounterId, status, statuses, blocked = false) => ({
    workflow: { id, patientIns: `INS-DEMO-00${id}`, encounterId, doctorInpe: "TEST-INPE-001", hospitalId: "HOSP-001", status, createdAt: "2026-12-01T08:00:00Z" },
    steps: makeSteps(statuses), name, blocked,
    context: { patient: { firstName: name.split(" ")[0], lastName: name.split(" ").slice(1).join(" "), patientIns: `INS-DEMO-00${id}` },
      encounter: { encounterId, department: "Cardiologie", admissionDate: "2026-12-01T08:00:00Z", hospitalId: "HOSP-001", doctorInpe: "TEST-INPE-001", status: "in-progress" } }
  });
  function createDemoApi() {
    const reports = new Map();
    const prescriptions = new Map();
    const instructions = new Map();
    const decisions = new Map();
    const decisionDrafts = new Map();
    const labels = { REPORT:"Compte rendu de sortie", PRESCRIPTION:"Ordonnance de sortie", INSTRUCTIONS:"Consignes de sortie", MEDICAL_DECISION:"Décision médicale" };
    const simulatedChecklist = row => {
      const prerequisites=row.steps.map(s=>{const satisfied=s.status==="COMPLETED" || (s.stepType==="PRESCRIPTION" && s.status==="NOT_APPLICABLE");const draftExists=s.stepType==="REPORT"?reports.has(String(row.workflow.id)):s.stepType==="PRESCRIPTION"?prescriptions.has(String(row.workflow.id)):s.stepType==="INSTRUCTIONS"?instructions.has(String(row.workflow.id)):false;return {stepType:s.stepType,label:labels[s.stepType],stepStatus:s.status,result:satisfied?"SATISFIED":"PENDING",satisfied,editable:true,draftExists};});
      const count=prerequisites.filter(p=>p.satisfied).length;
      const blockingReasons=prerequisites.filter(p=>!p.satisfied && p.stepType!=="MEDICAL_DECISION").map(p=>({code:p.stepType+"_INCOMPLETE",message:p.label+" à compléter.",stepType:p.stepType,anomaly:false}));
      return {dischargeId:row.workflow.id,workflowStatus:row.workflow.status,progressPercentage:count*25,totalSteps:4,satisfiedSteps:count,readyForMedicalDecision:!row.blocked && !blockingReasons.length && ["PREPARING","WAITING_MEDICAL_VALIDATION"].includes(row.workflow.status) && row.steps.find(s=>s.stepType==="MEDICAL_DECISION").status==="PENDING",blocked:!!row.blocked,prerequisites,blockingReasons,simulated:true};
    };
    let rows = [
      fixture(1, "Sara El Idrissi", "ENC-TNG-2025-0842", "PREPARING", ["PENDING", "COMPLETED", "PENDING", "COMPLETED"]),
      fixture(2, "Imane Chraïbi", "ENC-TNG-2025-0828", "WAITING_DEPARTURE", ["COMPLETED", "NOT_APPLICABLE", "COMPLETED", "COMPLETED"]),
      fixture(3, "Omar Benjelloun", "ENC-TNG-2025-0819", "PREPARING", ["PENDING", "COMPLETED", "PENDING", "COMPLETED"], true),
      fixture(4, "Mehdi Lahlou", "ENC-TNG-2025-0794", "WAITING_MEDICAL_VALIDATION", ["COMPLETED", "COMPLETED", "PENDING", "COMPLETED"])
    ];
    return {
      mode: "mock",
      async getTracking(params) {
        let items = await this.getMyDischarges();
        const q=(params.query || '').toLocaleLowerCase(), department=(params.department || '').toLocaleLowerCase();
        items=items.map(x => ({...x, department:'Cardiologie', administrative:{departureConfirmedAt:null,invoiceStatus:'NOT_CREATED'}})).filter(x =>
          (!q || (params.searchBy === 'name' ? [x.name] : params.searchBy === 'ins' ? [x.workflow.patientIns] : params.searchBy === 'encounter' ? [x.workflow.encounterId] : [x.name,x.workflow.patientIns,x.workflow.encounterId]).some(v => (v || '').toLocaleLowerCase().includes(q))) &&
          (!department || x.department.toLocaleLowerCase().includes(department)) &&
          (!params.from || (x.workflow.createdAt || '').slice(0,10)>=params.from) && (!params.to || (x.workflow.createdAt || '').slice(0,10)<=params.to));
        const count=s=>items.filter(x=>x.workflow.status===s).length;
        const statistics={preparing:count('PREPARING'),waitingValidation:count('WAITING_MEDICAL_VALIDATION'),ready:count('WAITING_DEPARTURE'),blocked:items.filter(x=>x.blocked).length,completed:count('COMPLETED')};
        items=items.filter(x=>params.status==='all' || (params.status==='blocked' ? x.blocked : x.workflow.status===params.status));
        items.sort((a,b)=>(params.direction==='asc'?1:-1)*((a.workflow.createdAt || '').localeCompare(b.workflow.createdAt || '') || a.workflow.id-b.workflow.id));
        const page=Number(params.page), size=Number(params.size);
        return {content:items.slice(page*size,(page+1)*size),page,size,totalElements:items.length,totalPages:Math.ceil(items.length/size),statistics,dpiUnavailable:false};
      },
      async getTrackingDetail(id) { const row=await this.getDischargeById(id); return {departureConfirmedAt:row.workflow.departureConfirmedAt || null,invoiceStatus:'NOT_CREATED'}; },
      async getMyDischarges() { return rows.map(row => {const c=simulatedChecklist(row);return {workflow:row.workflow,steps:row.steps,name:row.name,blocked:row.blocked,summary:{progressPercentage:c.progressPercentage,missingSteps:c.prerequisites.filter(p=>!p.satisfied).map(p=>p.label),blocked:row.blocked,verificationComplete:false}};}); },
      async getDischargeById(id) { const row = rows.find(item => String(item.workflow.id) === String(id)); if (!row) throw new Error("NOT_FOUND"); return row; },
      async getDischargeContext(id) { return (await this.getDischargeById(id)).context; },
      async getChecklist(id) { return simulatedChecklist(await this.getDischargeById(id)); },
      async getReport(id) { const row = await this.getDischargeById(id); return reports.get(String(id)) || { context: row.context, content: {}, draftExists: false, completed: false, editable: true }; },
      async saveReport(id, content) { const report = await this.getReport(id); const row = await this.getDischargeById(id); row.steps.find(s => s.stepType === "REPORT").status = "PENDING"; const next = { ...report, content, draftExists: true, completed: false, updatedAt: new Date().toISOString() }; reports.set(String(id), next); return next; },
      async completeReport(id) { const report = await this.getReport(id); for (const key of ["admissionReason", "mainDiagnosis", "clinicalEvolution", "dischargeCondition", "conclusion"]) if (!report.content[key]?.trim()) throw new Error("Renseignez les champs obligatoires."); const row = await this.getDischargeById(id); row.steps.find(s => s.stepType === "REPORT").status = "COMPLETED"; const next = { ...report, completed: true }; reports.set(String(id), next); return next; },
      async getPrescription(id) { const row = await this.getDischargeById(id); return prescriptions.get(String(id)) || { context: row.context, referenceTreatments: [], content: {medications: []}, draftExists: false, status: "PENDING", editable: true }; },
      async savePrescription(id, content) { const old = await this.getPrescription(id), row = await this.getDischargeById(id); row.steps.find(s => s.stepType === "PRESCRIPTION").status = "PENDING"; const next = { ...old, content, draftExists: true, status: "PENDING" }; prescriptions.set(String(id),next); return next; },
      async completePrescription(id) { const old = await this.getPrescription(id), row = await this.getDischargeById(id); if (!old.content.medications?.length) throw new Error("Ajoutez un médicament."); row.steps.find(s => s.stepType === "PRESCRIPTION").status = "COMPLETED"; const next = { ...old, status: "COMPLETED" }; prescriptions.set(String(id),next); return next; },
      async prescriptionNotApplicable(id, justification) { if (!justification?.trim()) throw new Error("Une justification est requise."); const old = await this.getPrescription(id), row = await this.getDischargeById(id); row.steps.find(s => s.stepType === "PRESCRIPTION").status = "NOT_APPLICABLE"; const next = { ...old, content: {prescriptionRequired:false, medications:[], justification}, draftExists:true, status:"NOT_APPLICABLE" }; prescriptions.set(String(id),next); return next; },
      async getInstructions(id) { const row = await this.getDischargeById(id); return instructions.get(String(id)) || { context: row.context, content: {}, draftExists:false, completed:false, editable:true }; },
      async saveInstructions(id,content) { const old=await this.getInstructions(id), row=await this.getDischargeById(id); row.steps.find(s=>s.stepType === "INSTRUCTIONS").status="PENDING"; const next={...old,content,draftExists:true,completed:false,updatedAt:new Date().toISOString()}; instructions.set(String(id),next); return next; },
      async completeInstructions(id) { const old=await this.getInstructions(id), c=old.content; if(!c.generalRecommendations?.trim() || !c.warningSigns?.trim() || !c.complicationAction?.trim() || c.followUpRequired == null || (c.followUpRequired && (!c.followUpDepartment?.trim() || (!c.followUpDate && !c.followUpInstructions?.trim()))) || (!c.followUpRequired && !c.noFollowUpJustification?.trim())) throw new Error("Renseignez les champs obligatoires."); const row=await this.getDischargeById(id); row.steps.find(s=>s.stepType === "INSTRUCTIONS").status="COMPLETED"; const next={...old,completed:true}; instructions.set(String(id),next); return next; },
      async validateDischarge(id,confirmed,observations) { const row=await this.getDischargeById(id), check=simulatedChecklist(row); if(!confirmed || !check.readyForMedicalDecision) throw new Error("Confirmation ou prérequis manquants."); const date=new Date().toISOString(); row.workflow.status="WAITING_DEPARTURE";row.workflow.medicalValidatedAt=date;row.steps.find(s=>s.stepType==="MEDICAL_DECISION").status="COMPLETED"; const result={dischargeId:id,status:row.workflow.status,progressPercentage:100,medicalValidatedAt:date,completedBy:"DOC-LOCAL-001",localSimulation:true,publishedToG4:false,observations};decisions.set(String(id),result); for(const m of [reports,prescriptions,instructions]) {const d=m.get(String(id)); if(d)m.set(String(id),{...d,editable:false});}return result; },
      async getDecision(id) { const result=decisions.get(String(id));if(!result)throw new Error("Décision indisponible.");return result; },
      async getDecisionDraft(id) { return decisionDrafts.get(String(id)) || {dischargeId:id,observations:"",updatedBy:null,updatedAt:null}; },
      async saveDecisionDraft(id,observations) { const row=await this.getDischargeById(id);if(!["PREPARING","WAITING_MEDICAL_VALIDATION"].includes(row.workflow.status))throw new Error("Le dossier ne peut plus être modifié.");const draft={dischargeId:id,observations,updatedBy:"DOC-LOCAL-001",updatedAt:new Date().toISOString()};decisionDrafts.set(String(id),draft);return draft; },
      async createDischarge(encounterId) {
        if (rows.some(row => row.workflow.encounterId === encounterId)) throw new Error("ALREADY_EXISTS");
        if (encounterId !== "ENC-001") throw new Error("NOT_FOUND");
        const item = fixture(Math.max(...rows.map(row => row.workflow.id), 0) + 1, "Patient Test", encounterId, "PREPARING", types.map(() => "PENDING"));
        item.workflow.patientIns = "TEST-INS-001"; item.context.patient.patientIns = "TEST-INS-001";
        rows.push(item); return item;
      }
    };
  }
  function createApi(mode, request) {
    if (mode === "mock") return createDemoApi();
    if (mode !== "api" && mode !== "local") throw new Error("Mode de sortie non configuré.");
    return {
      mode,
      getTracking(params) { return request(`/discharge/my/tracking?${new URLSearchParams(params)}`); },
      getTrackingDetail(id) { return request(`/discharge/${encodeURIComponent(id)}/tracking`); },
      async getMyDischarges() { const page = await request("/discharge/my/summary?size=100"); return page.content.map(row => ({ workflow:row.workflow, summary:row.summary, blocked:row.summary.blocked === true })); },
      getDischargeById(id) { return request(`/discharge/${encodeURIComponent(id)}`); },
      getDischargeContext(id) { return request(`/discharge/${encodeURIComponent(id)}/context`); },
      getChecklist(id) { return request(`/discharge/${encodeURIComponent(id)}/checklist`); },
      validateDischarge(id, confirmed, observations) { return request(`/discharge/${encodeURIComponent(id)}/validate`, { method:"POST", body:JSON.stringify({confirmed,observations}) }); },
      getDecision(id) { return request(`/discharge/${encodeURIComponent(id)}/decision`); },
      getDecisionDraft(id) { return request(`/discharge/${encodeURIComponent(id)}/decision/draft`); },
      saveDecisionDraft(id, observations) { return request(`/discharge/${encodeURIComponent(id)}/decision/draft`, { method:"PUT", body:JSON.stringify({observations}) }); },
      getReport(id) { return request(`/discharge/${encodeURIComponent(id)}/report`); },
      saveReport(id, content) { return request(`/discharge/${encodeURIComponent(id)}/report`, { method: "PUT", body: JSON.stringify(content) }); },
      completeReport(id) { return request(`/discharge/${encodeURIComponent(id)}/report/complete`, { method: "POST" }); },
      getPrescription(id) { return request(`/discharge/${encodeURIComponent(id)}/prescription`); },
      savePrescription(id, content) { return request(`/discharge/${encodeURIComponent(id)}/prescription`, { method: "PUT", body: JSON.stringify(content) }); },
      completePrescription(id) { return request(`/discharge/${encodeURIComponent(id)}/prescription/complete`, { method: "POST" }); },
      prescriptionNotApplicable(id, justification, confirmReplacement) { return request(`/discharge/${encodeURIComponent(id)}/prescription/not-applicable`, { method: "POST", body: JSON.stringify({justification, confirmReplacement}) }); },
      getInstructions(id) { return request(`/discharge/${encodeURIComponent(id)}/instructions`); },
      saveInstructions(id, content) { return request(`/discharge/${encodeURIComponent(id)}/instructions`, { method: "PUT", body: JSON.stringify(content) }); },
      completeInstructions(id) { return request(`/discharge/${encodeURIComponent(id)}/instructions/complete`, { method: "POST" }); },
      createDischarge(encounterId, patientIns) { return request("/discharge", { method: "POST", body: JSON.stringify({ encounterId, patientIns }) }); }
    };
  }
  root.G5DischargeApi = { createApi, createDemoApi, demoUser: Object.freeze({ displayName: "Dr Youssef Amrani", role: "MEDECIN" }) };
})(typeof window === "undefined" ? globalThis : window);
