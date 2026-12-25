package io.github.sweetime;

import java.lang.reflect.Field;

/** Host-JVM tests for Native.Aquos.parse and Native.State.parse (no Android needed). */
public final class ParserTest {
    static int checks = 0;

    static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            throw new AssertionError(what + ": got <" + got + "> want <" + want + ">");
        }
    }

    static void ok(boolean cond, String what) {
        checks++;
        if (!cond) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        // ---- Aquos.parse ----
        Native.Aquos a = Native.Aquos.parse(null);
        eq(a.action, "pass", "null action");
        eq(a.text, "", "null text");
        eq(a.consumed, false, "null consumed");
        eq(a.menu, -1, "null menu");
        eq(a.shift, false, "null shift");

        // Snapshot exactly as aquos.rs Outcome::snapshot writes it.
        a = Native.Aquos.parse("append\u001fぱ\u001f\u001fぱ\u001fkanji\u001fketa\u001f1\u001f-1\u001f0");
        eq(a.action, "append", "action");
        eq(a.text, "ぱ", "text");
        eq(a.finalize, "", "finalize");
        eq(a.pending, "ぱ", "pending");
        eq(a.mode, 0, "mode kanji");
        eq(a.layout, 0, "layout keta");
        eq(a.consumed, true, "consumed");
        eq(a.menu, -1, "menu");
        eq(a.shift, false, "shift");

        // Menu open + Shift armed, all modes/layouts map.
        a = Native.Aquos.parse("menu\u001fあ漢\u001f\u001f\u001ffull_alpha_upper\u001fpager\u001f1\u001f10\u001f1");
        eq(a.action, "menu", "action2");
        eq(a.mode, 10, "mode full_alpha_upper");
        eq(a.layout, 1, "layout pager");
        eq(a.menu, 10, "menu 10");
        eq(a.shift, true, "shift 1");
        String[] modes = {"kanji", "hiragana", "katakana", "half_katakana", "alpha", "full_alpha",
                "digit", "full_digit", "symbol", "alpha_upper", "full_alpha_upper", "unknown"};
        int[] wantModes = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 0};
        for (int i = 0; i < modes.length; i++) {
            String lay = i == 0 ? "off" : "keta";
            Native.Aquos m = Native.Aquos.parse("menu\u001fx\u001f\u001f\u001f" + modes[i]
                    + "\u001f" + lay + "\u001f0\u001f0\u001f0");
            eq(m.mode, wantModes[i], "mode " + modes[i]);
            eq(m.layout, i == 0 ? 2 : 0, "layout " + lay);
        }

        // Emoji / half-width combining marks survive the parser unchanged.
        a = Native.Aquos.parse("replace\u001fﾊ\uFF9F\u001f\u001fﾊ\uFF9F\u001fhiragana\u001fketa\u001f1\u001f-1\u001f0");
        eq(a.text, "ﾊ\uFF9F", "half-width voiced");
        eq(a.pending, "ﾊ\uFF9F", "half-width pending");
        a = Native.Aquos.parse("append\u001f😀\u001f\u001f😀\u001fkanji\u001fketa\u001f1\u001f-1\u001f0");
        eq(a.text, "😀", "emoji surrogate pair preserved");
        ok(a.text.codePointCount(0, a.text.length()) == 1, "one code point");

        // Malformed / defensive.
        eq(Native.Aquos.parse("short\u001fonly").action, "pass", "short fields -> default");
        a = Native.Aquos.parse("noop\u001f\u001f\u001f\u001fkanji\u001fketa\u001f0\u001fnotanumber\u001f0");
        eq(a.menu, -1, "non numeric menu -> -1");
        eq(a.consumed, false, "consumed 0");
        a = Native.Aquos.parse("noop\u001f\u001f\u001f\u001fkanji\u001fketa\u001f0\u001f");
        eq(a.menu, -1, "empty menu -> -1");
        // Old 8-field snapshot without shift.
        a = Native.Aquos.parse("pass\u001f\u001f\u001f\u001fkanji\u001fketa\u001f0\u001f3");
        eq(a.menu, 3, "8-field menu");
        eq(a.shift, false, "8-field shift defaults off");

        // ---- State.parse ----
        Native.State st = Native.State.parse(null);
        eq(st.commit, "", "state null commit");
        eq(st.preedit, "", "state null preedit");
        eq(st.caret, 0, "state null caret");
        eq(st.spans.length, 0, "state null spans");
        eq(st.selected, -1, "state null selected");
        eq(st.candidates.length, 0, "state null candidates");
        eq(st.undoable, false, "state null undo");

        // Full snapshot: commit, preedit, caret, spans, kind, selected, candidates(\x1e), undoable.
        st = Native.State.parse("確定\u001fおはよう\u001f3\u001f0,2,0;2,4,2\u001f0\u001f1\u001fおはよう\u001eおはよー\u001e😀候補\u001f1");
        eq(st.commit, "確定", "commit");
        eq(st.preedit, "おはよう", "preedit");
        eq(st.caret, 3, "caret");
        eq(st.spans.length, 2, "spans length");
        eq(st.spans[1][0], 2, "span a");
        eq(st.spans[1][1], 4, "span b");
        eq(st.spans[1][2], 2, "span attr");
        eq(st.suggestions, false, "kind conversion");
        eq(st.selected, 1, "selected");
        eq(st.candidates.length, 3, "candidates length");
        eq(st.candidates[2], "😀候補", "emoji candidate preserved");
        eq(st.undoable, true, "undoable");

        // 7-field snapshot (no undo flag), empty spans, empty candidates.
        st = Native.State.parse("a\u001f\u001f0\u001f\u001f1\u001f-1\u001f\u001f");
        eq(st.commit, "a", "7f commit");
        eq(st.preedit, "", "7f preedit");
        eq(st.spans.length, 0, "7f spans");
        eq(st.suggestions, true, "7f suggestions");
        eq(st.selected, -1, "7f selected");
        eq(st.candidates.length, 0, "7f candidates");
        eq(st.undoable, false, "7f undoable default false");

        // Trailing empty candidate preserved with limit -1 (split keeps empties).
        st = Native.State.parse("c\u001fp\u001f0\u001f\u001f0\u001f0\u001fa\u001e\u001eb\u001f0");
        eq(st.candidates.length, 3, "empty middle candidate kept");
        eq(st.candidates[0], "a", "cand0");
        eq(st.candidates[1], "", "cand1");
        eq(st.candidates[2], "b", "cand2");

        // Malformed numeric fields must not throw (returns empty state).
        st = Native.State.parse("c\u001fp\u001fxyz\u001f\u001f0\u001f0\u001fa");
        eq(st.commit, "", "malformed caret -> default state");
        eq(st.preedit, "", "malformed caret preedit default");
        st = Native.State.parse("c\u001fp\u001f0\u001f0,x\u001f0\u001f0\u001fa");
        eq(st.commit, "", "malformed span -> default state");
        st = Native.State.parse("c\u001fp\u001f0\u001f\u001f0\u001f0"); // 6 fields
        eq(st.commit, "", "too short -> default state");

        // Reflecting classes loads fine without System.loadLibrary.
        ok(Field.class != null, "sanity");

        // ---- ZlDiagnostics: timing clamp, counters and summary ----
        ZlDiagnostics.reset();
        eq(ZlDiagnostics.clampEnterWaitMs(0), 900L, "enter wait default");
        eq(ZlDiagnostics.clampEnterWaitMs(-10), 900L, "enter wait negative -> default");
        eq(ZlDiagnostics.clampEnterWaitMs(200), 900L, "enter wait short latency -> base 900");
        eq(ZlDiagnostics.clampEnterWaitMs(700), 1050L, "enter wait 1.5x measured");
        eq(ZlDiagnostics.clampEnterWaitMs(1200), 1500L, "enter wait clamped to 1500");
        eq(ZlDiagnostics.clampEnterWaitMs(5000), 1500L, "enter wait clamped max");
        eq(ZlDiagnostics.LIVE_DELAY_MS, 250L, "live delay 250 ms");
        ok(ZlDiagnostics.recordDone(412, true), "first done logs");
        ok(ZlDiagnostics.recordDone(380, false), "second done logs");
        eq(ZlDiagnostics.lastMs(), 380L, "last_ms updated");
        ok(ZlDiagnostics.record("timeout"), "third event logs");
        ok(!ZlDiagnostics.record("cancel"), "fourth event does not spam the log");
        ZlDiagnostics.record("low_load_skip");
        String zs = ZlDiagnostics.summary();
        ok(zs.contains("last_ms=380"), "summary last_ms: " + zs);
        ok(zs.contains("done=2"), "summary done: " + zs);
        ok(zs.contains("changed=1"), "summary changed: " + zs);
        ok(zs.contains("unchanged=1"), "summary unchanged: " + zs);
        ok(zs.contains("cancel=1"), "summary cancel: " + zs);
        ok(zs.contains("timeout=1"), "summary timeout: " + zs);
        ok(zs.contains("low_load_skip=1"), "summary low_load_skip: " + zs);
        ok(zs.contains("last=low_load_skip"), "summary last: " + zs);
        ZlDiagnostics.reset();
        ok(ZlDiagnostics.summary().contains("last_ms=-") && ZlDiagnostics.summary().contains("last=未実行"),
                "reset summary: " + ZlDiagnostics.summary());

        System.out.println("ParserTest OK: " + checks + " checks passed");
    }
}
