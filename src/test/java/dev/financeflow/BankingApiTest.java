package dev.financeflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BankingApiTest {
    private final String testRun = java.util.UUID.randomUUID().toString();

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void listsNamedAccountsAndFiltersTransferHistory() {
        var created = http.postForEntity("/api/accounts",
                Map.of("name", "  Daily spending  ", "balance", "30.00"), JsonNode.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String source = created.getBody().path("id").asText();
        assertThat(created.getBody().path("name").asText()).isEqualTo("Daily spending");

        String destination = account("0.00");
        var listed = http.getForObject("/api/accounts", JsonNode[].class);
        assertThat(listed).anySatisfy(entry -> {
            assertThat(entry.path("id").asText()).isEqualTo(source);
            assertThat(entry.path("name").asText()).isEqualTo("Daily spending");
        });
        assertThat(http.getForObject("/api/accounts/" + destination, JsonNode.class)
                .path("name").asText()).isEqualTo("Unnamed account");
        assertThat(http.postForEntity("/api/accounts", Map.of("name", " ", "balance", 0), JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        var outgoing = send("outgoing", source, destination, "10.00");
        var incoming = send("incoming", destination, source, "2.00");
        assertThat(outgoing.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(incoming.getStatusCode()).isEqualTo(HttpStatus.OK);

        String history = "/api/accounts/" + source + "/transfers";
        assertThat(http.getForObject(history, JsonNode[].class)).hasSize(2);
        assertThat(http.getForObject(history + "?direction=outgoing", JsonNode[].class))
                .containsExactly(outgoing.getBody());
        assertThat(http.getForObject(history + "?direction=incoming", JsonNode[].class))
                .containsExactly(incoming.getBody());
        assertThat(http.getForObject(history + "?direction=incoming&size=1&page=1", JsonNode[].class))
                .isEmpty();
        assertThat(http.getForEntity(history + "?direction=unknown", JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void filtersByInclusiveIstanbulDatesBeforePaginating() {
        String source = account("30.00");
        String destination = account("30.00");
        var first = send("date-first", source, destination, "1.00").getBody().path("id").asText();
        var last = send("date-last", destination, source, "1.00").getBody().path("id").asText();
        var next = send("date-next", source, destination, "1.00").getBody().path("id").asText();
        jdbc.update("update transfer set created_at = ? where id = cast(? as uuid)",
                OffsetDateTime.parse("2026-12-09T21:00:00Z"), first);
        jdbc.update("update transfer set created_at = ? where id = cast(? as uuid)",
                OffsetDateTime.parse("2026-12-10T20:59:59.999999Z"), last);
        jdbc.update("update transfer set created_at = ? where id = cast(? as uuid)",
                OffsetDateTime.parse("2026-12-10T21:00:00Z"), next);

        String history = "/api/accounts/" + source + "/transfers";
        String range = history + "?from=2026-12-10&to=2026-12-10";
        assertThat(http.getForObject(range + "&size=1", JsonNode[].class))
                .extracting(row -> row.path("id").asText()).containsExactly(last);
        assertThat(http.getForObject(range + "&size=1&page=1", JsonNode[].class))
                .extracting(row -> row.path("id").asText()).containsExactly(first);
        assertThat(http.getForObject(range + "&direction=outgoing", JsonNode[].class))
                .extracting(row -> row.path("id").asText()).containsExactly(first);
        assertThat(http.getForObject(history + "?from=2026-12-11", JsonNode[].class))
                .extracting(row -> row.path("id").asText()).containsExactly(next);
        assertThat(http.getForObject(history + "?to=2026-12-10", JsonNode[].class))
                .extracting(row -> row.path("id").asText()).containsExactly(last, first);
        assertThat(http.getForEntity(history + "?from=2026-12-11&to=2026-12-10", JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void sortsByAmountBeforePaginating() {
        String source = account("30.00");
        String destination = account("0.00");
        var higher = send("sort-high", source, destination, "10.00").getBody().path("id").asText();
        var lower = send("sort-low", source, destination, "2.00").getBody().path("id").asText();

        String history = "/api/accounts/" + destination + "/transfers?direction=incoming";
        assertThat(http.getForObject(history + "&size=1", JsonNode[].class))
                .extracting(row -> row.path("id").asText()).containsExactly(lower);
        assertThat(http.getForObject(history + "&sort=amount-desc&size=1", JsonNode[].class))
                .extracting(row -> row.path("id").asText()).containsExactly(higher);
        assertThat(http.getForObject(history + "&sort=amount-asc", JsonNode[].class))
                .extracting(row -> row.path("id").asText()).containsExactly(lower, higher);
        assertThat(http.getForEntity(history + "&sort=invalid", JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void savesAndReplaysTransferDescription() {
        String source = account("30.00");
        String destination = account("0.00");
        var headers = new HttpHeaders();
        headers.set("Idempotency-Key", testRun + "-description");
        Map<String, Object> body = new java.util.HashMap<>(Map.of(
                "sourceId", source, "destinationId", destination, "amount", "10.00",
                "description", "  Birikim için  "));
        var created = http.postForEntity("/api/transfers", new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody().path("description").asText()).isEqualTo("Birikim için");

        body.put("description", "Birikim için");
        assertThat(http.postForEntity("/api/transfers", new HttpEntity<>(body, headers), JsonNode.class).getBody())
                .isEqualTo(created.getBody());
        body.put("description", "Different");
        assertThat(http.postForEntity("/api/transfers", new HttpEntity<>(body, headers), JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        body.put("description", "x".repeat(161));
        assertThat(http.postForEntity("/api/transfers", new HttpEntity<>(body, headers), JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThat(http.getForObject("/api/accounts/" + destination + "/transfers?direction=incoming",
                JsonNode[].class)).containsExactly(created.getBody());
        String history = "/api/accounts/" + destination + "/transfers";
        assertThat(http.getForObject(history + "?direction=incoming&description=BIRIKIM&size=1",
                JsonNode[].class)).containsExactly(created.getBody());
        assertThat(http.getForObject(history + "?direction=outgoing&description=BIRIKIM",
                JsonNode[].class)).isEmpty();
        assertThat(http.getForObject(history + "?description={term}", JsonNode[].class, "%"))
                .isEmpty();
        assertThat(balance(source)).isEqualByComparingTo("20.00");
    }

    @Test
    void transfersMoneyAndReplaysTheOriginalResponse() {
        String source = account("100.00");
        String destination = account("0.00");
        var first = send("replay", source, destination, "25.50");
        var replay = send("replay", source, destination, "25.5");

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replay.getBody()).isEqualTo(first.getBody());
        assertThat(send("replay", source, destination, "12.00").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(balance(source)).isEqualByComparingTo("74.50");
        assertThat(balance(destination)).isEqualByComparingTo("25.50");
        var history = http.getForObject("/api/accounts/" + destination + "/transfers", JsonNode.class);
        assertThat(history.size()).isEqualTo(1);
        assertThat(history.get(0)).isEqualTo(first.getBody());
    }

    @Test
    void rejectsInvalidTransfersWithoutChangingBalances() {
        String source = account("1.00");
        String destination = account("0.00");
        assertThat(send("insufficient", source, destination, "1.01").getStatusCode().value()).isEqualTo(422);
        assertThat(send("precision", source, destination, "0.001").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(send("self", source, source, "1.00").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(balance(source)).isEqualByComparingTo("1.00");
        assertThat(balance(destination)).isEqualByComparingTo("0.00");
    }

    @Test
    void concurrentTransfersCannotOverspend() throws Exception {
        String source = account("10.00");
        String destination = account("0.00");
        var responses = concurrently(20, index -> send("compete-" + index, source, destination, "10.00"));

        assertThat(responses.stream().filter(response -> response.getStatusCode().value() == 200).count()).isEqualTo(1);
        assertThat(responses.stream().filter(response -> response.getStatusCode().value() == 422).count()).isEqualTo(19);
        assertThat(balance(source)).isEqualByComparingTo("0.00");
        assertThat(balance(destination)).isEqualByComparingTo("10.00");
    }

    @Test
    void concurrentRetriesProduceOneTransfer() throws Exception {
        String source = account("100.00");
        String destination = account("0.00");
        var responses = concurrently(12, index -> send("same-key", source, destination, "10.00"));

        assertThat(responses).allSatisfy(response -> {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody()).isEqualTo(responses.get(0).getBody());
        });
        assertThat(balance(source)).isEqualByComparingTo("90.00");
        assertThat(balance(destination)).isEqualByComparingTo("10.00");
    }

    @Test
    void sameKeyAcrossDisjointAccountsRollsBackTheLosingTransfer() throws Exception {
        var sources = List.of(account("10.00"), account("10.00"));
        var destinations = List.of(account("0.00"), account("0.00"));
        var responses = concurrently(2, index ->
                send("disjoint", sources.get(index), destinations.get(index), "10.00"));

        assertThat(responses.stream().map(response -> response.getStatusCode().value()))
                .containsExactlyInAnyOrder(200, 409);
        for (int index = 0; index < responses.size(); index++) {
            boolean posted = responses.get(index).getStatusCode().is2xxSuccessful();
            assertThat(balance(sources.get(index))).isEqualByComparingTo(posted ? "0.00" : "10.00");
            assertThat(balance(destinations.get(index))).isEqualByComparingTo(posted ? "10.00" : "0.00");
        }
    }

    private List<ResponseEntity<JsonNode>> concurrently(
            int count, java.util.function.IntFunction<ResponseEntity<JsonNode>> request) throws Exception {
        var pool = Executors.newFixedThreadPool(count);
        var start = new CountDownLatch(1);
        try {
            var pending = new ArrayList<Future<ResponseEntity<JsonNode>>>();
            for (int i = 0; i < count; i++) {
                int index = i;
                pending.add(pool.submit(() -> {
                    start.await();
                    return request.apply(index);
                }));
            }
            start.countDown();
            var responses = new ArrayList<ResponseEntity<JsonNode>>();
            for (var future : pending) {
                responses.add(future.get(20, TimeUnit.SECONDS));
            }
            return responses;
        } finally {
            pool.shutdownNow();
        }
    }

    private String account(String balance) {
        var response = http.postForEntity("/api/accounts", Map.of("balance", new BigDecimal(balance)), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().get("id").asText();
    }

    private BigDecimal balance(String id) {
        return http.getForObject("/api/accounts/" + id, JsonNode.class).get("balance").decimalValue();
    }

    private ResponseEntity<JsonNode> send(String key, String source, String destination, String amount) {
        var headers = new HttpHeaders();
        headers.set("Idempotency-Key", testRun + "-" + key);
        var body = Map.of("sourceId", source, "destinationId", destination, "amount", new BigDecimal(amount));
        return http.postForEntity("/api/transfers", new HttpEntity<>(body, headers), JsonNode.class);
    }
}
