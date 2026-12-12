package com.g5.scribe;
import com.g5.scribe.client.G4DpiFhirClient;
import com.g5.scribe.domain.ScribeDraft;
import com.g5.scribe.repository.ScribeDraftRepository;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.mock.web.MockMultipartFile;
import java.time.Instant;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class MedicalScribeWorkflowTest {
 @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired ScribeDraftRepository drafts;
  @MockitoBean G4DpiFhirClient g4;
 @org.springframework.test.context.bean.override.mockito.MockitoSpyBean com.g5.scribe.client.SpeechToTextClient speechClient;
 @org.springframework.test.context.bean.override.mockito.MockitoSpyBean com.g5.scribe.client.ClinicalStructuringClient structurer;
 static final String BASE="/api/v1/scribe/jobs";
 static final String REPORT="{\"motif\":\"Suivi fictif\",\"observations\":\"Fatigue fictive\",\"evaluation\":\"A evaluer\",\"plan\":\"Suivi\"}";
 private MockHttpServletRequestBuilder doctor(MockHttpServletRequestBuilder r){return r.with(user("INPE-TEST").roles("MEDECIN"));}
 private String createJob() throws Exception {
  var r=mvc.perform(doctor(post(BASE)).contentType("application/json").content("{\"patientIns\":\"INS-FICTIF-001\",\"encounterId\":\"CONSULT-FICTIVE-001\"}"))
   .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("CREATED")).andReturn();
    String id=mapper.readTree(r.getResponse().getContentAsString()).get("id").asText();
  mvc.perform(doctor(post(BASE+"/"+id+"/recording-authorization")).contentType("application/json").content("{\"confirmed\":true}")).andExpect(status().isOk());
  return id;
 }
 private String transcribed() throws Exception {
  String id=createJob();
  mvc.perform(multipart(BASE+"/"+id+"/audio").file(new MockMultipartFile("audio","demo.webm","audio/webm",new byte[]{1,2,3})).with(user("INPE-TEST").roles("MEDECIN")))
   .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("TRANSCRIBED")).andExpect(jsonPath("$.transcription").isNotEmpty());return id;
 }
 private String ready() throws Exception {
  String id=transcribed();mvc.perform(doctor(post(BASE+"/"+id+"/structure"))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT_READY"));return id;
 }
 private String validated() throws Exception {
  String id=ready();mvc.perform(doctor(post(BASE+"/"+id+"/validate")).contentType("application/json").content("{\"confirmed\":true}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.validatedBy").value("INPE-TEST")).andExpect(jsonPath("$.validatedAt").isNotEmpty());return id;
 }
  @Test void listAndResumeDraft() throws Exception {
  String id=ready();mvc.perform(doctor(get(BASE).param("q","CONSULT-FICTIVE-001"))).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").isNumber()).andExpect(jsonPath("$.counts.DRAFT_READY").isNumber());
  mvc.perform(doctor(get(BASE+"/"+id+"/draft"))).andExpect(status().isOk()).andExpect(jsonPath("$.histoire_clinique").isNotEmpty());
 }
 @Test void noRecordingWithoutAuthorization() throws Exception {
  var r=mvc.perform(doctor(post(BASE)).contentType("application/json").content("{\"patientIns\":\"INS-FICTIF-001\",\"encounterId\":\"CONSULT-FICTIVE-001\"}")).andExpect(status().isCreated()).andReturn();
  String id=mapper.readTree(r.getResponse().getContentAsString()).path("id").asText();
  mvc.perform(multipart(BASE+"/"+id+"/audio").file(new MockMultipartFile("audio","demo.webm","audio/webm",new byte[]{1,2,3})).with(user("INPE-TEST").roles("MEDECIN"))).andExpect(status().isConflict());
 }
 @Test void unknownConsultationForbidden() throws Exception {
  mvc.perform(doctor(post(BASE)).contentType("application/json").content("{\"patientIns\":\"INS-UNKNOWN\",\"encounterId\":\"OTHER\"}")).andExpect(status().isForbidden());
 }
 @Test void revisionRequiresNewValidation() throws Exception {
  String id=validated();mvc.perform(doctor(post(BASE+"/"+id+"/revisions"))).andExpect(status().isOk()).andExpect(jsonPath("$.revisionOf").value(id)).andExpect(jsonPath("$.validatedAt").doesNotExist()).andExpect(jsonPath("$.status").value("DRAFT_READY"));
 }
 @Test void dischargeHandoffCannotPublishFromScribe() throws Exception {
  var r=mvc.perform(doctor(post(BASE)).contentType("application/json").content("{\"patientIns\":\"INS-FICTIF-001\",\"encounterId\":\"CONSULT-FICTIVE-001\",\"sourceWorkflow\":\"HOSPITAL_DISCHARGE\"}")).andExpect(status().isCreated()).andReturn();
  String id=mapper.readTree(r.getResponse().getContentAsString()).path("id").asText();
  mvc.perform(doctor(get(BASE+"/"+id+"/handoff"))).andExpect(status().isConflict());
  mvc.perform(doctor(post(BASE+"/"+id+"/recording-authorization")).contentType("application/json").content("{\"confirmed\":true}"));
  mvc.perform(multipart(BASE+"/"+id+"/audio").file(new MockMultipartFile("audio","demo.webm","audio/webm",new byte[]{1})).with(user("INPE-TEST").roles("MEDECIN"))).andExpect(status().isOk());
  mvc.perform(doctor(post(BASE+"/"+id+"/structure"))).andExpect(status().isOk());
  mvc.perform(doctor(put(BASE+"/"+id+"/draft")).contentType("application/json").content(REPORT)).andExpect(status().isOk());
  mvc.perform(doctor(post(BASE+"/"+id+"/validate")).contentType("application/json").content("{\"confirmed\":true}")).andExpect(status().isOk());
  mvc.perform(doctor(post(BASE+"/"+id+"/publish"))).andExpect(status().isConflict());
  mvc.perform(doctor(get(BASE+"/"+id+"/handoff"))).andExpect(status().isOk())
   .andExpect(jsonPath("$.published").value(false)).andExpect(jsonPath("$.idempotencyKey").value(id))
   .andExpect(jsonPath("$.patientIns").value("INS-FICTIF-001"))
   .andExpect(jsonPath("$.encounterId").value("CONSULT-FICTIVE-001"))
   .andExpect(jsonPath("$.validatedBy").value("INPE-TEST"))
   .andExpect(jsonPath("$.validatedAt").isNotEmpty())
   .andExpect(jsonPath("$.draft.motif_consultation").value("Suivi fictif"));
 }
  @Test void generationFailureIsPersistedAndRetriable() throws Exception {
  String id=transcribed();doThrow(new com.g5.scribe.exception.AiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,"AI_RATE_LIMIT","Quota Groq atteint")).doCallRealMethod().when(structurer).structure(anyString());
  mvc.perform(doctor(post(BASE+"/"+id+"/structure"))).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.status").value("GENERATION_FAILED")).andExpect(jsonPath("$.errorCode").value("AI_RATE_LIMIT"));
  mvc.perform(doctor(get(BASE+"/"+id))).andExpect(jsonPath("$.transcription").isNotEmpty()).andExpect(jsonPath("$.lastError").value("Quota Groq atteint"));
  mvc.perform(doctor(post(BASE+"/"+id+"/structure"))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT_READY"));
 }
 @Test void concurrentPublicationCreatesOneEffect() throws Exception {
  String id=validated();var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
  try{
   java.util.concurrent.Callable<Integer> publish=()->mvc.perform(doctor(post(BASE+"/"+id+"/publish"))).andReturn().getResponse().getStatus();
   var a=pool.submit(publish);var b=pool.submit(publish);assertThat(java.util.List.of(a.get(),b.get())).containsExactlyInAnyOrder(200,409);verify(g4,times(1)).simulatePublication(eq(id),any());
  }finally{pool.shutdownNow();}
 }
  @Test void recordingCanBeAuthorizedAgainAfterDraft() throws Exception {
  String id=ready();mvc.perform(doctor(post(BASE+"/"+id+"/recording-authorization")).contentType("application/json").content("{\"confirmed\":true}")).andExpect(status().isOk());
  mvc.perform(multipart(BASE+"/"+id+"/audio").file(new MockMultipartFile("audio","demo.webm","audio/webm",new byte[]{1,2})).with(user("INPE-TEST").roles("MEDECIN"))).andExpect(status().isConflict());
  mvc.perform(multipart(BASE+"/"+id+"/audio").file(new MockMultipartFile("audio","demo.webm","audio/webm",new byte[]{1,2})).param("replaceExisting","true").with(user("INPE-TEST").roles("MEDECIN"))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("TRANSCRIBED")).andExpect(jsonPath("$.draft").doesNotExist());
 }
 @Test void reformulationOnlyProposesAndValidatedVersionIsProtected() throws Exception {
  String id=ready();var current=mvc.perform(doctor(get(BASE+"/"+id+"/draft"))).andReturn().getResponse().getContentAsString();
  mvc.perform(doctor(post(BASE+"/"+id+"/reformulate")).contentType("application/json").content("{\"currentDraft\":"+current+"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.current").isNotEmpty()).andExpect(jsonPath("$.proposed").isNotEmpty());
  mvc.perform(doctor(get(BASE+"/"+id+"/draft"))).andExpect(content().json(current));
  mvc.perform(doctor(post(BASE+"/"+id+"/validate")).contentType("application/json").content("{\"confirmed\":true}"));
  mvc.perform(doctor(post(BASE+"/"+id+"/reformulate")).contentType("application/json").content("{\"currentDraft\":"+current+"}"))
   .andExpect(status().isConflict());
 }
 @Test void staleDraftSaveIsRejected() throws Exception {
  String id=ready();var current=mvc.perform(doctor(get(BASE+"/"+id))).andReturn();long version=mapper.readTree(current.getResponse().getContentAsString()).path("version").asLong();
  mvc.perform(doctor(put(BASE+"/"+id+"/draft")).header("If-Match",version).contentType("application/json").content(REPORT)).andExpect(status().isOk());
  mvc.perform(doctor(put(BASE+"/"+id+"/draft")).header("If-Match",version).contentType("application/json").content(REPORT)).andExpect(status().isConflict());
 }
 private String pdfText(String id) throws Exception {
  var response=mvc.perform(doctor(get(BASE+"/"+id+"/pdf"))).andExpect(status().isOk()).andExpect(content().contentType("application/pdf")).andExpect(header().string("Cache-Control","no-store")).andReturn().getResponse();
    try(var doc=org.apache.pdfbox.Loader.loadPDF(response.getContentAsByteArray())){
   String text=new org.apache.pdfbox.text.PDFTextStripper().getText(doc);String kind=text.contains("BROUILLON")?"draft":"validated";
   java.nio.file.Files.write(java.nio.file.Path.of("target","pdf-"+kind+"-check.pdf"),response.getContentAsByteArray());
   javax.imageio.ImageIO.write(new org.apache.pdfbox.rendering.PDFRenderer(doc).renderImageWithDPI(0,100),"png",java.nio.file.Path.of("target","pdf-"+kind+"-check.png").toFile());return text;
  }
 }
 @Test void pdfDraftAndValidatedVersionAreDistinctAndNeverPublish() throws Exception {
  String id=ready();mvc.perform(doctor(put(BASE+"/"+id+"/draft")).contentType("application/json").content(REPORT)).andExpect(status().isOk());
  assertThat(pdfText(id)).contains("BROUILLON","NON VALIDÉ","Suivi fictif","Maroc Smart Health Nation","Page 1");
  mvc.perform(doctor(post(BASE+"/"+id+"/validate")).contentType("application/json").content("{\"confirmed\":true}")).andExpect(status().isOk());
  String validatedText=pdfText(id);assertThat(validatedText).contains("COMPTE RENDU VALIDÉ","Médecin validateur : Non renseigné").doesNotContain("BROUILLON","INPE-TEST");
  mvc.perform(doctor(put(BASE+"/"+id+"/draft")).contentType("application/json").content(REPORT)).andExpect(status().isConflict());assertThat(pdfText(id)).isEqualTo(validatedText);verifyNoInteractions(g4);
 }
 @Test void pdfHasPaginationForLongFrenchTextAndKeepsItsEnd() throws Exception {
  String id=ready();var report=new java.util.LinkedHashMap<String,String>();for(String field:com.g5.scribe.client.real.GroqClinicalStructuringClient.FIELDS)report.put(field,"Non précisé");report.put("examen_observations","Évaluation fictive : température à 38 degrés. ".repeat(300)+"FIN DU TEXTE LONG");
  mvc.perform(doctor(put(BASE+"/"+id+"/draft")).contentType("application/json").content(mapper.writeValueAsString(report))).andExpect(status().isOk());
  var result=mvc.perform(doctor(get(BASE+"/"+id+"/pdf"))).andExpect(status().isOk()).andReturn();
  try(var doc=org.apache.pdfbox.Loader.loadPDF(result.getResponse().getContentAsByteArray())){assertThat(doc.getNumberOfPages()).isGreaterThan(1);assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(doc)).contains("température","FIN DU TEXTE LONG","Page 2");}
 }
 @Test void pdfUnauthorizedAndAbsentDraftRejected() throws Exception {
  String id=createJob();mvc.perform(doctor(get(BASE+"/"+id+"/pdf"))).andExpect(status().isConflict());mvc.perform(get(BASE+"/"+id+"/pdf").with(user("RECEPTION").roles("RECEPTIONIST"))).andExpect(status().isForbidden());
 }
  @Test void failedReplacementKeepsSavedDraftAndTranscription() throws Exception {
  String id=ready();var original=mvc.perform(doctor(get(BASE+"/"+id+"/draft"))).andReturn().getResponse().getContentAsString();
  doThrow(new com.g5.scribe.exception.AiException(org.springframework.http.HttpStatus.BAD_GATEWAY,"AI_UNAVAILABLE","Fournisseur indisponible")).when(speechClient).transcribe(any(byte[].class),anyString());
  mvc.perform(multipart(BASE+"/"+id+"/audio").file(new MockMultipartFile("audio","demo.webm","audio/webm",new byte[]{1,2})).param("replaceExisting","true").with(user("INPE-TEST").roles("MEDECIN"))).andExpect(status().isBadGateway()).andExpect(jsonPath("$.status").value("DRAFT_READY")).andExpect(jsonPath("$.transcription").isNotEmpty());
  mvc.perform(doctor(get(BASE+"/"+id+"/draft"))).andExpect(content().json(original));
 }
 @Test void presentationIsSavedAndFrozenAfterValidation() throws Exception {
  String id=ready();mvc.perform(doctor(put(BASE+"/"+id+"/presentation")).contentType("application/json").content("{\"template\":\"SOAP\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.reportTemplate").value("SOAP"));
  mvc.perform(doctor(get(BASE+"/"+id))).andExpect(jsonPath("$.reportTemplate").value("SOAP"));
  assertThat(pdfText(id)).contains("NOTE CLINIQUE SOAP","Informations subjectives","Observations objectives","Plan et conduite à tenir");
  mvc.perform(doctor(post(BASE+"/"+id+"/validate")).contentType("application/json").content("{\"confirmed\":true}")).andExpect(status().isOk());
  mvc.perform(doctor(put(BASE+"/"+id+"/presentation")).contentType("application/json").content("{\"template\":\"CONSULTATION\"}")).andExpect(status().isConflict());
  mvc.perform(doctor(post(BASE+"/"+id+"/revisions"))).andExpect(status().isOk()).andExpect(jsonPath("$.reportTemplate").value("SOAP"));
 }
 @Test void fictitiousDataConfirmationIsRecordedByServer() throws Exception {
  String id=createJob();mvc.perform(doctor(post(BASE+"/"+id+"/data-use")).contentType("application/json").content("{\"confirmed\":true}")).andExpect(status().isOk()).andExpect(jsonPath("$.fictitiousDataConfirmedAt").isNotEmpty());
  mvc.perform(doctor(post(BASE+"/"+id+"/data-use")).contentType("application/json").content("{\"confirmed\":false}")).andExpect(status().isBadRequest());
 }
 @Test void invalidRewriteStyleIsRejected() throws Exception {
  String id=ready();String current=mvc.perform(doctor(get(BASE+"/"+id+"/draft"))).andReturn().getResponse().getContentAsString();
  mvc.perform(doctor(post(BASE+"/"+id+"/reformulate")).contentType("application/json").content("{\"currentDraft\":"+current+",\"style\":\"INVENT_DIAGNOSIS\"}"))
   .andExpect(status().isBadRequest());
 }
 @Test void configurationExposesCapabilitiesWithoutSecret() throws Exception {
  mvc.perform(doctor(get("/api/v1/scribe/configuration"))).andExpect(status().isOk()).andExpect(jsonPath("$.workflowVersion").value(3)).andExpect(jsonPath("$.features.templates").value(true)).andExpect(jsonPath("$.apiKey").doesNotExist());
 }
 @Test void createsJob() throws Exception {createJob();}
 @Test void mockTranscription() throws Exception {transcribed();}
 @Test void correctsTranscription() throws Exception {
  String id=transcribed();mvc.perform(doctor(put(BASE+"/"+id+"/transcription")).contentType("application/json").content("{\"text\":\"Texte corrige fictif\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.transcription").value("Texte corrige fictif"));
 }
 @Test void generatesDraft() throws Exception {ready();}
 @Test void editsDraft() throws Exception {
  String id=ready();mvc.perform(doctor(put(BASE+"/"+id+"/draft")).contentType("application/json").content(REPORT))
   .andExpect(status().isOk()).andExpect(jsonPath("$.draft.motif_consultation").value("Suivi fictif"));
 }
 @Test void validatesWithDoctorIdentity() throws Exception {validated();}
 @Test void receptionistCannotValidateOrEdit() throws Exception {
  String id=ready();mvc.perform(post(BASE+"/"+id+"/validate").with(user("RECEPTION").roles("RECEPTIONIST")).contentType("application/json").content("{\"confirmed\":true}"))
   .andExpect(status().isForbidden());
  mvc.perform(put(BASE+"/"+id+"/draft").with(user("RECEPTION").roles("RECEPTIONIST")).contentType("application/json").content(REPORT)).andExpect(status().isForbidden());
 }
 @Test void blocksPublicationBeforeValidation() throws Exception {
  String id=ready();mvc.perform(doctor(post(BASE+"/"+id+"/publish"))).andExpect(status().isConflict());verifyNoInteractions(g4);
 }
 @Test void rejectsInvalidTransitions() throws Exception {
  String id=createJob();mvc.perform(doctor(post(BASE+"/"+id+"/structure"))).andExpect(status().isConflict());
 }
 @Test void g4FailurePreservesDraftAndAllowsRetry() throws Exception {
  String id=validated();doThrow(new IllegalStateException("panne simulee")).doNothing().when(g4).simulatePublication(eq(id),any());
  mvc.perform(doctor(post(BASE+"/"+id+"/publish"))).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.status").value("PUBLICATION_FAILED"));
  mvc.perform(doctor(get(BASE+"/"+id))).andExpect(jsonPath("$.draft").isNotEmpty()).andExpect(jsonPath("$.validatedBy").value("INPE-TEST"));
  mvc.perform(doctor(post(BASE+"/"+id+"/publish"))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLICATION_SIMULATED"));
 }
 @Test void cannotPublishTwice() throws Exception {
  String id=validated();mvc.perform(doctor(post(BASE+"/"+id+"/publish"))).andExpect(status().isOk()).andExpect(jsonPath("$.simulated").value(true));
  mvc.perform(doctor(post(BASE+"/"+id+"/publish"))).andExpect(status().isConflict());verify(g4,times(1)).simulatePublication(eq(id),any());
 }
 @Test void expirationBlocksValidationAndHidesDraft() throws Exception {
  String id=ready();ScribeDraft d=drafts.findByJobId(id).orElseThrow();d.expiresAt=Instant.now().minusSeconds(1);drafts.save(d);
  mvc.perform(doctor(post(BASE+"/"+id+"/validate")).contentType("application/json").content("{\"confirmed\":true}")).andExpect(status().isGone());
  mvc.perform(doctor(get(BASE+"/"+id))).andExpect(jsonPath("$.expired").value(true)).andExpect(jsonPath("$.draft").doesNotExist());
 }
 @Test void validationNeedsExplicitConfirmation() throws Exception {
  String id=ready();mvc.perform(doctor(post(BASE+"/"+id+"/validate")).contentType("application/json").content("{\"confirmed\":false}")).andExpect(status().isBadRequest());
 }
 @Test void anotherDoctorCannotAccessJob() throws Exception {
  String id=ready();mvc.perform(get(BASE+"/"+id).with(user("OTHER").roles("MEDECIN"))).andExpect(status().isForbidden());
 }
 @Test void defaultSecurityRejectsAnonymousAndSpoofedIdentity() throws Exception {
  mvc.perform(get(BASE+"/unknown").header("X-Doctor-Inpe","INPE-TEST")).andExpect(status().isUnauthorized());
 }
 @Test void invalidRequestsAndAudioAreRejected() throws Exception {
  mvc.perform(doctor(post(BASE)).contentType("application/json").content("{}")).andExpect(status().isBadRequest());
  String id=createJob();mvc.perform(multipart(BASE+"/"+id+"/audio").file(new MockMultipartFile("audio","x.txt","text/plain",new byte[]{1})).with(user("INPE-TEST").roles("MEDECIN"))).andExpect(status().isUnsupportedMediaType());
 }
 @Test void validatedReportIsImmutable() throws Exception {
  String id=validated();mvc.perform(doctor(put(BASE+"/"+id+"/draft")).contentType("application/json").content(REPORT)).andExpect(status().isConflict());
 }
 @Test void correctedTranscriptionInvalidatesDraft() throws Exception {
  String id=ready();mvc.perform(doctor(put(BASE+"/"+id+"/transcription")).contentType("application/json").content("{\"text\":\"Nouvelle transcription fictive\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("TRANSCRIBED")).andExpect(jsonPath("$.draft").doesNotExist());
 }

 @Test void multiOptionRewriteValidatesScopeAndConflictsAndNeverSavesProposal() throws Exception {
  String id=ready();String report=mvc.perform(doctor(get(BASE+"/"+id+"/draft"))).andReturn().getResponse().getContentAsString();
  for(String options:java.util.List.of("[]","[\"MAKE_CONCISE\",\"EXPAND_WORDING\"]")){
   mvc.perform(doctor(post(BASE+"/"+id+"/reformulate")).contentType("application/json").content("{\"currentDraft\":"+report+",\"scope\":\"FULL_REPORT\",\"options\":"+options+"}")).andExpect(status().isBadRequest());
  }
  mvc.perform(doctor(post(BASE+"/"+id+"/reformulate")).contentType("application/json").content("{\"currentDraft\":"+report+",\"scope\":\"SECTION\",\"section\":\"histoireMaladie\",\"options\":[\"IMPROVE_WRITING\",\"FIX_TERMINOLOGY_GRAMMAR\"]}")).andExpect(status().isOk());
  assertThat(mvc.perform(doctor(get(BASE+"/"+id+"/draft"))).andReturn().getResponse().getContentAsString()).isEqualTo(report);
  mvc.perform(doctor(put(BASE+"/"+id+"/draft")).header("X-Scribe-Reformulation-Accepted","true").contentType("application/json").content(report)).andExpect(status().isOk()).andExpect(jsonPath("$.history[-1].action").value("REFORMULATION_ACCEPTED"));
 }
 @Test void pdfInlineAndDownloadDoNotChangeBackendAuditOrPublish()throws Exception{
  String id=ready();String before=mvc.perform(doctor(get(BASE+"/"+id))).andReturn().getResponse().getContentAsString();
  for(boolean download:java.util.List.of(false,true)){
   var response=mvc.perform(doctor(get(BASE+"/"+id+"/pdf").param("download",String.valueOf(download)))).andExpect(status().isOk()).andExpect(content().contentType("application/pdf")).andExpect(header().string("Cache-Control","no-store")).andReturn().getResponse();
   assertThat(response.getHeader("Content-Disposition")).startsWith(download?"attachment":"inline").contains("compte-rendu-consultation.pdf").doesNotContain(id);
  }
  assertThat(mvc.perform(doctor(get(BASE+"/"+id))).andReturn().getResponse().getContentAsString()).isEqualTo(before);verifyNoInteractions(g4);
 }
}
