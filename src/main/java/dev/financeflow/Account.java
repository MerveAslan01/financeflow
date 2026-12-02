package dev.financeflow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
class Account {
    @Id
    UUID id;

    @Column(nullable = false, precision = 18, scale = 2)
    BigDecimal balance;

    @Column(nullable = false, length = 80)
    String name;

    protected Account() {}

    Account(String name, BigDecimal balance) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.balance = balance.setScale(2);
    }
}
