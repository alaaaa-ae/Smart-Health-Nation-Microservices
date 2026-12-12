package ma.smarthealth.g5.discharge.validation;

import java.util.Optional;
import ma.smarthealth.g5.discharge.checklist.DischargeChecklistService;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.exception.DpiServiceUnavailableException;
import ma.smarthealth.g5.discharge.report.ReportDraftStore;
import ma.smarthealth.g5.discharge.repository.*;
import ma.smarthealth.g5.discharge.service.DischargeFinalBundleService;
import ma.smarthealth.g5.discharge.security.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class MedicalValidationCapabilityTest {
    @Test void missingPersistentDocumentStoreFailsClosed() {
        var users=mock(CurrentUserProvider.class);var workflows=mock(DischargeWorkflowRepository.class);
        var steps=mock(DischargeStepRepository.class);var events=mock(DischargeEventRepository.class);
        @SuppressWarnings("unchecked") ObjectProvider<ReportDraftStore> stores=mock(ObjectProvider.class);
        var w=new DischargeWorkflow();w.setHospitalId("hospital");w.setDoctorInpe("inpe");
        when(users.requireDoctor()).thenReturn(new CurrentUserContext("user","inpe","hospital"));
        when(workflows.findById(1L)).thenReturn(Optional.of(w));
        var service=new MedicalDischargeValidationService(users,workflows,steps,events,mock(DischargeChecklistService.class),mock(DischargeFinalBundleService.class),stores,mock(PlatformTransactionManager.class));
        assertThatThrownBy(()->service.validate(1,new MedicalValidationRequest(true,null))).isInstanceOf(DpiServiceUnavailableException.class);
        verifyNoInteractions(steps,events);verify(workflows,never()).save(any());
    }
}
