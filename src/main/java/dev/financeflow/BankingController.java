package dev.financeflow;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class BankingController {
    private final AccountRepository accounts;
    private final TransferRepository transfers;
    private final TransferService service;

    BankingController(AccountRepository accounts, TransferRepository transfers, TransferService service) {
        this.accounts = accounts;
        this.transfers = transfers;
        this.service = service;
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    AccountView create(@Valid @RequestBody OpenAccount request) {
        String name = request.name() == null ? "Unnamed account" : request.name().strip();
        if (name.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Account name must not be blank");
        }
        return AccountView.from(accounts.save(new Account(name, request.balance())));
    }

    @GetMapping("/accounts")
    List<AccountView> listAccounts() {
        return accounts.findAll(Sort.by("name", "id")).stream().map(AccountView::from).toList();
    }

    @GetMapping("/accounts/{id}")
    AccountView account(@PathVariable UUID id) {
        return accounts.findById(id).map(AccountView::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
    }

    @PostMapping("/transfers")
    TransferView transfer(
            @RequestHeader("Idempotency-Key") @Pattern(regexp = "[A-Za-z0-9._-]{1,100}") String key,
            @Valid @RequestBody SendMoney request) {
        String description = request.description() == null ? "" : request.description().strip();
        return TransferView.from(service.send(key, request.sourceId(), request.destinationId(),
                request.amount(), description.isEmpty() ? null : description));
    }

    @GetMapping("/accounts/{id}/transfers")
    List<TransferView> history(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "all") String direction) {
        account(id);
        PageRequest paging = PageRequest.of(page, size);
        List<Transfer> history = switch (direction) {
            case "all" -> transfers.findBySourceIdOrDestinationIdOrderByCreatedAtDescIdDesc(id, id, paging);
            case "incoming" -> transfers.findByDestinationIdOrderByCreatedAtDescIdDesc(id, paging);
            case "outgoing" -> transfers.findBySourceIdOrderByCreatedAtDescIdDesc(id, paging);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown transfer direction");
        };
        return history.stream().map(TransferView::from).toList();
    }

    record OpenAccount(@Size(max = 80) String name,
                       @NotNull @DecimalMin("0.00") @Digits(integer = 16, fraction = 2) BigDecimal balance) {}
    record SendMoney(@NotNull UUID sourceId, @NotNull UUID destinationId,
                     @NotNull @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount,
                     @Size(max = 160) String description) {}

    record AccountView(UUID id, String name, BigDecimal balance, String currency) {
        static AccountView from(Account account) {
            return new AccountView(account.id, account.name, account.balance, "TRY");
        }
    }

    record TransferView(UUID id, UUID sourceId, UUID destinationId, BigDecimal amount,
                        Instant createdAt, String description) {
        static TransferView from(Transfer transfer) {
            return new TransferView(transfer.id, transfer.sourceId, transfer.destinationId,
                    transfer.amount, transfer.createdAt, transfer.description);
        }
    }
}
