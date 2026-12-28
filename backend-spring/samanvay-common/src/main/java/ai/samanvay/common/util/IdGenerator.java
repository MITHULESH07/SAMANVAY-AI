package ai.samanvay.common.util;

import java.time.Instant;
import java.time.LocalTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

public final class IdGenerator {
    private static final AtomicLong REQ_COUNTER = new AtomicLong(0);
    private static final AtomicLong TOOL_COUNTER = new AtomicLong(0);
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final ZoneId INDIA_ZONE = ZoneId.of("Asia/Kolkata");

    private IdGenerator() {}

    public static int simLatency(int minMs, int maxMs) {
        int ms = ThreadLocalRandom.current().nextInt(minMs, Math.max(minMs + 1, maxMs));
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return ms;
    }

    public static String genRequestId() {
        long c = REQ_COUNTER.incrementAndGet();
        String suffix = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase();
        return String.format("REQ-%d-%03d-%s", Year.now().getValue(), c, suffix);
    }

    public static String genToolCallId() {
        long c = TOOL_COUNTER.incrementAndGet();
        return String.format("TOOL-%03d", c);
    }

    public static String genAppId(String prefix) {
        int n = ThreadLocalRandom.current().nextInt(10000, 100000);
        return String.format("%s-%d-%d", prefix, Year.now().getValue(), n);
    }

    public static String genVerificationId() {
        int n = ThreadLocalRandom.current().nextInt(10000, 100000);
        return String.format("VER-%d-%d", Year.now().getValue(), n);
    }

    public static String genPlanId() {
        String rand = Long.toString(ThreadLocalRandom.current().nextLong(36L * 36 * 36 * 36), 36).toUpperCase();
        while (rand.length() < 4) rand = "0" + rand;
        return "PLAN-" + System.currentTimeMillis() + "-" + rand.substring(0, 4);
    }

    public static String nowIso() {
        return Instant.now().toString();
    }

    public static String nowTime() {
        return LocalTime.now(INDIA_ZONE).format(TIME_FMT);
    }
}
