import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A dependency-free load test for FinCore, run by hand against a running instance:
 *
 *     java loadtest/LoadTest.java
 *
 * Settings (environment variables): BASE_URL (default http://127.0.0.1:8080), USERS (50), CONCURRENCY (32),
 * SECONDS (20 per scenario), WARMUP_SECONDS (5), SCENARIOS (transfer,deposit,reads,mixed: which to run, in this
 * order; the warm-up uses the first one, so a deposits-only run never warms up on transfers).
 *
 * It registers USERS users and funds each with 100,000.00, then runs four scenarios with CONCURRENCY clients each
 * and prints a markdown table of throughput and latency. It is a correctness test as well as a speed test:
 *   - half of the transfers are sent twice with the same Idempotency-Key, and the second reply must be identical;
 *   - at the end the sum of every balance must equal exactly what was put in (transfers move money, they never
 *     create or destroy it), or the run is reported as FAILED.
 * The numbers describe the machine and settings printed in the header. They are not a promise about any other setup.
 */
public class LoadTest {

    static final String BASE = env("BASE_URL", "http://127.0.0.1:8080");
    static final int USERS = Integer.parseInt(env("USERS", "50"));
    static final int CONCURRENCY = Integer.parseInt(env("CONCURRENCY", "32"));
    static final int SECONDS = Integer.parseInt(env("SECONDS", "20"));
    static final int WARMUP_SECONDS = Integer.parseInt(env("WARMUP_SECONDS", "5"));
    static final List<String> SCENARIOS = List.of(env("SCENARIOS", "transfer,deposit,reads,mixed").split(","));
    static final String FUND = "10000.00";   // the demo deposit limit per request (decision 0031)
    static final String PASSWORD = "load-test-password-1";

    static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    static final Pattern TOKEN = Pattern.compile("\"accessToken\":\"([^\"]+)\"");
    static final Pattern BALANCE = Pattern.compile("\"balance\":\"([0-9.]+)\"");

    record User(String email, String token) {
    }

    record Reply(int status, String body, long nanos) {
    }

    static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    // ---------------------------------------------------------------- HTTP

    static Reply call(String path, String token, String key, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(BASE + "/api/v1" + path)).timeout(Duration.ofSeconds(60));
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        if (key != null) {
            b.header("Idempotency-Key", key);
        }
        if (json != null) {
            b.header("Content-Type", "application/json").POST(BodyPublishers.ofString(json));
        } else {
            b.GET();
        }
        long t0 = System.nanoTime();
        HttpResponse<String> r = HTTP.send(b.build(), BodyHandlers.ofString());
        return new Reply(r.statusCode(), r.body(), System.nanoTime() - t0);
    }

    // ---------------------------------------------------------------- measurements

    /** One named series of latencies and status codes, owned by a single worker thread (no locking needed). */
    static final class Recorder {
        final String name;
        long[] nanos = new long[1024];
        int count;
        final Map<Integer, Integer> statuses = new TreeMap<>();   // -1 = the call itself failed (timeout, reset)

        Recorder(String name) {
            this.name = name;
        }

        void add(Reply r) {
            if (count == nanos.length) {
                nanos = Arrays.copyOf(nanos, count * 2);
            }
            nanos[count++] = r.nanos();
            statuses.merge(r.status(), 1, Integer::sum);
        }

        void addFailure() {
            statuses.merge(-1, 1, Integer::sum);
        }
    }

    static final class Recorders {
        final Map<String, Recorder> byName = new LinkedHashMap<>();

        Recorder of(String name) {
            return byName.computeIfAbsent(name, Recorder::new);
        }
    }

    interface Step {
        void run(Recorders recorders) throws Exception;
    }

    record Summary(String name, long requests, double perSecond, double p50, double p95, double p99, double max,
                   Map<Integer, Integer> statuses) {
    }

    /** Runs `step` in a loop on `workers` virtual threads for `seconds`, then merges what each worker recorded. */
    static List<Summary> scenario(int workers, int seconds, Step step) throws Exception {
        long start = System.nanoTime();
        long deadline = start + seconds * 1_000_000_000L;
        List<Recorders> all = new ArrayList<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < workers; i++) {
                Recorders mine = new Recorders();
                all.add(mine);
                futures.add(executor.submit(() -> {
                    while (System.nanoTime() < deadline) {
                        try {
                            step.run(mine);
                        } catch (Exception e) {
                            mine.of("(failed calls)").addFailure();
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        }
        double wallSeconds = (System.nanoTime() - start) / 1e9;

        Map<String, List<Recorder>> grouped = new LinkedHashMap<>();
        for (Recorders r : all) {
            r.byName.forEach((name, rec) -> grouped.computeIfAbsent(name, k -> new ArrayList<>()).add(rec));
        }
        List<Summary> out = new ArrayList<>();
        grouped.forEach((name, recs) -> {
            int total = recs.stream().mapToInt(r -> r.count).sum();
            long[] merged = new long[total];
            int at = 0;
            Map<Integer, Integer> statuses = new TreeMap<>();
            for (Recorder r : recs) {
                System.arraycopy(r.nanos, 0, merged, at, r.count);
                at += r.count;
                r.statuses.forEach((s, n) -> statuses.merge(s, n, Integer::sum));
            }
            Arrays.sort(merged);
            long requests = statuses.values().stream().mapToLong(Integer::longValue).sum();
            out.add(new Summary(name, requests, requests / wallSeconds, ms(merged, 0.50), ms(merged, 0.95),
                    ms(merged, 0.99), total == 0 ? 0 : merged[total - 1] / 1e6, statuses));
        });
        return out;
    }

    static double ms(long[] sorted, double quantile) {
        if (sorted.length == 0) {
            return 0;
        }
        int index = (int) Math.min(sorted.length - 1, Math.ceil(quantile * sorted.length) - 1);
        return sorted[Math.max(0, index)] / 1e6;
    }

    // ---------------------------------------------------------------- the run

    static final AtomicLong depositsAccepted = new AtomicLong();
    static final AtomicLong replayMismatches = new AtomicLong();
    static final AtomicLong replaysChecked = new AtomicLong();
    static List<User> users;

    public static void main(String[] args) throws Exception {
        System.out.printf("FinCore load test%n  target:      %s%n  users:       %d%n  concurrency: %d clients%n"
                        + "  per scenario: %d s (after %d s warm-up)%n  scenarios:   %s%n"
                        + "  load generator: Java %s, %d CPUs, %s%n%n",
                BASE, USERS, CONCURRENCY, SECONDS, WARMUP_SECONDS, String.join(",", SCENARIOS),
                System.getProperty("java.version"),
                Runtime.getRuntime().availableProcessors(), System.getProperty("os.name"));

        long setupStart = System.nanoTime();
        setUp();
        System.out.printf("Setup: registered, logged in and funded %d users in %.1f s%n%n", USERS,
                (System.nanoTime() - setupStart) / 1e9);

        Map<String, Step> steps = new LinkedHashMap<>();
        steps.put("transfer", LoadTest::transferThenMaybeRetry);
        steps.put("deposit", LoadTest::deposit);
        steps.put("reads", LoadTest::reads);
        steps.put("mixed", LoadTest::mixed);
        Map<String, String> titles = Map.of(
                "transfer", "transfers between random users (half are sent twice with the same key)",
                "deposit", "deposits (each locks its user's system wallet shard, decision 0034)",
                "reads", "reads (balance and one page of history)",
                "mixed", "mixed (60% transfers, 20% deposits, 20% reads)");
        for (String name : SCENARIOS) {
            if (!steps.containsKey(name)) {
                throw new IllegalArgumentException("Unknown scenario " + name + ", use some of " + steps.keySet());
            }
        }

        System.out.printf("Warming up for %d s...%n", WARMUP_SECONDS);
        // Transfers warm up without the retry, so the replay counter only covers measured requests.
        scenario(CONCURRENCY, WARMUP_SECONDS,
                SCENARIOS.getFirst().equals("transfer") ? LoadTest::randomTransfer : steps.get(SCENARIOS.getFirst()));

        List<Summary> rows = new ArrayList<>();
        for (int i = 0; i < SCENARIOS.size(); i++) {
            System.out.printf("Scenario %d/%d: %s%n", i + 1, SCENARIOS.size(), titles.get(SCENARIOS.get(i)));
            rows.addAll(scenario(CONCURRENCY, SECONDS, steps.get(SCENARIOS.get(i))));
        }

        printTable(rows);
        boolean ok = checkMoney();
        System.out.printf("Idempotent replays checked: %d, replies that differed from the first: %d%n",
                replaysChecked.get(), replayMismatches.get());
        System.exit(ok && replayMismatches.get() == 0 ? 0 : 1);
    }

    static void setUp() throws Exception {
        String runId = Long.toString(System.currentTimeMillis(), 36);
        List<User> created = new ArrayList<>(java.util.Collections.nCopies(USERS, null));
        Semaphore limit = new Semaphore(16);   // registration hashes a password (slow on purpose), so do not flood it
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < USERS; i++) {
                int n = i;
                futures.add(executor.submit(() -> {
                    limit.acquire();
                    try {
                        String email = "load" + runId + "u" + n + "@loadtest.local";
                        String body = "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}";
                        require(call("/auth/register", null, null, body), 201, "register " + email);
                        Reply login = call("/auth/login", null, null, body);
                        require(login, 200, "login " + email);
                        Matcher m = TOKEN.matcher(login.body());
                        if (!m.find()) {
                            throw new IllegalStateException("no token for " + email);
                        }
                        String token = m.group(1);
                        require(call("/wallet/deposit", token, "fund-" + UUID.randomUUID(),
                                "{\"amount\":\"" + FUND + "\"}"), 200, "fund " + email);
                        created.set(n, new User(email, token));
                    } finally {
                        limit.release();
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        }
        users = created;
    }

    static void require(Reply r, int expected, String what) {
        if (r.status() != expected) {
            throw new IllegalStateException(what + " returned " + r.status() + ": " + r.body());
        }
    }

    // ---------------------------------------------------------------- scenario steps

    static User randomUser(Random rnd) {
        return users.get(rnd.nextInt(users.size()));
    }

    static void randomTransfer(Recorders r) throws Exception {
        transfer(r, "transfer", false);
    }

    static void transferThenMaybeRetry(Recorders r) throws Exception {
        transfer(r, "transfer", ThreadLocalRandom.current().nextBoolean());
    }

    /** One transfer of 1.00; when `sendTwice` the identical request is repeated and must return an identical reply. */
    static void transfer(Recorders r, String name, boolean sendTwice) throws Exception {
        Random rnd = ThreadLocalRandom.current();
        User from = randomUser(rnd);
        User to;
        do {
            to = randomUser(rnd);
        } while (to == from);
        String key = UUID.randomUUID().toString();
        String json = "{\"receiverEmail\":\"" + to.email() + "\",\"amount\":\"1.00\"}";

        Reply first = call("/transfers", from.token(), key, json);
        r.of(name).add(first);
        if (sendTwice && first.status() == 200) {
            Reply second = call("/transfers", from.token(), key, json);
            r.of("transfer (same key sent again)").add(second);
            replaysChecked.incrementAndGet();
            if (second.status() != 200 || !second.body().equals(first.body())) {
                replayMismatches.incrementAndGet();
            }
        }
    }

    static void deposit(Recorders r) throws Exception {
        Reply reply = call("/wallet/deposit", randomUser(ThreadLocalRandom.current()).token(),
                UUID.randomUUID().toString(), "{\"amount\":\"1.00\"}");
        r.of("deposit").add(reply);
        if (reply.status() == 200) {
            depositsAccepted.incrementAndGet();
        }
    }

    static void reads(Recorders r) throws Exception {
        User u = randomUser(ThreadLocalRandom.current());
        r.of("GET /wallet").add(call("/wallet", u.token(), null, null));
        r.of("GET /transactions (page of 20)").add(call("/transactions?size=20", u.token(), null, null));
    }

    static void mixed(Recorders r) throws Exception {
        int dice = ThreadLocalRandom.current().nextInt(10);
        if (dice < 6) {
            transfer(r, "mixed: transfer", false);
        } else if (dice < 8) {
            Reply reply = call("/wallet/deposit", randomUser(ThreadLocalRandom.current()).token(),
                    UUID.randomUUID().toString(), "{\"amount\":\"1.00\"}");
            r.of("mixed: deposit").add(reply);
            if (reply.status() == 200) {
                depositsAccepted.incrementAndGet();
            }
        } else {
            r.of("mixed: GET /wallet").add(call("/wallet", randomUser(ThreadLocalRandom.current()).token(), null, null));
        }
    }

    // ---------------------------------------------------------------- results

    static void printTable(List<Summary> rows) {
        System.out.println();
        System.out.println("| Scenario | Requests | Req/s | p50 ms | p95 ms | p99 ms | max ms | Status codes |");
        System.out.println("|---|---:|---:|---:|---:|---:|---:|---|");
        for (Summary s : rows) {
            System.out.printf("| %s | %d | %.0f | %.1f | %.1f | %.1f | %.0f | %s |%n", s.name(), s.requests(),
                    s.perSecond(), s.p50(), s.p95(), s.p99(), s.max(), s.statuses());
        }
        System.out.println();
    }

    /**
     * Transfers only move money, so the total across all users must be exactly: users x 100,000.00 funded at the
     * start, plus 1.00 for every deposit the server accepted. Anything else means money was created or destroyed.
     */
    static boolean checkMoney() throws Exception {
        BigDecimal actual = BigDecimal.ZERO;
        for (User u : users) {
            Reply r = call("/wallet", u.token(), null, null);
            Matcher m = BALANCE.matcher(r.body());
            if (r.status() != 200 || !m.find()) {
                System.out.println("MONEY CHECK FAILED: could not read the balance of " + u.email());
                return false;
            }
            actual = actual.add(new BigDecimal(m.group(1)));
        }
        BigDecimal expected = new BigDecimal(FUND).multiply(BigDecimal.valueOf(USERS))
                .add(BigDecimal.valueOf(depositsAccepted.get()));
        boolean ok = actual.compareTo(expected) == 0;
        System.out.printf("Money check: expected %s (= %d users x %s + %d accepted deposits of 1.00), found %s -> %s%n",
                expected.toPlainString(), USERS, FUND, depositsAccepted.get(), actual.toPlainString(),
                ok ? "PASS" : "FAILED");
        return ok;
    }
}
