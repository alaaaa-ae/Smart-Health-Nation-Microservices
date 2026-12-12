package com.g5.scribe.controller;
import com.g5.scribe.dto.*;
import com.g5.scribe.domain.ScribeJobStatus;
import com.g5.scribe.service.MedicalScribeService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.*;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Map;
@RestController @RequestMapping("/api/v1/scribe/jobs")
public class MedicalScribeController {
 private final MedicalScribeService service;public MedicalScribeController(MedicalScribeService service){this.service=service;}
 @GetMapping public MedicalScribeService.PageResponse list(@RequestParam(defaultValue="0")int page,@RequestParam(defaultValue="10")int size,@RequestParam(required=false)ScribeJobStatus status,@RequestParam(defaultValue="")String q){return service.list(page,size,status,q);}
 @PostMapping public ResponseEntity<JobResponse> create(@Valid @RequestBody StartScribeJobRequest req){var j=service.create(req);return ResponseEntity.created(URI.create("/api/v1/scribe/jobs/"+j.id())).body(j);}
 @GetMapping("/{id}") public JobResponse get(@PathVariable String id){return service.get(id);}
 @PostMapping("/{id}/data-use") public JobResponse dataUse(@PathVariable String id,@Valid @RequestBody RecordingAuthorizationRequest req,@RequestHeader(value="If-Match",required=false)Long version){return service.confirmFictitiousData(id,req.confirmed(),version);}
 @PutMapping("/{id}/presentation") public JobResponse presentation(@PathVariable String id,@Valid @RequestBody PresentationRequest req,@RequestHeader(value="If-Match",required=false)Long version){return service.presentation(id,req.template(),version);}
 @PostMapping("/{id}/recording-authorization") public JobResponse authorize(@PathVariable String id,@Valid @RequestBody RecordingAuthorizationRequest req){return service.authorizeRecording(id,req.confirmed());}
 @PostMapping(value="/{id}/audio",consumes=MediaType.MULTIPART_FORM_DATA_VALUE) public ResponseEntity<JobResponse> audio(@PathVariable String id,@RequestPart("audio")MultipartFile audio,@RequestParam(required=false)Double durationSeconds,@RequestParam(defaultValue="false")boolean replaceExisting){return result(service.audio(id,audio,durationSeconds,replaceExisting));}
 @PutMapping("/{id}/transcription") public JobResponse transcription(@PathVariable String id,@Valid @RequestBody TranscriptionRequest req){return service.correctTranscription(id,req.text());}
 @PostMapping("/{id}/structure") public ResponseEntity<JobResponse> structure(@PathVariable String id){return result(service.structure(id));}
 @GetMapping("/{id}/draft") public ClinicalReport getDraft(@PathVariable String id){return service.getDraft(id);}
 @PutMapping("/{id}/draft") public JobResponse draft(@PathVariable String id,@Valid @RequestBody ClinicalReport req,@RequestHeader(value="If-Match",required=false)Long version,@RequestHeader(value="X-Scribe-Reformulation-Accepted",defaultValue="false")boolean reformulated){return service.draft(id,req,version,reformulated);}
 @PostMapping("/{id}/reformulate") public MedicalScribeService.ReformulationProposal reformulate(@PathVariable String id,@Valid @RequestBody ReformulationRequest req){return service.reformulate(id,req);}
 @PostMapping("/{id}/validate") public JobResponse validate(@PathVariable String id,@Valid @RequestBody ValidationRequest req){return service.validate(id,req.confirmed());}
 @PostMapping("/{id}/publish") public ResponseEntity<JobResponse> publish(@PathVariable String id){return result(service.publish(id));}
 @PostMapping("/{id}/revisions") public JobResponse revision(@PathVariable String id){return service.revision(id);}
 @GetMapping("/handoff") public Map<String,Object> handoffForEncounter(@RequestParam String patientIns,@RequestParam String encounterId){return service.handoffForEncounter(patientIns,encounterId);}
 @GetMapping("/{id}/handoff") public Map<String,Object> handoff(@PathVariable String id){return service.handoff(id);}
 private ResponseEntity<JobResponse> result(JobResponse j){return ResponseEntity.status(j.errorHttpStatus()==null?200:j.errorHttpStatus()).body(j);}
}