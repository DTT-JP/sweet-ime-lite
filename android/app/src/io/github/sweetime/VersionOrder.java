package io.github.sweetime;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ordering and channel rules for SweetIME Lite version strings.
 *
 * <p>Format (docs/VERSIONING.md): {@code [v]<LiteMajor>.<LiteMinor>.<LitePatch>[-<pre>][-sw<Upstream>][+<build>]}
 * — for example {@code 3.0.3-sw2.4.0}. The {@code -sw<Upstream>} suffix says which upstream
 * Sweet IME the Lite line tracks; it is <b>build metadata, not a pre-release tag</b>.
 * Treating it as a pre-release (the old behaviour) made every stable release look like a
 * beta channel build and broke comparisons against bare versions.</p>
 *
 * <p>Pure Java (no Android imports) so the rules run on a host JVM:
 * {@code tools/version_order_test.sh}.</p>
 */
final class VersionOrder {
    static final int CHANNEL_STABLE = 0;
    static final int CHANNEL_BETA = 1;
    static final int CHANNEL_ALPHA = 2;

    /** {@code -sw<Upstream>} at the very end of the (already 'v'-less, '+'less) version. */
    private static final Pattern UPSTREAM =
            Pattern.compile("-sw(\\d+(?:\\.\\d+)*)$");

    private VersionOrder() {}

    /** Without the leading `v` and the build metadata after `+`. */
    static String strip(String v) {
        if (v == null) return "";
        v = v.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        return v.split("\\+", 2)[0];
    }

    /** Upstream numbers of the `-sw` suffix ("2.4.0"), or null when there is none. */
    static String upstream(String v) {
        Matcher m = UPSTREAM.matcher(strip(v));
        return m.find() ? m.group(1) : null;
    }

    /** The Lite part without the `-sw` suffix (e.g. "3.0.3", "3.0.3-beta.1", "dev-abc12345"). */
    static String litePart(String v) {
        return UPSTREAM.matcher(strip(v)).replaceFirst("");
    }

    /** Pre-release identifiers of the Lite part ("beta.1" of 3.0.3-beta.1), or "" for a release. */
    static String preRelease(String v) {
        String[] p = litePart(v).split("-", 2);
        return p.length == 1 ? "" : p[1];
    }

    /** True for the `dev-<short sha>` pre-release builds of the dev branch. */
    static boolean isDevBuild(String v) {
        return strip(v).toLowerCase(Locale.ROOT).startsWith("dev-");
    }

    /** `1.2.3` numeric core of the Lite part; a pre-release suffix is ignored. */
    static long[] parseCore(String v) {
        String core = litePart(v).split("-", 2)[0];
        String[] parts = core.split("\\.");
        long[] out = new long[Math.max(parts.length, 3)];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Long.parseLong(parts[i]);
            } catch (NumberFormatException e) {
                out[i] = 0;
            }
        }
        return out;
    }

    /**
     * Semantic Versioning precedence on the Lite version (release &gt; its pre-releases:
     * 1.0.0-alpha.1 &lt; 1.0.0-beta &lt; 1.0.0), then the -sw&lt;Upstream&gt; suffix numerically
     * when the Lite versions are equal (3.0.2-sw2.4.1 &gt; 3.0.2-sw2.4.0).
     */
    static int compare(String a, String b) {
        long[] x = parseCore(a);
        long[] y = parseCore(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            long m = i < x.length ? x[i] : 0;
            long n = i < y.length ? y[i] : 0;
            if (m != n) return Long.compare(m, n);
        }
        String pa = preRelease(a);
        String pb = preRelease(b);
        if (pa.isEmpty() != pb.isEmpty()) return pa.isEmpty() ? 1 : -1;
        if (!pa.isEmpty()) {
            String[] ia = pa.split("\\.");
            String[] ib = pb.split("\\.");
            for (int i = 0; i < Math.min(ia.length, ib.length); i++) {
                Long m = number(ia[i]);
                Long n = number(ib[i]);
                int order;
                if (m != null && n != null) order = Long.compare(m, n);
                else if (m != null) order = -1;
                else if (n != null) order = 1;
                else order = ia[i].compareTo(ib[i]);
                if (order != 0) return order;
            }
            int len = Integer.compare(ia.length, ib.length);
            if (len != 0) return len;
        }
        String ua = upstream(a);
        String ub = upstream(b);
        if (ua != null && ub != null) {
            String[] xa = ua.split("\\.");
            String[] xb = ub.split("\\.");
            for (int i = 0; i < Math.max(xa.length, xb.length); i++) {
                long m = i < xa.length ? numberOrZero(xa[i]) : 0;
                long n = i < xb.length ? numberOrZero(xb[i]) : 0;
                if (m != n) return Long.compare(m, n);
            }
        } else if (ua != null || ub != null) {
            // A Lite release that carries an upstream marker is newer than a bare legacy one.
            return ua != null ? 1 : -1;
        }
        return 0;
    }

    private static Long number(String s) {
        if (s.isEmpty() || !s.chars().allMatch(Character::isDigit)) return null;
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long numberOrZero(String s) {
        Long n = number(s);
        return n == null ? 0 : n;
    }

    /**
     * Channel of a release: {@code 3.0.3-sw2.4.0} is STABLE (the -sw suffix is metadata),
     * {@code 3.0.3-alpha.1-sw2.4.0} ALPHA, other pre-releases (beta / rc / dev-…) BETA.
     */
    static int channelOf(String version) {
        String pre = preRelease(version);
        if (pre.isEmpty()) return CHANNEL_STABLE;
        return pre.startsWith("alpha") ? CHANNEL_ALPHA : CHANNEL_BETA;
    }

    static boolean isPrerelease(String v) {
        return !preRelease(v).isEmpty();
    }

    static boolean isNewer(String latest, String current) {
        return compare(latest, current) > 0;
    }
}
