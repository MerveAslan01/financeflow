package dev.financeflow;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class TransferService {
    private static final BigDecimal MAX_BALANCE = new BigDecimal("9999999999999999.99");
    private final AccountRepository accounts;
    private final TransferRepository transfers;
    private final TransactionTemplate transaction;

    TransferService(AccountRepository accounts, TransferRepository transfers, PlatformTransactionManager manager) {
        this.accounts = accounts;
        this.transfers = transfers;
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    Transfer send(String key, UUID sourceId, UUID destinationId, BigDecimal amount, String description) {
        if (sourceId.equals(destinationId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Accounts must differ");
        }
        try {
            return transaction.execute(status -> post(key, sourceId, destinationId, amount, description));
        } catch (DataIntegrityViolationException failure) {
            // A competing request may have committed the key while this transaction was posting.
            return transfers.findByRequestKey(key)
                    .map(existing -> replay(existing, sourceId, destinationId, amount, description))
                    .orElseThrow(() -> failure);
        }
    }

    private Transfer post(String key, UUID sourceId, UUID destinationId, BigDecimal amount, String description) {
        var existing = transfers.findByRequestKey(key);
        if (existing.isPresent()) {
            return replay(existing.get(), sourceId, destinationId, amount, description);
        }

        // Every transfer locks both accounts in the same order, even for opposite directions.
        boolean sourceFirst = sourceId.compareTo(destinationId) < 0;
        Account first = lock(sourceFirst ? sourceId : destinationId);
        Account second = lock(sourceFirst ? destinationId : sourceId);
        Account source = sourceFirst ? first : second;
        Account destination = sourceFirst ? second : first;

        existing = transfers.findByRequestKey(key);
        if (existing.isPresent()) {
            return replay(existing.get(), sourceId, destinationId, amount, description);
        }
        if (source.balance.compareTo(amount) < 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Insufficient balance");
        }
        BigDecimal creditedBalance = destination.balance.add(amount);
        if (creditedBalance.compareTo(MAX_BALANCE) > 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Destination balance limit exceeded");
        }
        source.balance = source.balance.subtract(amount);
        destination.balance = creditedBalance;
        return transfers.saveAndFlush(new Transfer(key, sourceId, destinationId, amount, description));
    }

    private Account lock(UUID id) {
        return accounts.lockById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
    }

    private Transfer replay(Transfer existing, UUID sourceId, UUID destinationId, BigDecimal amount, String description) {
        if (!existing.sourceId.equals(sourceId) || !existing.destinationId.equals(destinationId)
                || existing.amount.compareTo(amount) != 0
                || !Objects.equals(existing.description, description)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key already used for a different transfer");
        }
        return existing;
    }
}
