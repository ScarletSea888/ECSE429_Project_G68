package ca.mcgill.ecse429.partc;

import com.sun.management.OperatingSystemMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ECSE 429 Part C: controlled Todo API workload generator and measurement harness.
 *
 * Benchmarks POST /todos, POST /todos/{id}, DELETE /todos/{id} at increasing
 * pre-existing background collection sizes. Java 21, no external dependencies.
 *
 * SAFETY: Deletes only IDs returned by its own successful POST /todos requests.
 * Keep the service running throughout; don't modify the collection concurrently.
 */
public final class PerformanceBenchmark {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
        .withZone(java.time.ZoneOffset.UTC);

    private final Settings config;
    private final HttpClient http;
    private final Random random;
    private final OperatingSystemMXBean os;
    private final String runId;
    private final Path directory;
    private final Set<String> createdIds = new LinkedHashSet<>();
    private final CsvWriter raw;
    private final CsvWriter system;
    private final CsvWriter summary;

    private String originalResponse;
    private final Map<String, String> originalItems = new java.util.LinkedHashMap<>();
    private int originalCount;

    private PerformanceBenchmark(Settings config) throws IOException {
        this.config = config;
        this.http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .build();
        this.random = new Random(config.seed);
        this.os = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        this.runId = STAMP.format(Instant.now()) + "_seed" + config.seed;
        this.directory = config.output.resolve(runId);
        Files.createDirectories(directory);
        this.raw = new CsvWriter(directory.resolve("transactions.csv"),
            "run_id,timestamp_utc,workload_objects,repeat,operation,iteration,elapsed_ms,http_status");
        this.system = new CsvWriter(directory.resolve("system_samples.csv"),
            "run_id,timestamp_utc,workload_objects,repeat,operation,elapsed_ms,system_cpu_percent,available_memory_mib,used_memory_mib");
        this.summary = new CsvWriter(directory.resolve("summary.csv"),
            "run_id,workload_objects,actual_objects_before,repeat,operation,transactions,mean_ms,median_ms,p95_ms,mean_system_cpu_percent,peak_system_cpu_percent,mean_available_memory_mib,min_available_memory_mib,mean_used_memory_mib,monitor_samples");
    }

