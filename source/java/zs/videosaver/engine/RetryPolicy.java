package zs.videosaver.engine;

/**
 * HyperDownload 3.0 — Intelligent Retry (v7.0, §7).
 * Pure logic, JVM-testable. Handles exponential backoff with jitter,
 * Retry-After, and temporary/permanent/expired classification (§14).
 */
public final class RetryPolicy {

    public static final int TEMPORARY = 0;
    public static final int PERMANENT = 1;
    public static final int EXPIRED   = 2; // media URL died after earlier success → re-extract

    public static final int MAX_ATTEMPTS = 5;

    /** Classify an HTTP status per §7 (403/404/408/416/429/5xx) — never infinite retry. */
    public static int classify(int status) {
        if (status == 408 || status == 429) return TEMPORARY;
        if (status >= 500 && status <= 599) return TEMPORARY;
        if (status == 403 || status == 404 || status == 410) return EXPIRED;
        if (status == 416) return PERMANENT; // bad range after ETag change → caller re-probes
        if (status == 400 || status == 401 || status == 405 || status == 451) return PERMANENT;
        if (status >= 400) return TEMPORARY; // unknown 4xx: give backoff a chance, capped
        return TEMPORARY;
    }

    /** Classify a transport exception (network failure family, §14). */
    public static int classify(Exception e) {
        String m = String.valueOf(e).toLowerCase();
        if (m.contains("connect") || m.contains("timeout") || m.contains("reset")
                || m.contains("eof") || m.contains("stream") || m.contains("network")
                || m.contains("unreachable")) return TEMPORARY;
        if (m.contains("ssl") || m.contains("certificate")) return PERMANENT;
        return TEMPORARY;
    }

    /** Exponential backoff 0.8s × 1.7^n with ±20% jitter, capped at 60s, honoring Retry-After. */
    public static long nextDelayMs(int attempt, String retryAfterHeader) {
        if (retryAfterHeader != null && retryAfterHeader.length() > 0) {
            try {
                long ra = (long) (Double.parseDouble(retryAfterHeader.trim()) * 1000.0);
                if (ra >= 0 && ra <= 120_000L) {
                    // never go BELOW what the server asked: only add 0..20%
                    return ra + (long) (Math.random() * 0.2 * ra);
                }
            } catch (NumberFormatException ignore) {}
        }
        double base = 800.0 * Math.pow(1.7, Math.max(0, attempt));
        long d = Math.min(60_000L, (long) base);
        return d + jitter(d);
    }

    private static long jitter(long v) {
        double j = (Math.random() * 0.4) - 0.2; // ±20%
        return (long) (v * j);
    }

    /** True when this attempt count is the last allowed — permanent stop, honest failure (§14). */
    public static boolean exhausted(int attempt) {
        return attempt >= MAX_ATTEMPTS;
    }

    /** User-facing category for a class (engine keeps text generic; UI localizes). */
    public static String category(int cls) {
        switch (cls) {
            case TEMPORARY: return "temporary";
            case EXPIRED:   return "expired";
            default:        return "permanent";
        }
    }

    private RetryPolicy() {}
}
