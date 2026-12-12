package ma.smarthealth.g5.discharge.checklist;

import java.time.*;
import java.util.*;
import ma.smarthealth.g5.discharge.client.G4DpiClient;
import ma.smarthealth.g5.discharge.client.g4.dto.G4EncounterDto;
import ma.smarthealth.g5.discharge.domain.*;
import ma.smarthealth.g5.discharge.dto.response.DischargeResponse;
import ma.smarthealth.g5.discharge.dto.response.DischargeAdministrativeResponse;
import ma.smarthealth.g5.discharge.exception.DischargeNotFoundException;
import ma.smarthealth.g5.discharge.exception.DpiServiceUnavailableException;
import ma.smarthealth.g5.discharge.exception.ApiException;
import ma.smarthealth.g5.discharge.mapper.DischargeWorkflowMapper;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import ma.smarthealth.g5.discharge.security.CurrentUserProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Doctor-scoped tracking. Patient and department data remain owned by the DPI. */
@RestController
@RequestMapping("/api/v1/discharge")
public class DischargeTrackingController {
    private final DischargeWorkflowRepository workflows;
    private final DischargeWorkflowMapper mapper;
    private final DischargeChecklistService checklist;
    private final CurrentUserProvider users;
    private final ObjectProvider<G4DpiClient> clients;

    public DischargeTrackingController(DischargeWorkflowRepository workflows, DischargeWorkflowMapper mapper,
            DischargeChecklistService checklist, CurrentUserProvider users, ObjectProvider<G4DpiClient> clients) {
        this.workflows=workflows; this.mapper=mapper; this.checklist=checklist; this.users=users; this.clients=clients;
    }
    public record Item(DischargeResponse workflow, ChecklistModels.Summary summary, boolean blocked,
                       String name, String department, DischargeAdministrativeResponse administrative) {}
    public record Statistics(long preparing, long waitingValidation, long ready, long blocked, long completed) {}
    public record Tracking(List<Item> content, int page, int size, long totalElements, int totalPages,
                           Statistics statistics, boolean dpiUnavailable) {}
    private record Context(String name, String department, boolean unavailable, G4EncounterDto encounter) {}

    @GetMapping("/{id}/tracking")
    public DischargeAdministrativeResponse administrative(@PathVariable long id) {
        var user=users.requireDoctor();
        var w=workflows.findById(id).orElseThrow(DischargeNotFoundException::new);
        if (!user.hospitalId().equals(w.getHospitalId()) || !user.doctorInpe().equals(w.getDoctorInpe()))
            throw new AccessDeniedException("Access denied.");
        return new DischargeAdministrativeResponse(w.getDepartureConfirmedAt(), w.getInvoiceStatus(), w.getInvoiceId());
    }

