# FinanceFlow

FinanceFlow is a local banking simulation for TRY transfers between demo accounts. It uses Java 17, Spring Boot, Spring Data JPA (Hibernate), Maven, PostgreSQL, and Flyway.

## Run locally

Requirements: Java 17 or later, Maven 3.6.3 or later, and Docker Compose.

```sh
docker compose up -d --wait
mvn verify
mvn spring-boot:run
```

Open http://localhost:8080 to create named accounts, view balances, send a transfer, add an optional transfer description, and filter the selected account’s history by direction, date in Istanbul time, and text in the transfer description. Copy a transfer ID directly from its history row. Use the account search field to narrow the account list by name and sort it by balance. Clear all history filters at once while keeping the selected account. Sort transaction history by amount or newest first. Use the CSV button to export the visible page with its current filters, order, and transfer IDs.

The API binds to localhost on port 8080. Account creation supplies a simulated opening balance. The application has no authentication and is intended for local demonstrations. Configure a different PostgreSQL instance with DB_URL, DB_USER, and DB_PASSWORD.

## API

| Method | Path | Input |
| --- | --- | --- |
| POST | /api/accounts | JSON body with a nonnegative `balance` and optional `name` (up to 80 characters) |
| GET | /api/accounts | Lists accounts by name |
| GET | /api/accounts/{id} | Account ID |
| POST | /api/transfers | `Idempotency-Key` header and JSON with `sourceId`, `destinationId`, `amount`, and optional `description` (up to 160 characters) |
| GET | /api/accounts/{id}/transfers | Optional zero-based `page`, `size`, and `direction` (`all`, `incoming`, or `outgoing`), plus inclusive `from` and `to` dates (`YYYY-MM-DD`, Europe/Istanbul) and a case-insensitive `description` substring (up to 160 characters), plus `sort` (`newest`, `amount-desc`, or `amount-asc`) |

Create two accounts starting with 150.00 and 0.00 TRY. Use the returned IDs in the transfer request.

```sh
curl -sS http://localhost:8080/api/accounts -H 'Content-Type: application/json' -d '{"name":"Daily spending","balance":150.00}'
curl -sS http://localhost:8080/api/accounts -H 'Content-Type: application/json' -d '{"name":"Savings","balance":0.00}'
curl -sS http://localhost:8080/api/transfers \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-transfer-1' \
  -d '{"sourceId":"SOURCE_UUID","destinationId":"DESTINATION_UUID","amount":50.00}'
```

Successful transfers and matching retries return HTTP 200 with the same transfer ID. Reusing a key for different transfer details returns HTTP 409. Insufficient funds return HTTP 422. A rejected transfer does not consume its key.

## Transaction design

The service locks the two account rows in deterministic UUID order. The debit, credit, and immutable transfer record commit in one database transaction. A uniqueness constraint protects the request key across unrelated account pairs. When a competing request wins that constraint, the losing transaction rolls back before the service checks whether the committed transfer is a matching retry. Amounts use BigDecimal and PostgreSQL numeric(18,2).

The integration suite exercises the HTTP API against PostgreSQL, covering matching retries, mismatched requests, validation, balance preservation, and concurrent spending. The GitHub Actions workflow provisions PostgreSQL and runs the same suite.
