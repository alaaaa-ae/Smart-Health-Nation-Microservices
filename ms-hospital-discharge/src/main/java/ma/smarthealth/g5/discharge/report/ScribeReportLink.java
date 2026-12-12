package ma.smarthealth.g5.discharge.report;

import java.util.Optional;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.repository.DischargeEventRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/** The existing event journal pins one immutable Scribe job, without copying clinical data. */
@Component
public class ScribeReportLink {
    public static final String EVENT="SCRIBE_REPORT_LINKED";
    private final DischargeEventRepository events;
    private final ScribeReportClient client;
    public ScribeReportLink(DischargeEventRepository events,ScribeReportClient client) { this.events=events;this.client=client; }
    public Optional<String> reference(long id) {
        return events.findAllByDischarge_IdAndEventTypeOrderByCreatedAtDescIdDesc(id,EVENT,PageRequest.of(0,1))
            .stream().map(e->e.getDetails()).findFirst();
    }
    public Optional<ScribeReportClient.Report> read(DischargeWorkflow w) {
        return reference(w.getId()).flatMap(id->client.read(id,w.getPatientIns(),w.getEncounterId(),w.getDoctorInpe(),w.getHospitalId()));
    }
}