    public static void main(String[] args) {
        try {
            Settings settings = Settings.parse(args);
            new PerformanceBenchmark(settings).run();
        } catch (Exception e) {
            System.err.println("BENCHMARK FAILED: " + e.getMessage());
            e.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private void run() throws Exception {
        Exception mainFailure = null;
        try {
            Response first;
            try {
                first = get("/todos");
            } catch (IOException unavailable) {
                throw new IOException("Todo API not reachable at " + config.baseUrl
                    + ". Start runTodoManagerRestAPI-1.5.5.jar before running the benchmark.", unavailable);
            }
            require(first.status == 200, "GET /todos returned HTTP " + first.status
                + "; start the API on http://localhost:4567 first.");
            originalResponse = first.body;
            originalCount = countTodos(first.body);
            for (String id : todoIds(first.body)) {
                Response item = get("/todos/" + id);
                require(item.status == 200, "Cannot snapshot initial Todo " + id);
                originalItems.put(id, item.body);
            }
            require(originalItems.size() == originalCount,
                "Could not reliably extract all initial Todo IDs from collection response");
            System.out.printf(Locale.US, "Part C benchmark | API %s | baseline objects: %d%n",
                config.baseUrl, originalCount);
            System.out.printf(Locale.US, "Sizes=%s | repeats=%d | operations/phase=%d | seed=%d%n",
                config.sizes, config.repeats, config.operations, config.seed);
            System.out.println("Data directory: " + directory.toAbsolutePath());
            Files.writeString(directory.resolve("run_info.txt"),
                "run_id=" + runId + "\napi=" + config.baseUrl + "\njava=" + System.getProperty("java.version")
                + "\nos=" + System.getProperty("os.name") + "\ninitial_objects=" + originalCount
                + "\nsizes=" + config.sizes + "\nrepeats=" + config.repeats
                + "\nops_per_phase=" + config.operations + "\nrequest_pacing_ms=" + config.paceMs
                + "\nmonitor_interval_ms=" + config.intervalMs
                + "\nseed=" + config.seed
                + "\nmetrics=system-wide OS CPU and physical memory; NOT isolated Todo JVM metrics\n"
                + "\nMethod: each size is N benchmark Todos plus any pre-existing Todos."
                + "\nCreate adds up to ops Todos during the timed phase."
                + "\nDelete removes ops Todos staged before the timed phase."
                + "\nSetup, cleanup, and pre-staging are excluded from transaction timing.\n",
                StandardCharsets.UTF_8);

            warmUp();
            for (int size : config.sizes) {
                for (int rep = 1; rep <= config.repeats; rep++) {
                    System.out.printf(Locale.US, "%nPreparing %d Todos | repetition %d/%d%n",
                        size, rep, config.repeats);
                    try {
                        List<String> background = new ArrayList<>();
                        for (int i = 0; i < size; i++) {
                            background.add(createTodo(false));
                            if ((i + 1) % 250 == 0) {
                                System.out.printf(Locale.US, "  prepared %d/%d%n", i + 1, size);
                            }
                        }
                        checkCount(originalCount + size, "after preparation");
                        createPhase(size, rep);
                        updatePhase(size, rep, background);
                        deletePhase(size, rep);
                    } finally {
                        cleanAllTracked();
                        confirmOriginalState();
                    }
                }
            }
            System.out.println("\nCOMPLETE: benchmark data saved in " + directory.toAbsolutePath());
            System.out.println("All temporary Todo objects removed; initial collection restored.");
        } catch (Exception error) {
            mainFailure = error;
            throw error;
        } finally {
            // On an exception, still make a best effort to clean only benchmark-created IDs.
            try {
                cleanAllTracked();
                if (originalResponse != null) confirmOriginalState();
            } catch (Exception cleanupError) {
                if (mainFailure != null) mainFailure.addSuppressed(cleanupError);
                else throw cleanupError;
            } finally {
                raw.close();
                system.close();
                summary.close();
            }
        }
    }

    private void warmUp() throws Exception {
        System.out.println("Warming up the HTTP client and service (not measured)...");
        for (int i = 0; i < 8; i++) {
            String id = createTodo(false);
            Response update = updateTodo(id, i);
            require(update.status == 200, "Warmup update failed (HTTP " + update.status + ")");
            removeTodo(id);
        }
        confirmOriginalState();
    }

    private void createPhase(int size, int rep) throws Exception {
        int before = countNow();
        require(before == originalCount + size, "Unexpected collection size before create phase");
        List<Long> durations = new ArrayList<>();
        List<String> newIds = new ArrayList<>();
        try (ResourceMonitor monitor = new ResourceMonitor(size, rep, "create")) {
            for (int i = 0; i < config.operations; i++) {
                CreateResult created = createTodoOutcome(false);
                newIds.add(created.id());
                record(durations, size, rep, "create", i + 1,
                    created.elapsedNanos(), 201);
                pace(i);
            }
            monitor.stop();
            recordSummary(size, before, rep, "create", durations, monitor);
        } finally {
            // Only benchmark records are removed, even when the operation fails.
            for (String id : newIds) removeTodo(id);
        }
        checkCount(before, "after create phase cleanup");
    }

    private void updatePhase(int size, int rep, List<String> background) throws Exception {
        int before = countNow();
        require(!background.isEmpty(), "Update phase requires a positive workload size");
        List<Long> durations = new ArrayList<>();
        try (ResourceMonitor monitor = new ResourceMonitor(size, rep, "update")) {
            for (int i = 0; i < config.operations; i++) {
                String id = background.get(random.nextInt(background.size()));
                Response result = updateTodo(id, i);
                require(result.status == 200, "Update returned HTTP " + result.status);
                record(durations, size, rep, "update", i + 1,
                    result.elapsedNanos(), result.status);
                pace(i);
            }
            monitor.stop();
            recordSummary(size, before, rep, "update", durations, monitor);
        }
        checkCount(before, "after update phase");
    }

    private void deletePhase(int size, int rep) throws Exception {
        // Pre-stage the records BEFORE starting the measurement. No creation is
        // performed during this timed deletion phase.
        List<String> deletionTargets = new ArrayList<>();
        try {
            for (int i = 0; i < config.operations; i++) {
                deletionTargets.add(createTodo(false));
            }
            int before = countNow();
            List<Long> durations = new ArrayList<>();
            try (ResourceMonitor monitor = new ResourceMonitor(size, rep, "delete")) {
                for (int i = 0; i < deletionTargets.size(); i++) {
                    String id = deletionTargets.get(i);
                    Response result = deleteTodo(id);
                    require(result.status == 200, "Delete returned HTTP " + result.status);
                    createdIds.remove(id);
                    record(durations, size, rep, "delete", i + 1,
                        result.elapsedNanos(), result.status);
                    pace(i);
                }
                monitor.stop();
                recordSummary(size, before, rep, "delete", durations, monitor);
            }
        } finally {
            for (String id : deletionTargets) removeTodo(id);
        }
        checkCount(originalCount + size, "after delete phase");
    }

    private void pace(int iteration) throws InterruptedException {
        // Fixed request spacing gives the OS sampler multiple observations.
        // This delay is NOT counted in per-request wall-clock latency.
        if (config.paceMs > 0 && iteration + 1 < config.operations) {
            Thread.sleep(config.paceMs);
        }
    }

    private void record(List<Long> durations, int size, int rep, String op,
                        int iteration, long elapsedNanos, int status) throws IOException {
        durations.add(elapsedNanos);
        raw.row(runId, Instant.now().toString(), size, rep, op, iteration,
            fmt(elapsedNanos / 1_000_000.0), status);
    }

    private void recordSummary(int size, int before, int rep, String op,
                               List<Long> durations, ResourceMonitor monitor) throws IOException {
        List<Long> sorted = new ArrayList<>(durations);
        Collections.sort(sorted);
        double mean = sorted.stream().mapToDouble(Long::doubleValue).average().orElse(Double.NaN) / 1e6;
        double median = percentile(sorted, .50) / 1e6;
        double p95 = percentile(sorted, .95) / 1e6;
        List<Sample> samples = monitor.getSamples();
        double cpuMean = samples.stream().filter(s -> s.cpuPct >= 0)
            .mapToDouble(s -> s.cpuPct).average().orElse(Double.NaN);
        double cpuPeak = samples.stream().filter(s -> s.cpuPct >= 0)
            .mapToDouble(s -> s.cpuPct).max().orElse(Double.NaN);
        double availableMean = samples.stream().filter(s -> s.freeMib >= 0)
            .mapToDouble(s -> s.freeMib).average().orElse(Double.NaN);
        double availableMin = samples.stream().filter(s -> s.freeMib >= 0)
            .mapToDouble(s -> s.freeMib).min().orElse(Double.NaN);
        double usedMean = samples.stream().filter(s -> s.usedMib >= 0)
            .mapToDouble(s -> s.usedMib).average().orElse(Double.NaN);
        summary.row(runId, size, before, rep, op, durations.size(),
            fmt(mean), fmt(median), fmt(p95), fmt(cpuMean), fmt(cpuPeak),
            fmt(availableMean), fmt(availableMin), fmt(usedMean), samples.size());
        System.out.printf(Locale.US,
            "  %-6s | %2d requests | mean %8.2f ms | median %8.2f ms | host CPU %6s%% | free memory %8s MiB%n",
            op, durations.size(), mean, median, fmt(cpuMean), fmt(availableMean));
    }

    private static double percentile(List<Long> sorted, double percentile) {
        if (sorted.isEmpty()) return Double.NaN;
        double position = percentile * (sorted.size() - 1);
        int lo = (int) Math.floor(position), hi = (int) Math.ceil(position);
        return sorted.get(lo) + (sorted.get(hi) - sorted.get(lo)) * (position - lo);
    }

    private String createTodo(boolean done) throws Exception {
        return createTodoOutcome(done).id();
    }

    private CreateResult createTodoOutcome(boolean done) throws Exception {
        String title = "PartC_" + randomToken(16);
        String description = "Performance study: " + randomToken(30);
        String json = "{\"title\":\"" + title + "\",\"doneStatus\":" + done
            + ",\"description\":\"" + description + "\"}";
        Response result = send("POST", "/todos", json);
        require(result.status == 201, "Create returned HTTP " + result.status + ": " + result.body);
        String location = result.headers.firstValue("Location").orElse(null);
        require(location != null && !location.isBlank(), "Created Todo has no Location header");
        String id = location.substring(location.lastIndexOf('/') + 1);
        require(id.matches("[0-9]+"), "Unexpected Todo id in Location: " + location);
        require(createdIds.add(id), "Duplicate created Todo ID returned: " + id);
        return new CreateResult(id, result.elapsedNanos());
    }

    private Response updateTodo(String id, int index) throws Exception {
        String json = "{\"title\":\"PartC_updated_" + randomToken(12)
            + "\",\"doneStatus\":" + (index % 2 == 0)
            + ",\"description\":\"Revised benchmark entry " + randomToken(18) + "\"}";
        return send("POST", "/todos/" + id, json);
    }

    private void removeTodo(String id) throws Exception {
        if (!createdIds.contains(id)) return;
        Response deleted = deleteTodo(id);
        require(deleted.status == 200 || deleted.status == 404,
            "Cleanup failed for benchmark Todo " + id + ": HTTP " + deleted.status);
        createdIds.remove(id);
    }

    private void cleanAllTracked() throws Exception {
        List<String> toDelete = new ArrayList<>(createdIds);
        Exception failed = null;
        for (String id : toDelete) {
            try { removeTodo(id); }
            catch (Exception e) {
                if (failed == null) failed = e;
                else failed.addSuppressed(e);
            }
        }
        if (failed != null) throw failed;
    }

    private Response deleteTodo(String id) throws Exception {
        return send("DELETE", "/todos/" + id, null);
    }

    private Response get(String path) throws Exception {
        return send("GET", path, null);
    }

    private Response send(String method, String path, String json) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder()
            .uri(URI.create(config.baseUrl + path))
            .timeout(Duration.ofSeconds(15))
            .header("Accept", "application/json");
        if (json != null) request.header("Content-Type", "application/json");
        switch (method) {
            case "POST" -> request.POST(HttpRequest.BodyPublishers.ofString(json));
            case "GET" -> request.GET();
            case "DELETE" -> request.DELETE();
            default -> throw new IllegalArgumentException("Invalid HTTP method " + method);
        }
        HttpRequest finalizedRequest = request.build();
        long start = System.nanoTime();
        HttpResponse<String> response = http.send(finalizedRequest,
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        long elapsed = System.nanoTime() - start;
        return new Response(response.statusCode(), response.body(), response.headers(), elapsed);
    }

    private int countNow() throws Exception {
        Response response = get("/todos");
        require(response.status == 200, "GET /todos failed (HTTP " + response.status + ")");
        return countTodos(response.body);
    }

    private void checkCount(int expected, String stage) throws Exception {
        int actual = countNow();
        require(actual == expected, "Expected " + expected + " Todos " + stage + ", got " + actual);
    }

    private static int countTodos(String body) {
        return todoIds(body).size();
    }

    private static Set<String> todoIds(String body) {
        // The Thingifier collection representation uses an ID field on each Todo.
        // Only numeric ID values from that JSON representation are extracted.
        Pattern pattern = Pattern.compile("\"id\"\\s*:\\s*\"?(\\d+)\"?");
        Matcher matcher = pattern.matcher(body);
        Set<String> result = new LinkedHashSet<>();
        while (matcher.find()) result.add(matcher.group(1));
        return result;
    }

    private void confirmOriginalState() throws Exception {
        Response response = get("/todos");
        require(response.status == 200, "Cannot confirm restoration: GET /todos failed");
        require(countTodos(response.body) == originalCount,
            "Initial Todo count not restored; verify and clean benchmark records");
        require(todoIds(response.body).equals(originalItems.keySet()),
            "Todo IDs changed; benchmark cleanup may be incomplete or external data was edited");
        for (Map.Entry<String, String> initial : originalItems.entrySet()) {
            Response item = get("/todos/" + initial.getKey());
            require(item.status == 200 && item.body.equals(initial.getValue()),
                "Original Todo " + initial.getKey() + " has different data after benchmark");
        }
    }

    private String randomToken(int length) {
        String alphabet = "abcdefghjkmnpqrstuvwxyz23456789";
        StringBuilder out = new StringBuilder(length);
        for (int i = 0; i < length; i++) out.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return out.toString();
    }

    private static String fmt(double number) {
        return Double.isFinite(number) ? String.format(Locale.US, "%.3f", number) : "";
    }
    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    private record Response(int status, String body, java.net.http.HttpHeaders headers,
                            long elapsedNanos) {}
    private record CreateResult(String id, long elapsedNanos) {}
    private record Sample(String timestampUtc, long elapsedMs, double cpuPct,
                          double freeMib, double usedMib) {}

    private final class ResourceMonitor implements AutoCloseable {
        private final int size;
        private final int repeat;
        private final String operation;
        private final List<Sample> samples = Collections.synchronizedList(new ArrayList<>());
        private final AtomicBoolean recording = new AtomicBoolean(true);
        private final long start = System.nanoTime();
        private final Thread worker;

        ResourceMonitor(int size, int repeat, String operation) {
            this.size = size;
            this.repeat = repeat;
            this.operation = operation;
            this.worker = new Thread(() -> {
                while (recording.get()) {
                    collect();
                    try { Thread.sleep(config.intervalMs); }
                    catch (InterruptedException e) { break; }
                }
            }, "os-resource-sampler");
            worker.setDaemon(true);
            worker.start();
        }

        private void collect() {
            double cpu = os.getCpuLoad();   // 0..1, or -1 if unsupported
            long freeBytes = os.getFreeMemorySize();
            long totalBytes = os.getTotalMemorySize();
            double freeMib = freeBytes >= 0 ? freeBytes / (1024.0 * 1024.0) : -1;
            double usedMib = freeBytes >= 0 && totalBytes >= freeBytes
                ? (totalBytes - freeBytes) / (1024.0 * 1024.0) : -1;
            samples.add(new Sample(Instant.now().toString(),
                (System.nanoTime() - start) / 1_000_000,
                cpu < 0 ? -1 : cpu * 100, freeMib, usedMib));
        }

        void stop() throws IOException, InterruptedException {
            if (!recording.getAndSet(false)) return;
            worker.interrupt();
            worker.join();
            if (samples.isEmpty()) collect();
            synchronized (samples) {
                for (Sample sample : samples) {
                    system.row(runId, sample.timestampUtc(), size, repeat, operation,
                        sample.elapsedMs(), sample.cpuPct() < 0 ? "" : fmt(sample.cpuPct()),
                        sample.freeMib() < 0 ? "" : fmt(sample.freeMib()),
                        sample.usedMib() < 0 ? "" : fmt(sample.usedMib()));
                }
            }
        }

        List<Sample> getSamples() { return List.copyOf(samples); }
        @Override public void close() throws Exception { stop(); }
    }

    private static final class CsvWriter implements AutoCloseable {
        private final java.io.BufferedWriter writer;
        CsvWriter(Path path, String header) throws IOException {
            writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            writer.write(header);
            writer.newLine();
        }
        synchronized void row(Object... columns) throws IOException {
            for (int i = 0; i < columns.length; i++) {
                if (i != 0) writer.write(',');
                String value = String.valueOf(columns[i]);
                if (value.indexOf(',') != -1 || value.indexOf('"') != -1) {
                    writer.write('"');
                    writer.write(value.replace("\"", "\"\""));
                    writer.write('"');
                } else writer.write(value);
            }
            writer.newLine();
            writer.flush();
        }
        @Override public void close() throws IOException { writer.close(); }
    }

    private record Settings(String baseUrl, List<Integer> sizes, int repeats, int operations,
                            int intervalMs, int paceMs, long seed, Path output) {
        static Settings parse(String[] args) {
            String baseUrl = "http://localhost:4567";
            List<Integer> sizes = List.of(50, 100, 250, 500);
            int repeats = 3;
            int operations = 30;
            int intervalMs = 100;
            int paceMs = 50;
            long seed = 4292026;
            Path output = Path.of("results");
            for (String argument : args) {
                String[] pair = argument.split("=", 2);
                require(pair.length == 2 && pair[0].startsWith("--"),
                    "Use --name=value options, not " + argument);
                switch (pair[0]) {
                    case "--url" -> baseUrl = pair[1].replaceAll("/$", "");
                    case "--sizes" -> sizes = Arrays.stream(pair[1].split(","))
                        .map(Integer::parseInt).toList();
                    case "--repeats" -> repeats = Integer.parseInt(pair[1]);
                    case "--ops" -> operations = Integer.parseInt(pair[1]);
                    case "--interval-ms" -> intervalMs = Integer.parseInt(pair[1]);
                    case "--pace-ms" -> paceMs = Integer.parseInt(pair[1]);
                    case "--seed" -> seed = Long.parseLong(pair[1]);
                    case "--out" -> output = Path.of(pair[1]);
                    default -> throw new IllegalArgumentException("Unknown option: " + pair[0]);
                }
            }
            URI uri = URI.create(baseUrl);
            require("http".equals(uri.getScheme()) && uri.getPort() == 4567 &&
                Set.of("localhost", "127.0.0.1").contains(uri.getHost()),
                "Safety guard: benchmark only accepts http://localhost:4567");
            require(!sizes.isEmpty() && sizes.stream().allMatch(n -> n >= 1 && n <= 10_000),
                "Workload sizes must be between 1 and 10,000");
            require(repeats >= 1 && repeats <= 20 && operations >= 2 && operations <= 500,
                "Repeats must be 1..20; ops must be 2..500");
            require(intervalMs >= 25 && intervalMs <= 3000,
                "Sampling interval must be 25..3000 ms");
            require(paceMs >= 0 && paceMs <= 5000, "Request pacing must be 0..5000 ms");
            return new Settings(baseUrl, sizes, repeats, operations, intervalMs, paceMs, seed, output);
        }
    }
}
