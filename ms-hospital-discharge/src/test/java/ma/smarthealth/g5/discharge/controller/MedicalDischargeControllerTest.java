package ma.smarthealth.g5.discharge.controller;

import ma.smarthealth.g5.discharge.client.g4.G4ResourceNotFoundException;
import ma.smarthealth.g5.discharge.dto.response.*;
import ma.smarthealth.g5.discharge.dto.request.CreateDischargeRequest;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import ma.smarthealth.g5.discharge.exception.*;
import ma.smarthealth.g5.discharge.service.MedicalDischargeService;
import ma.smarthealth.g5.discharge.service.DischargeFinalBundleService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.List;
import org.springframework.data.domain.PageImpl;
import ma.smarthealth.g5.discharge.client.g4.dto.*;
import java.time.LocalDate;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MedicalDischargeControllerTest {
    final MedicalDischargeService service = mock(MedicalDischargeService.class);
    final DischargeFinalBundleService bundles = mock(DischargeFinalBundleService.class);
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new MedicalDischargeController(service, bundles))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    final String path = "/api/v1/discharge";

    @Test void validRequestReturns201() throws Exception {
        var workflow = new DischargeResponse(1L, "INS", "ENC-001", "DOC", "HOSP", DischargeStatus.PREPARING, null, null, null);
        when(service.createDischarge(any())).thenReturn(new DischargeDetailsResponse(workflow, List.of()));
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{\"encounterId\":\"ENC-001\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.workflow.status").value("PREPARING"));
        verify(service).createDischarge(new CreateDischargeRequest("ENC-001"));
    }
    @Test void invalidBodiesReturn400() throws Exception {
        for (String body : new String[]{"", "{}", "{\"encounterId\":null}", "{\"encounterId\":\"\"}", "{\"encounterId\":\"" + "x".repeat(101) + "\"}"}) {
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        verifyNoInteractions(service);
    }
    @Test void errorsUseProblemDetails() throws Exception {
        when(service.createDischarge(any())).thenThrow(new DischargeAlreadyExistsException(),
                new G4ResourceNotFoundException(G4ResourceNotFoundException.Resource.ENCOUNTER),
                new DischargeValidationException(), new DpiServiceUnavailableException());
        int[] statuses = {409, 404, 422, 503};
        String[] codes = {"DISCHARGE_ALREADY_EXISTS", "G4_ENCOUNTER_NOT_FOUND", "DISCHARGE_VALIDATION_FAILED", "DPI_SERVICE_UNAVAILABLE"};
        for (int i = 0; i < statuses.length; i++) {
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content("{\"encounterId\":\"ENC-001\"}"))
                    .andExpect(status().is(statuses[i])).andExpect(jsonPath("$.code").value(codes[i]));
        }
    }
    @Test void readEndpointsReturnScopedContracts() throws Exception {
        var workflow = new DischargeResponse(1L, "INS", "ENC", "DOC", "HOSP", DischargeStatus.PREPARING, null, null, null);
        when(service.getDischarge(1)).thenReturn(new DischargeDetailsResponse(workflow, List.of()));
        when(service.getMyDischarges(0, 20)).thenReturn(new PageImpl<>(List.of(workflow), org.springframework.data.domain.PageRequest.of(0, 20), 1));
        when(service.getDischargeContext(1)).thenReturn(new DischargeContextResponse(
                new DischargeContextResponse.Patient("INS", "Patient", "Test"),
                new G4EncounterDto("ENC", "INS", "HOSP", "DOC", "Service", "IMP", "in-progress", null, null)));
        mvc.perform(get(path + "/1")).andExpect(status().isOk()).andExpect(jsonPath("$.workflow.encounterId").value("ENC"));
        mvc.perform(get(path + "/1/context")).andExpect(status().isOk()).andExpect(jsonPath("$.patient.patientIns").value("INS"));
        mvc.perform(get(path + "/my")).andExpect(status().isOk()).andExpect(jsonPath("$.content[0].patientIns").value("INS"));
        mvc.perform(get(path + "/my?size=101")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        when(service.getDischarge(7)).thenThrow(new DischargeNotFoundException());
        mvc.perform(get(path + "/7")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("DISCHARGE_NOT_FOUND"));
    }
}
