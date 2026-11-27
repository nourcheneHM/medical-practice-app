package com.cabinet.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.billing.api.BillingDtos;
import com.cabinet.doctor.api.AssignmentController;
import com.cabinet.medical.api.MedicalViews;
import com.cabinet.scheduling.api.AppointmentViews;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverterContextImpl;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.media.Schema;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The OpenAPI document keeps one schema per name: records with the same simple name and different fields need their own
 * schema name, otherwise one shape is documented for all of them (found with {@code DoctorRef}).
 */
class OpenApiSchemaNamesTest {

    private static ModelConverterContextImpl resolve() {
        ModelConverterContextImpl context =
                new ModelConverterContextImpl(ModelConverters.getInstance().getConverters());
        List.of(BillingDtos.InvoiceDetail.class, BillingDtos.PatientInvoiceView.class,
                        AssignmentController.AssignmentView.class, MedicalViews.ConsultationView.class,
                        AppointmentViews.PatientView.class)
                .forEach(type -> context.resolve(new AnnotatedType(type).resolveAsRef(true)));
        return context;
    }

    private static Schema<?> schema(ModelConverterContextImpl context, String name) {
        Schema<?> schema = context.getDefinedModels().get(name);
        assertThat(schema).as("schema %s", name).isNotNull();
        return schema;
    }

    private static Schema<?> property(ModelConverterContextImpl context, String name, String property) {
        return schema(context, name).getProperties().get(property);
    }

    private static Set<String> fields(ModelConverterContextImpl context, String name) {
        return schema(context, name).getProperties().keySet();
    }

    @Test
    void eachDoctorReferenceHasItsOwnSchema() {
        ModelConverterContextImpl context = resolve();
        assertThat(fields(context, "InvoiceDoctorRef")).containsExactlyInAnyOrder("id", "name");
        assertThat(fields(context, "AssignmentDoctorRef")).containsExactlyInAnyOrder("id", "firstName", "lastName");
        assertThat(fields(context, "DoctorRef")).containsExactlyInAnyOrder("id", "firstName", "lastName", "specialty");
        assertThat(property(context, "InvoiceDetail", "doctor").get$ref()).endsWith("/InvoiceDoctorRef");
        assertThat(property(context, "AssignmentView", "doctor").get$ref()).endsWith("/AssignmentDoctorRef");
        assertThat(property(context, "ConsultationView", "doctor").get$ref()).endsWith("/DoctorRef");
        assertThat(property(context, "AppointmentPatientView", "doctor").get$ref()).endsWith("/DoctorRef");
    }

    @Test
    void paymentInProgressIsNotDocumentedAsAProofOfPayment() {
        assertThat(property(resolve(), "PatientInvoiceView", "paymentInProgress").getDescription())
                .contains("Not a proof of payment").contains("onlinePaymentAvailable");
    }
}
