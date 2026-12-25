package io.github.sweetime;

/**
 * ZenzLite live-refinement (ZL稼働) timing and counters, so a real-device user
 * can verify that ZL actually ran from ケータイ設定 → [#] このアプリについて・診断
 * and logcat (tag {@code SweetIME}).
 *
 * <p>Pure Java (no Android imports) so the timing clamp and counters are
 * host-testable. The IME service and the settings activity share one process,
 * so the static counters are visible from both.
 */
final class ZlDiagnostics {
    /** Debounce before a background live refinement (kept snappy for typing). */
    static final long LIVE_DELAY_MS = 250;
    /** Wait for Enter when no refine() latency has been measured yet. */
    static final long ENTER_WAIT_MS = 900;
    static final long ENTER_WAIT_MIN_MS = 500;
    static final long ENTER_WAIT_MAX_MS = 1500;

    private static long done;
    private static long changed;
    private static long unchanged;
    private static long cancel;
    private static long timeout;
    private static long lowLoadSkip;
    private static long lastMs = -1;
    private static String lastEvent = "未実行";

    private ZlDiagnostics() {}

    /** Clears every counter (tests). */
    static synchronized void reset() {
        done = changed = unchanged = cancel = timeout = lowLoadSkip = 0;
        lastMs = -1;
        lastEvent = "未実行";
    }

    /**
     * Enter wait: 900 ms by default, or 1.5× the last measured refine()
     * latency, clamped to [500, 1500] ms so a slow ARMv7 CPU gets a fair
     * chance without making Enter feel stuck.
     */
    static long clampEnterWaitMs(long lastRefineMs) {
        if (lastRefineMs <= 0) return ENTER_WAIT_MS;
        long padded = lastRefineMs + (lastRefineMs + 1) / 2;
        long wait = Math.max(ENTER_WAIT_MS, padded);
        return Math.max(ENTER_WAIT_MIN_MS, Math.min(ENTER_WAIT_MAX_MS, wait));
    }

    static synchronized long enterWaitMs() {
        return clampEnterWaitMs(lastMs);
    }

    static synchronized long lastMs() {
        return lastMs;
    }

    /** Records a completed refine; returns whether this event should be logged. */
    static synchronized boolean recordDone(long ms, boolean didChange) {
        if (ms >= 0) lastMs = ms;
        done++;
        if (didChange) {
            changed++;
            lastEvent = "changed";
        } else {
            unchanged++;
            lastEvent = "unchanged";
        }
        return shouldLog();
    }

    /** Records cancel / timeout / low_load_skip; returns whether to log. */
    static synchronized boolean record(String event) {
        switch (event) {
            case "cancel": cancel++; break;
            case "timeout": timeout++; break;
            case "low_load_skip": lowLoadSkip++; break;
            default: break;
        }
        lastEvent = event;
        return shouldLog();
    }

    /** Non-spammy: first few events, then every 16th. */
    private static boolean shouldLog() {
        long total = done + cancel + timeout + lowLoadSkip;
        return total <= 3 || total % 16 == 0;
    }

    /**
     * One-line summary for 診断 and logcat:
     * {@code ZL last_ms=… done=… changed=… unchanged=… cancel=… timeout=… low_load_skip=… last=…}.
     */
    static synchronized String summary() {
        return "ZL last_ms=" + (lastMs < 0 ? "-" : Long.toString(lastMs))
                + " done=" + done
                + " changed=" + changed
                + " unchanged=" + unchanged
                + " cancel=" + cancel
                + " timeout=" + timeout
                + " low_load_skip=" + lowLoadSkip
                + " last=" + lastEvent;
    }
}
