package ru.nir.medorg.loadgen;

import java.io.BufferedWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Генератор нагрузки с открытым контуром: запросы уходят с постоянной интенсивностью независимо от того,
 * успел ли сервис ответить на предыдущие. Так задержки сервиса не занижают нагрузку.
 *
 * <p>Режим write шлёт кадровые события (60 % переводы, 20 % увольнения, 20 % приёмы) по случайным
 * сотрудникам; режим read читает карточки сотрудников. Последовательность задаётся параметром seed.
 */
public final class LoadGenerator {

    private static final String[] DEPARTMENTS = {
        "Приёмное отделение", "Терапевтическое отделение № 1", "Отделение реанимации", "Аптека",
        "Клинико-диагностическая лаборатория", "Отдел информационных технологий", "Регистратура", "Бухгалтерия"
    };
    private static final Pattern EVENT_ID = Pattern.compile("\"eventId\":\"([^\"]+)\"");

    private LoadGenerator() {
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> a = parse(args);
        String base = a.getOrDefault("base", "http://localhost:8081");
        boolean write = "write".equals(a.getOrDefault("mode", "write"));
        double rate = Double.parseDouble(a.getOrDefault("rate", "50"));
        double duration = Double.parseDouble(a.getOrDefault("duration", "10"));
        int employees = Integer.parseInt(a.getOrDefault("employees", "5000"));
        long seed = Long.parseLong(a.getOrDefault("seed", "7"));
        String token = a.get("token");
        Path out = Path.of(a.getOrDefault("out", "requests.jsonl"));

        int total = (int) Math.round(rate * duration);
        long intervalNanos = (long) (1_000_000_000L / rate);
        double[] sentAtMs = new double[total];
        double[] latencyMs = new double[total];
        int[] status = new int[total];
        String[] eventId = new String[total];

        ExecutorService executor = Executors.newFixedThreadPool(4);
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .executor(executor)
                .build();
        Random rnd = new Random(seed);
        CompletableFuture<?>[] futures = new CompletableFuture<?>[total];

        long start = System.nanoTime();
        for (int i = 0; i < total; i++) {
            long due = start + i * intervalNanos;
            long wait;
            while ((wait = due - System.nanoTime()) > 0) {
                LockSupport.parkNanos(wait);
            }
            String employee = String.format("E%05d", 1 + rnd.nextInt(employees));
            HttpRequest.Builder rb = HttpRequest.newBuilder().timeout(Duration.ofSeconds(10));
            if (token != null) {
                rb.header("X-Auth-Token", token);
            }
            if (write) {
                rb.uri(URI.create(base + "/employees/" + employee + "/events"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body(rnd), StandardCharsets.UTF_8));
            } else {
                rb.uri(URI.create(base + "/employees/" + employee)).GET();
            }
            final int idx = i;
            final long sent = System.nanoTime();
            sentAtMs[idx] = (sent - start) / 1e6;
            futures[i] = client.sendAsync(rb.build(), HttpResponse.BodyHandlers.ofString())
                    .handle((response, error) -> {
                        latencyMs[idx] = (System.nanoTime() - sent) / 1e6;
                        if (error != null) {
                            status[idx] = 0;
                        } else {
                            status[idx] = response.statusCode();
                            Matcher m = EVENT_ID.matcher(response.body());
                            if (m.find()) {
                                eventId[idx] = m.group(1);
                            }
                        }
                        return null;
                    });
        }
        try {
            CompletableFuture.allOf(futures).get(60, TimeUnit.SECONDS);
        } catch (Exception e) {
            System.err.println("Не все ответы получены: " + e);
        }
        double elapsed = (System.nanoTime() - start) / 1e9;
        executor.shutdownNow();

        int ok = 0;
        try (BufferedWriter w = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            for (int i = 0; i < total; i++) {
                if (status[i] == 200) {
                    ok++;
                }
                w.write(String.format(Locale.ROOT,
                        "{\"i\":%d,\"t_ms\":%.3f,\"lat_ms\":%.3f,\"status\":%d,\"eventId\":%s}%n",
                        i, sentAtMs[i], latencyMs[i], status[i],
                        eventId[i] == null ? "null" : "\"" + eventId[i] + "\""));
            }
        }
        System.out.printf(Locale.ROOT, "{\"sent\":%d,\"ok\":%d,\"elapsed_s\":%.3f,\"rate\":%.1f}%n",
                total, ok, elapsed, total / elapsed);
    }

    /** Тело кадрового события: 60 % переводы, 20 % увольнения, 20 % приёмы. */
    private static String body(Random rnd) {
        int p = rnd.nextInt(100);
        String department = DEPARTMENTS[rnd.nextInt(DEPARTMENTS.length)];
        if (p < 60) {
            return "{\"type\":\"TRANSFERRED\",\"department\":\"" + department + "\"}";
        }
        if (p < 80) {
            return "{\"type\":\"DISMISSED\"}";
        }
        return "{\"type\":\"HIRED\",\"department\":\"" + department + "\"}";
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> result = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            result.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        }
        return result;
    }
}
