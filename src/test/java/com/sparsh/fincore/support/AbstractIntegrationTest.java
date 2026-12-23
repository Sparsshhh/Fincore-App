package com.sparsh.fincore.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparsh.fincore.ledger.ReconciliationRepository;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.MountableFile;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * One MySQL container for the whole test run, and a clean database before each test
 * (the system user and the system wallet's shards are kept, at zero).
 */
@SpringBootTest(properties = {
        // The demo deposit is off by default in production. The suite uses it to put money in wallets, and to test
        // the ledger limits themselves, so here it is on with the limits raised to the ledger's own ceilings.
        // DemoDepositLimitsIT and DemoDepositDisabledIT run with the real defaults.
        "fincore.demo-deposits.enabled=true",
        "fincore.demo-deposits.max-amount=1000000000.00",
        "fincore.demo-deposits.max-per-month=1000000000000.00",
        "fincore.wallet.max-balance=1000000000000.00"})
@ActiveProfiles("testing")   // lifts the rate limits and the lockout: see src/test/resources/application-testing.properties
@AutoConfigureMockMvc
public abstract class AbstractIntegrationTest {

    protected static final String TEST_JWT_SECRET = "test-only-secret-that-is-at-least-32-bytes-long";

    /** The password every test user is registered with, unless a test is about passwords. */
    protected static final String PASSWORD = "correct-horse-battery";

    // The same two accounts production has, created by the same script (decision 0031): the application connects
    // as APP_USER, which cannot edit or delete ledger rows, and Flyway migrates as OWNER_USER.
    static final String OWNER_USER = "fincore_owner";
    static final String OWNER_PASSWORD = "owner-test-password";
    static final String APP_USER = "fincore_app";
    static final String APP_PASSWORD = "app-test-password";

    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withEnv("TZ", "UTC")
            .withEnv("FINCORE_MIGRATION_USER", OWNER_USER)
            .withEnv("FINCORE_MIGRATION_PASSWORD", OWNER_PASSWORD)
            .withEnv("FINCORE_DB_USER", APP_USER)
            .withEnv("FINCORE_DB_PASSWORD", APP_PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath("docker/mysql/10-users.sh", 0755),
                    "/docker-entrypoint-initdb.d/10-users.sh")
            .withCommand("--default-time-zone=+00:00");

    /** Test fixtures and checks use the owner account: it may clear tables and break rules on purpose. */
    private static final HikariDataSource OWNER_DATA_SOURCE;

    static {
        MYSQL.start();   // stopped automatically when the test JVM exits
        OWNER_DATA_SOURCE = new HikariDataSource();
        OWNER_DATA_SOURCE.setJdbcUrl(MYSQL.getJdbcUrl());
        OWNER_DATA_SOURCE.setUsername(OWNER_USER);
        OWNER_DATA_SOURCE.setPassword(OWNER_PASSWORD);
        OWNER_DATA_SOURCE.setMaximumPoolSize(4);
        OWNER_DATA_SOURCE.setConnectionInitSql("SET SESSION innodb_lock_wait_timeout = 5");
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", () -> APP_USER);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.user", () -> OWNER_USER);
        registry.add("spring.flyway.password", () -> OWNER_PASSWORD);
        registry.add("fincore.jwt.secret", () -> TEST_JWT_SECRET);
        // "-" disables the schedule, so the nightly job can never fire in the middle of a test.
        // Tests call ReconciliationJob.run() directly.
        registry.add("fincore.reconciliation.cron", () -> "-");
        registry.add("fincore.login-lockout.cleanup-cron", () -> "-");   // tests call purgeStale() themselves
    }

    /** The OWNER account. For fixtures and assertions about the database itself. */
    protected final JdbcTemplate jdbc = new JdbcTemplate(OWNER_DATA_SOURCE);
    /** The account the running service uses (the real, restricted application datasource). */
    @Autowired
    protected JdbcTemplate appJdbc;
    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected ObjectMapper mapper;
    @Autowired
    protected ReconciliationRepository reconciliation;
    @Autowired
    protected MeterRegistry meters;

    @BeforeEach
    protected void cleanDatabase() {
        jdbc.update("DELETE FROM audit_logs");
        jdbc.update("DELETE FROM login_throttle");
        jdbc.update("DELETE FROM ledger_entries");
        jdbc.update("DELETE FROM transactions");
        jdbc.update("DELETE FROM wallets WHERE type <> 'SYSTEM'");
        jdbc.update("DELETE FROM users WHERE role <> 'SYSTEM'");
        // The ledger was emptied, so the system wallet balance must go back to match it.
        jdbc.update("UPDATE wallets SET balance = 0 WHERE type = 'SYSTEM'");
    }

    /**
     * The current value of a counter (0 if it has not been touched yet). Counters only ever grow and are shared by every
     * test in the run, so a test measures a difference: read it before, act, read it after. Tags come as key, value, ...
     */
    protected double counterValue(String name, String... tags) {
        var counter = meters.find(name).tags(tags).counter();
        return counter == null ? 0 : counter.count();
    }

    /** Runs a SELECT COUNT(*) (or any single-integer query) as the owner account. */
    protected int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** The Authorization header value for a token. */
    protected static String bearer(String token) {
        return "Bearer " + token;
    }

    /** The HTTP status of a MockMvc call, for tests that only care about that. */
    protected static int statusOf(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getStatus();
    }

    protected void assertBooksBalance() {
        LedgerAssertions.assertBooksBalance(reconciliation);
    }

    protected ResultActions deposit(String token, String idempotencyKey, Object amount) throws Exception {
        return movement("/api/v1/wallet/deposit", token, idempotencyKey, amount);
    }

    protected ResultActions withdraw(String token, String idempotencyKey, Object amount) throws Exception {
        return movement("/api/v1/wallet/withdraw", token, idempotencyKey, amount);
    }

    private ResultActions movement(String url, String token, String idempotencyKey, Object amount) throws Exception {
        var request = post(url)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("amount", amount)));
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        return mvc.perform(request);
    }

    protected ResultActions transfer(String token, String idempotencyKey, String receiverEmail, Object amount)
            throws Exception {
        var request = post("/api/v1/transfers")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("receiverEmail", receiverEmail, "amount", amount)));
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        return mvc.perform(request);
    }

    /** Gives a user money through a real deposit, so the ledger stays consistent. */
    protected void fund(String token, String amount) throws Exception {
        deposit(token, "fund-" + java.util.UUID.randomUUID(), amount)
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    protected long walletIdOf(String email) {
        return jdbc.queryForObject(
                "SELECT w.id FROM wallets w JOIN users u ON u.id = w.user_id WHERE u.email = ?", Long.class, email);
    }

    /**
     * The balance of an account: the sum of its wallets. A user has one wallet; the system account has one per shard
     * (decision 0034), so for system@fincore.internal this is the platform's whole position.
     */
    protected java.math.BigDecimal balanceOf(String email) {
        return jdbc.queryForObject(
                "SELECT SUM(w.balance) FROM wallets w JOIN users u ON u.id = w.user_id WHERE u.email = ?",
                java.math.BigDecimal.class, email);
    }

    /** The system wallet's shard ids, in shard order. */
    protected java.util.List<Long> systemShardIds() {
        return jdbc.queryForList("SELECT id FROM wallets WHERE type = 'SYSTEM' ORDER BY shard", Long.class);
    }

    /** The system shard a user's deposits and withdrawals book against: user wallet id mod the shard count. */
    protected long systemShardOf(String email) {
        java.util.List<Long> shards = systemShardIds();
        return shards.get((int) Math.floorMod(walletIdOf(email), shards.size()));
    }

    protected ResultActions register(String email, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email", email, "password", password))));
    }

    protected ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("email", email, "password", password))));
    }

    /** Registers a user and returns a bearer token for them. */
    protected String registerAndLogin(String email, String password) throws Exception {
        register(email, password);
        return accessToken(login(email, password));
    }

    protected String accessToken(ResultActions loginResult) throws Exception {
        JsonNode body = mapper.readTree(loginResult.andReturn().getResponse().getContentAsString());
        return body.get("accessToken").asText();
    }

    protected void makeAdmin(String email) {
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE email = ?", email);
    }
}
