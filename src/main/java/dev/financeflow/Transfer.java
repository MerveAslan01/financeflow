package dev.financeflow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Entity
class Transfer {
    @Id
    UUID id;

    @Column(length = 100, nullable = false, unique = true)
    String requestKey;

    UUID sourceId;
    UUID destinationId;

    @Column(precision = 18, scale = 2, nullable = false)
    BigDecimal amount;

    @Column(length = 160)
    String description;

    Instant createdAt;

    protected Transfer() {}

    Transfer(String key, UUID source, UUID destination, BigDecimal amount, String description) {
        id = UUID.randomUUID();
        requestKey = key;
        sourceId = source;
        destinationId = destination;
        this.amount = amount.setScale(2);
        this.description = description;
        createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