    @GetMapping("/my/tracking")
    public Tracking mine(@RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size,
            @RequestParam(defaultValue="") String query, @RequestParam(defaultValue="") String department,
            @RequestParam(defaultValue="all") String searchBy,
            @RequestParam(defaultValue="all") String status, @RequestParam(required=false) LocalDate from,
            @RequestParam(required=false) LocalDate to, @RequestParam(defaultValue="desc") String direction) {
        var user=users.requireDoctor();
        if(page<0 || size<1 || size>100 || query.length()>200 || department.length()>200 ||
                (from!=null && to!=null && from.isAfter(to)) || (!direction.equals("asc") && !direction.equals("desc")) ||
                !List.of("all","name","ins","encounter").contains(searchBy))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Filtres ou pagination invalides.");
        if(!status.equals("all") && !status.equals("blocked")) try { DischargeStatus.valueOf(status); }
        catch(IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Statut invalide."); }
        var order=Sort.by(direction.equals("asc")?Sort.Direction.ASC:Sort.Direction.DESC,"createdAt","id");
        var filtered=new ArrayList<Item>(); boolean unavailable=false;
        int cursor=0; Page<DischargeWorkflow> batch;
        do {
            batch=workflows.findByDoctorInpeAndHospitalId(user.doctorInpe(),user.hospitalId(),PageRequest.of(cursor++,100,order));
            for(var w:batch.getContent()) {
                var day=w.getCreatedAt().atZone(ZoneOffset.UTC).toLocalDate();
                if((from!=null && day.isBefore(from)) || (to!=null && day.isAfter(to))) continue;
                if(!query.isBlank() && ((searchBy.equals("ins") && !contains(w.getPatientIns(),query)) ||
                        (searchBy.equals("encounter") && !contains(w.getEncounterId(),query)))) continue;
                Context ctx=context(w);
                unavailable |= ctx.unavailable();
                boolean identifiers=switch(searchBy) {
                    case "ins" -> contains(w.getPatientIns(),query);
                    case "encounter" -> contains(w.getEncounterId(),query);
                    case "name" -> false;
                    default -> contains(w.getPatientIns(),query) || contains(w.getEncounterId(),query);
                };
                boolean needsName=!query.isBlank() && (searchBy.equals("name") || (searchBy.equals("all") && !identifiers));
                if(ctx.unavailable() && (!department.isBlank() || needsName))
                    throw new DpiServiceUnavailableException();
                if(!department.isBlank() && !contains(ctx.department(),department)) continue;
                if(!query.isBlank() && !identifiers && (!needsName || !contains(ctx.name(),query))) continue;
                var evaluation=checklist.evaluateWithEncounter(w.getId(),ctx.encounter());
                var missing=evaluation.prerequisites().stream().filter(p->!p.satisfied()).map(ChecklistModels.Prerequisite::label).toList();
                var summary=new ChecklistModels.Summary(evaluation.progressPercentage(),evaluation.satisfiedSteps(),missing,evaluation.blocked(),true);
                filtered.add(new Item(mapper.toResponse(w),summary,evaluation.blocked(),ctx.name(),ctx.department(),
                        new DischargeAdministrativeResponse(w.getDepartureConfirmedAt(),w.getInvoiceStatus(),w.getInvoiceId())));
            }
        } while(batch.hasNext());
        var stats=new Statistics(count(filtered,DischargeStatus.PREPARING),count(filtered,DischargeStatus.WAITING_MEDICAL_VALIDATION),
                count(filtered,DischargeStatus.WAITING_DEPARTURE),filtered.stream().filter(Item::blocked).count(),
                count(filtered,DischargeStatus.PUBLISHED));
        var matching=filtered.stream().filter(x->status.equals("all") || (status.equals("blocked") ? x.blocked() : x.workflow().status().name().equals(status))).toList();
        long offset=(long)page*size; int start=(int)Math.min(offset,matching.size()); int end=Math.min(start+size,matching.size());
        return new Tracking(matching.subList(start,end),page,size,matching.size(),(int)((matching.size()+(long)size-1)/size),stats,unavailable);
    }
    private static long count(List<Item> items, DischargeStatus status) { return items.stream().filter(x->x.workflow().status()==status).count(); }
    private static boolean contains(String value,String search) { return value!=null && value.toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT)); }
    private Context context(DischargeWorkflow w) {
        try {
            var client=clients.getIfAvailable(); if(client==null) return new Context(null,null,true,null);
            var encounter=client.getEncounterById(w.getEncounterId());
            if(encounter==null || !w.getEncounterId().equals(encounter.encounterId()) || !w.getPatientIns().equals(encounter.patientIns()) ||
                    !w.getHospitalId().equals(encounter.hospitalId()) || !w.getDoctorInpe().equals(encounter.doctorInpe())) return new Context(null,null,true,null);
            try {
                var patient=client.getPatientByIns(w.getPatientIns());
                if(patient==null || !w.getPatientIns().equals(patient.patientIns())) return new Context(null,encounter.department(),true,encounter);
                return new Context((Objects.toString(patient.firstName(),"")+" "+Objects.toString(patient.lastName(),"")).trim(),encounter.department(),false,encounter);
            } catch(AccessDeniedException e) { throw e; }
              catch(ApiException e) { if (e.getStatus()==HttpStatus.UNAUTHORIZED || e.getStatus()==HttpStatus.FORBIDDEN) throw e; return new Context(null,encounter.department(),true,encounter); }
              catch(RuntimeException e) { return new Context(null,encounter.department(),true,encounter); }
        } catch(AccessDeniedException e) { throw e; }
          catch(ApiException e) { if (e.getStatus()==HttpStatus.UNAUTHORIZED || e.getStatus()==HttpStatus.FORBIDDEN) throw e; return new Context(null,null,true,null); }
          catch(RuntimeException e) { return new Context(null,null,true,null); }
    }
}
