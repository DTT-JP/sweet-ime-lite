package io.github.sweetime;

/**
 * Host-JVM tests for VersionOrder (SweetIME Lite version ordering / channels).
 * Run with tools/version_order_test.sh (no Android runtime needed).
 */
public final class VersionOrderTest {
    private static int checks;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }

    private static void eq(Object a, Object b, String what) {
        check(a == null ? b == null : a.equals(b), what + " (got " + a + ", want " + b + ")");
    }

    private static void cmp(String a, String b, int sign, String what) {
        int got = Integer.signum(VersionOrder.compare(a, b));
        check(got == sign, what + " (compare(" + a + ", " + b + ") = " + VersionOrder.compare(a, b)
                + ", want sign " + sign + ")");
        check(Integer.signum(VersionOrder.compare(b, a)) == -sign || sign == 0,
                "compare must be antisymmetric: " + a + " vs " + b);
    }

    public static void main(String[] args) {
        // --- parsing ------------------------------------------------------
        eq(VersionOrder.strip("v3.0.3-sw2.4.0"), "3.0.3-sw2.4.0", "strip leading v");
        eq(VersionOrder.strip("3.0.3+build.7"), "3.0.3", "strip +metadata");
        eq(VersionOrder.upstream("3.0.3-sw2.4.0"), "2.4.0", "upstream suffix");
        eq(VersionOrder.upstream("3.0.2"), null, "no upstream suffix");
        eq(VersionOrder.upstream("dev-71360d1b"), null, "dev build has no upstream suffix");
        eq(VersionOrder.litePart("3.0.3-sw2.4.0"), "3.0.3", "lite part hides -sw metadata");
        eq(VersionOrder.litePart("3.0.3-beta.2-sw2.4.0"), "3.0.3-beta.2", "lite part keeps pre-release");
        eq(VersionOrder.preRelease("3.0.3-sw2.4.0"), "", "-sw is NOT a pre-release");
        eq(VersionOrder.preRelease("3.0.3-beta.2-sw2.4.0"), "beta.2", "beta pre-release");
        check(VersionOrder.isDevBuild("dev-71360d1b"), "dev-<sha> is a dev build");
        check(!VersionOrder.isDevBuild("3.0.3-sw2.4.0"), "release is not a dev build");

        // --- #7 regression: 3.0.2 could not see 3.0.3 as newer --------------
        cmp("3.0.3-sw2.4.0", "3.0.2-sw2.4.0", 1, "v3.0.3-sw2.4.0 is newer than v3.0.2-sw2.4.0");
        cmp("v3.0.3-sw2.4.0", "v3.0.2-sw2.4.0", 1, "leading v does not matter");
        cmp("3.0.2-sw2.4.0", "3.0.2-sw2.4.0", 0, "same version is equal");
        check(VersionOrder.isNewer("3.0.3-sw2.4.0", "3.0.2-sw2.4.0"), "isNewer(3.0.3, 3.0.2)");
        check(!VersionOrder.isNewer("3.0.2-sw2.4.0", "3.0.2-sw2.4.0"), "3.0.2 is not newer than itself");
        check(!VersionOrder.isNewer("3.0.2-sw2.4.0", "3.0.3-sw2.4.0"), "older is not newer");
        cmp("3.0.10-sw2.4.0", "3.0.9-sw2.4.0", 1, "numeric patch order (10 > 9)");

        // --- pre-release precedence (SemVer) --------------------------------
        cmp("1.0.0-beta.2", "1.0.0-beta.10", -1, "beta.2 < beta.10");
        cmp("1.0.0", "1.0.0-beta.10", 1, "release > its pre-release");
        cmp("3.0.3-alpha.1-sw2.4.0", "3.0.3-beta.1-sw2.4.0", -1, "alpha < beta");
        cmp("3.0.3-beta.1-sw2.4.0", "3.0.3-sw2.4.0", -1, "beta < stable (with -sw metadata)");
        cmp("3.0.3-sw2.4.0", "3.0.2", 1, "3.0.3 > 3.0.2");

        // --- upstream suffix as metadata ------------------------------------
        cmp("3.0.2-sw2.4.1", "3.0.2-sw2.4.0", 1, "same Lite, newer upstream suffix");
        cmp("3.0.2-sw2.10.0", "3.0.2-sw2.9.0", 1, "upstream suffix compares numerically");
        cmp("3.0.2-sw2.4.0", "3.0.2", 1, "Lite release with upstream marker > bare legacy");
        cmp("3.0.2+meta", "3.0.2", 0, "+build metadata is ignored");

        // --- legacy -aquos3 tags and dev builds ------------------------------
        cmp("2.4.1-aquos3", "2.4.0-aquos3", 1, "legacy tags still order");
        cmp("3.0.0-sw2.4.0", "3.0.0-aquos3", 1, "stable sw release > legacy aquos3 pre-release");
        cmp("3.0.3-sw2.4.0", "dev-71360d1b", 1, "release > dev build");
        cmp("dev-71360d1b", "dev-71360d1b", 0, "same dev build is equal");
        check(VersionOrder.channelOf("dev-71360d1b") == VersionOrder.channelOf("dev-eaa1ef82"),
                "every dev build is on the same (BETA) channel");

        // --- channels: -sw is metadata, so stable releases are STABLE --------
        eq(VersionOrder.channelOf("3.0.3-sw2.4.0"), VersionOrder.CHANNEL_STABLE,
                "stable sw release is the STABLE channel");
        eq(VersionOrder.channelOf("v3.0.2-sw2.4.0"), VersionOrder.CHANNEL_STABLE, "stable with v");
        eq(VersionOrder.channelOf("3.0.3-alpha.1-sw2.4.0"), VersionOrder.CHANNEL_ALPHA, "alpha");
        eq(VersionOrder.channelOf("3.0.3-beta.2-sw2.4.0"), VersionOrder.CHANNEL_BETA, "beta");
        eq(VersionOrder.channelOf("dev-71360d1b"), VersionOrder.CHANNEL_BETA, "dev pre-release");
        eq(VersionOrder.channelOf("2.4.1-aquos3"), VersionOrder.CHANNEL_BETA, "legacy aquos3 pre-release");
        check(!VersionOrder.isPrerelease("3.0.3-sw2.4.0"), "-sw release is not a pre-release");
        check(VersionOrder.isPrerelease("3.0.3-beta.1-sw2.4.0"), "beta is a pre-release");
        check(VersionOrder.isPrerelease("dev-71360d1b"), "dev build is a pre-release");

        System.out.println("VersionOrderTest OK: " + checks + " checks");
    }
}
