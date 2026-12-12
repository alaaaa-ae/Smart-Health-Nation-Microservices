package ma.smarthealth.g5.discharge.entity;

import jakarta.persistence.*;
import ma.smarthealth.g5.discharge.domain.*;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.query.parser.PartTree;
import ma.smarthealth.g5.discharge.repository.*;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.*;

class DischargePersistenceMappingTest {
    @Test
    void initialValuesAndUnidirectionalRelations() {
        DischargeWorkflow workflow = new DischargeWorkflow();
        DischargeStep step = new DischargeStep();
        DischargeEvent event = new DischargeEvent();
        assertThat(workflow.getStatus()).isEqualTo(DischargeStatus.PREPARING);
        assertThat(workflow.getInvoiceStatus()).isEqualTo(InvoiceStatus.NOT_CREATED);
        assertThat(step.getStatus()).isEqualTo(DischargeStepStatus.PENDING);
        step.setDischarge(workflow);
        event.setDischarge(workflow);
        assertThat(step.getDischarge()).isSameAs(workflow);
        assertThat(event.getDischarge()).isSameAs(workflow);
    }

    @Test
    void mappingUsesIdentityStringEnumsAndRestrictedLazyRelations() throws Exception {
        for (Class<?> entity : new Class<?>[]{DischargeWorkflow.class, DischargeStep.class, DischargeEvent.class}) {
            assertThat(entity.getAnnotation(Entity.class)).isNotNull();
            assertThat(entity.getDeclaredField("id").getAnnotation(GeneratedValue.class).strategy()).isEqualTo(GenerationType.IDENTITY);
        }
        for (Field field : new Field[]{DischargeWorkflow.class.getDeclaredField("status"),
                DischargeWorkflow.class.getDeclaredField("invoiceStatus"),
                DischargeStep.class.getDeclaredField("stepType"), DischargeStep.class.getDeclaredField("status")}) {
            assertThat(field.getAnnotation(Enumerated.class).value()).isEqualTo(EnumType.STRING);
        }
        for (Class<?> entity : new Class<?>[]{DischargeStep.class, DischargeEvent.class}) {
            Field relation = entity.getDeclaredField("discharge");
            ManyToOne manyToOne = relation.getAnnotation(ManyToOne.class);
            assertThat(manyToOne.fetch()).isEqualTo(FetchType.LAZY);
            assertThat(manyToOne.optional()).isFalse();
            assertThat(manyToOne.cascade()).isEmpty();
            assertThat(relation.getAnnotation(JoinColumn.class).name()).isEqualTo("discharge_id");
            assertThat(relation.getAnnotation(JoinColumn.class).nullable()).isFalse();
        }
        UniqueConstraint constraint = DischargeStep.class.getAnnotation(Table.class).uniqueConstraints()[0];
        assertThat(constraint.columnNames()).containsExactly("discharge_id", "step_type");
        assertThat(DischargeWorkflow.class.getDeclaredField("encounterId").getAnnotation(Column.class).unique()).isTrue();
    }

    @Test
    void timestampsUseUtcInstantAndJpaLifecycleCallbacks() throws Exception {
        for (Class<?> entity : new Class<?>[]{DischargeWorkflow.class, DischargeStep.class, DischargeEvent.class}) {
            for (String name : entity == DischargeWorkflow.class ? new String[]{"createdAt", "updatedAt"}
                    : entity == DischargeStep.class ? new String[]{"updatedAt"} : new String[]{"createdAt"}) {
                Field field = entity.getDeclaredField(name);
                Column column = field.getAnnotation(Column.class);
                assertThat(field.getType()).isEqualTo(java.time.Instant.class);
                assertThat(column.nullable()).isFalse();
                assertThat(entity.getDeclaredMethods()).anyMatch(method -> method.isAnnotationPresent(PrePersist.class));
                if (name.equals("updatedAt")) assertThat(entity.getDeclaredMethods()).anyMatch(method -> method.isAnnotationPresent(PreUpdate.class));
            }
        }
    }

    @Test
    void derivedRepositoryQueriesReferenceRealProperties() {
        for (Class<?>[] pair : new Class<?>[][]{
                {DischargeWorkflowRepository.class, DischargeWorkflow.class},
                {DischargeStepRepository.class, DischargeStep.class},
                {DischargeEventRepository.class, DischargeEvent.class}}) {
            for (Method method : pair[0].getDeclaredMethods()) {
                if (method.isAnnotationPresent(org.springframework.data.jpa.repository.Query.class)) continue;
                assertThatCode(() -> new PartTree(method.getName(), pair[1]))
                        .as(method.getName()).doesNotThrowAnyException();
            }
        }
    }
}
