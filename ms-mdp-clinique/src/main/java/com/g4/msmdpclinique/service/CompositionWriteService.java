package com.g4.msmdpclinique.service;

import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.fhir.mapper.CompositionMapper;
import com.g4.msmdpclinique.repository.ConsultationRepository;
import com.g4.msmdpclinique.security.PermissionMatrix;
import com.g4.msmdpclinique.web.BadRequestException;
import com.g4.msmdpclinique.web.ConflictException;
import com.g4.msmdpclinique.web.dto.fhir.FhirComposition;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * POST Composition: the consultation's single visit report, by its assigned doctor. A report that exists is
 * only replaced by one of status {@code amended}, and the replaced version is kept in
 * {@code compte_rendu_history} (conventions.md §3).
 */
@Service
public class CompositionWriteService {

    private static final int MAX_ATTEMPTS = 10;
    private static final String HISTORY = "compte_rendu_history";

    private final CompositionMapper mapper;
    private final ConsultationRepository consultations;
    private final MongoOperations mongo;
    private final AuditEventService audit;
    private final DossierPublicationService dossierPublication;

    public CompositionWriteService(CompositionMapper mapper, ConsultationRepository consultations,
                                   MongoOperations mongo, AuditEventService audit,
                                   DossierPublicationService dossierPublication) {
        this.mapper = mapper;
        this.consultations = consultations;
        this.mongo = mongo;
        this.audit = audit;
        this.dossierPublication = dossierPublication;
    }

    /** The caller has already passed {@code PermissionMatrixFilter}. Returns the consultation as written. */
    public Consultation create(FhirComposition payload, AuthenticatedUser caller) {
        Consultation.CompteRendu report = mapper.fromFhir(payload);
        String consultationId = mapper.encounterId(payload);
        String patientId = mapper.patientId(payload);
        ClinicalWrite write = new ClinicalWrite(audit, caller, PermissionMatrix.Operation.COMPOSITION_CREATE,
                "Composition", "composition.write");

        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            Consultation current = write.requireWritableConsultation(consultations, consultationId, patientId);
            if (!caller.isPractitioner(report.validatedBy().inpe())) {
                throw write.refused(current.patientId(), "author_mismatch",
                        new BadRequestException("author doit être le médecin associé à la consultation."));
            }
            boolean amendment = current.compteRendu() != null;
            if (amendment && !"amended".equals(report.status())) {
                throw write.refused(current.patientId(), "report_already_exists", new ConflictException(
                        "Un compte rendu existe déjà : seul un compte rendu de statut amended le remplace."));
            }
            if (amendment ? amend(current, report, caller) : first(current, report, caller)) {
                write.succeeded(amendment ? AuditEventService.ACTION_UPDATE : AuditEventService.ACTION_CREATE,
                        CompositionMapper.idOf(current.id()), current.patientId(),
                        amendment ? "composition_amended" : "composition_created");
                dossierPublication.publishIfConsented(current.patientId());
                return current.withCompteRendu(report);
            }
        }
        throw write.refused(patientId, "concurrent_update",
                new ConflictException("La consultation a été modifiée entre-temps. Réessayez."));
    }

    private boolean first(Consultation current, Consultation.CompteRendu report, AuthenticatedUser caller) {
        Criteria stillAllowed = Criteria.where("_id").is(current.id())
                .and("status").ne("cancelled")
                .and("doctor.inpe").is(caller.inpe())
                .and("compteRendu").is(null);
        return mongo.updateFirst(Query.query(stillAllowed), new Update().set("compteRendu", report),
                Consultation.class).getModifiedCount() == 1;
    }

    private boolean amend(Consultation current, Consultation.CompteRendu report, AuthenticatedUser caller) {
        Document stillAllowed = new Document("_id", current.id())
                .append("status", new Document("$ne", "cancelled"))
                .append("doctor.inpe", caller.inpe())
                .append("compte_rendu", new Document("$ne", null));
        return archiveAndReplace(mongo, stillAllowed, asStored(mongo, report));
    }

    /** A report as MongoDB holds it, for the raw filter and update below. */
    static Document asStored(MongoOperations mongo, Consultation.CompteRendu report) {
        Document stored = new Document();
        mongo.getConverter().write(report, stored);
        stored.remove("_class");
        return stored;
    }

    /**
     * Replaces the report of the consultation {@code filter} matches and appends the old one to the history. One
     * update pipeline, so that the version archived is exactly the one replaced, whatever else is writing.
     * {@code $literal} keeps narrative text that starts with {@code $} from being read as a field path.
     */
    static boolean archiveAndReplace(MongoOperations mongo, Document filter, Document report) {
        Document archived = new Document("$concatArrays", List.of(
                new Document("$ifNull", List.of("$" + HISTORY, List.of())),
                List.of("$compte_rendu")));
        Document change = new Document("$set", new Document(HISTORY, archived)
                .append("compte_rendu", new Document("$literal", report)));
        return mongo.getCollection(mongo.getCollectionName(Consultation.class))
                .updateOne(filter, List.of(change)).getModifiedCount() == 1;
    }
}
