package ma.smarthealth.g5.discharge.client;

import ma.smarthealth.g5.discharge.dto.CreateEncounterRequest;
import ma.smarthealth.g5.discharge.dto.EncounterSummaryDto;
import ma.smarthealth.g5.discharge.dto.PatientSummaryDto;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Optional;
import ma.smarthealth.g5.discharge.client.g4.dto.*;
import ma.smarthealth.g5.discharge.dto.request.*;
import ma.smarthealth.g5.discharge.exception.DpiServiceUnavailableException;

public interface G4DpiClient {

    default Optional<PatientSummaryDto> findPatientByIns(String ins) { throw new UnsupportedOperationException(); }

    default List<EncounterSummaryDto> findEncountersByPatientIns(String ins) { throw new UnsupportedOperationException(); }

    default Optional<EncounterSummaryDto> findEncounterById(String encounterId) { throw new UnsupportedOperationException(); }

    default EncounterSummaryDto createEncounter(CreateEncounterRequest request, String hospitalId) { throw new UnsupportedOperationException(); }

    /**
     * Attempts to close an Encounter in G4 (status = finished).
     * Returns true when G4 confirms closure, false if G4 write endpoint is not yet available or fails.
     */
    default boolean closeEncounter(String encounterId) { throw new UnsupportedOperationException(); }

    default G4PatientDto getPatientByIns(String patientIns) { throw new DpiServiceUnavailableException(); }
    /** Returns the complete read-only FHIR R4 $everything Bundle for the authenticated patient context. */
    default JsonNode getEverythingBundle(String patientIns, String encounterId) { throw new DpiServiceUnavailableException(); }
    default G4EncounterDto getEncounterById(String encounterId, String patientIns) { return getEncounterById(encounterId); }
    default G4EncounterDto getEncounterById(String encounterId) { throw new DpiServiceUnavailableException(); }
    default G4ClinicalSummaryDto getClinicalSummary(String encounterId) { throw new DpiServiceUnavailableException(); }
    default List<G4DocumentReferenceDto> getDocuments(String encounterId) { throw new DpiServiceUnavailableException(); }
    default G4DocumentReferenceDto getDocument(String encounterId, String documentId) { throw new DpiServiceUnavailableException(); }
    default G4DocumentReferenceDto saveDischargeReport(String encounterId, DischargeReportRequest request) { throw new DpiServiceUnavailableException(); }
    default G4DocumentReferenceDto saveDischargePrescription(String encounterId, DischargePrescriptionRequest request) { throw new DpiServiceUnavailableException(); }
    default G4DocumentReferenceDto saveDischargeInstructions(String encounterId, DischargeInstructionsRequest request) { throw new DpiServiceUnavailableException(); }
}
