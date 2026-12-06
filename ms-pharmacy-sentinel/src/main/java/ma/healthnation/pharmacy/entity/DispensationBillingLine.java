package ma.healthnation.pharmacy.entity;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "dispensation_billing_line")
public class DispensationBillingLine {
    @EmbeddedId
    private Key id;

    @Column(nullable = false, length = 32)
    private String status;

    protected DispensationBillingLine() {}

    @Embeddable
    public static class Key implements Serializable {
        @Column(name = "transaction_id", nullable = false)
        private UUID transactionId;

        @Column(name = "line_number", nullable = false)
        private int lineNumber;

        protected Key() {}

        public Key(UUID transactionId, int lineNumber) {
            this.transactionId = transactionId;
            this.lineNumber = lineNumber;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && lineNumber == key.lineNumber
                    && Objects.equals(transactionId, key.transactionId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(transactionId, lineNumber);
        }
    }
}
