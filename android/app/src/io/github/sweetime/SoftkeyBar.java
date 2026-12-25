package io.github.sweetime;

import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;
import android.view.Window;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Controls the REAL Android system softkey bar on Sharp / NextFP AQUOSケータイ
 * feature-phone ROMs (SHARP SG805SH/NP805SH "Jorge", AQUOSケータイ3, Android 8.1).
 *
 * <p>The SG805SH/NP805SH has a 3-slot OS bottom bar drawn by SystemUI
 * (NavigationBar): Left = SK1 (メール key F1), Center = CSK (決定 key
 * DPAD_CENTER), Right = SK2 (インターネット key F2). Preinstalled apps and
 * S-Shoin fill it through {@code com.nextfp.android.util.NfpSoftkeyGuide}.</p>
 *
 * <p><b>Verified on real SG805SH hardware (2026-12-25):</b></p>
 * <ul>
 *   <li>The framework jar ({@code /system/framework/com.nextfp.android.util.jar})
 *       contains {@code classes.dex} only, no {@code .class} files, so javac
 *       cannot compile against it: everything goes through reflection.</li>
 *   <li>Index constants live on {@code NfpSoftkeyGuide} itself:
 *       {@code INDEX_CSK = 0} (Center), {@code INDEX_SK1 = 1} (Left),
 *       {@code INDEX_SK2 = 2} (Right), {@code INDEX_SK3 = 3},
 *       {@code INDEX_SK4 = 4}, {@code FLAG_KEEP_STATE = 1}. The separate
 *       constants class is {@code com.nextfp.android.app.NfpConstants}
 *       (NOT {@code com.nextfp.android.util.NfpConstants}).</li>
 *   <li>3-button bar detection:
 *       {@code PackageManager.hasSystemFeature("com.nextfp.android.util.nfpsoftkeyguide.3button")}.</li>
 *   <li>Native round 決定 button: setting the CSK text to
 *       {@link #AUTO_SELECT} ({@code "@SK_AUTO_SELECT"}) makes SystemUI draw
 *       its native round selector icon.</li>
 *   <li>CRITICAL: NEVER pass {@code ""} or {@code null} to CSK. Verified:
 *       {@code ""} makes the whole bar transparent and {@code null} leaves a
 *       black blank in the center. When the center should be the native round
 *       button, always pass {@link #AUTO_SELECT}.</li>
 *   <li>Changes become visible after {@code show()} / {@code invalidate()};
 *       translucent mode needs {@code translucent(true)} BEFORE {@code setText}
 *       and {@code show()}/{@code invalidate()} last. This app always stays
 *       opaque ({@code translucent(false)} first).</li>
 *   <li>{@code State.unsetOperation(CSK)} does not restore the bar rendering
 *       by itself: always explicitly set {@link #AUTO_SELECT} again.</li>
 * </ul>
 *
 * <p>Reflection only: zero compile-time dependency on the proprietary Sharp
 * framework, and every call is guarded so an ordinary Android phone or
 * emulator can never crash.</p>
 */
final class SoftkeyBar {
    private static final String TAG = "SweetIME";

    /** Verified NfpSoftkeyGuide index constants (SG805SH/NP805SH, Android 8.1). */
    static final int INDEX_CSK = 0; // Center (決定)
    static final int INDEX_SK1 = 1; // Left (メール / F1)
    static final int INDEX_SK2 = 2; // Right (インターネット / F2)
    static final int INDEX_SK3 = 3;
    static final int INDEX_SK4 = 4;
    static final int FLAG_KEEP_STATE = 1;

    /**
     * Native round 決定 (center) token. SystemUI draws its round selector icon
     * when CSK text is exactly this string. NEVER pass "" or null to CSK.
     */
    static final String AUTO_SELECT = "@SK_AUTO_SELECT";

    /** System feature true on the 3-button NFP softkey bar (SG805SH/NP805SH). */
    static final String FEATURE_3BUTTON = "com.nextfp.android.util.nfpsoftkeyguide.3button";

    /** NextFP library name for {@code <uses-library android:name="...">}. */
    static final String NEXTFP_LIBRARY = "com.nextfp.android.util";
    /** The NextFP constants class (verified: in .app, NOT in .util). */
    static final String NEXTFP_CONSTANTS = "com.nextfp.android.app.NfpConstants";
    /** The public reflection wrapper. */
    static final String NEXTFP_GUIDE = "com.nextfp.android.util.NfpSoftkeyGuide";

    static final String MODE_NATIVE = "native-csk";
    static final String MODE_TEXT = "text-csk";

    private static final String[] CANDIDATES = {
            NEXTFP_GUIDE,
            "jp.co.sharp.android.util.SharpSoftkeyGuide",
            "com.sharp.android.util.SoftkeyGuide",
            "jp.kyocera.kcfp.util.KCfpSoftkeyGuide",
    };

    private final Object guide;
    private final Method setText;      // (int, CharSequence|String|int)
    private final Method setEnabled;   // (int, boolean)
    private final Method invalidate;   // ()
    private final Method show;         // ()
    private final Method translucent;  // (boolean)
    private final int[] slots;         // [left, center, right] = [SK1, CSK, SK2] on NextFP
    private final boolean nextfp;
    private final String baseDiagnostic;
    private final boolean supported;
    // Last (label, enabled) accepted by the ROM per slot [left, center, right].
    // A null label means the slot has not been applied yet. Unchanged slots skip
    // the setText/setEnabled reflection IPC calls in applySlot().
    private final String[] shownLabel = new String[3];
    private final boolean[] shownEnabled = new boolean[3];
    private String mode = "unset";
    private String lastError = "";

    private SoftkeyBar(Object guide, Method setText, Method setEnabled, Method invalidate,
                       Method show, Method translucent, int[] slots, boolean nextfp,
                       String diagnostic) {
        this.guide = guide;
        this.setText = setText;
        this.setEnabled = setEnabled;
        this.invalidate = invalidate;
        this.show = show;
        this.translucent = translucent;
        this.slots = slots;
        this.nextfp = nextfp;
        this.baseDiagnostic = diagnostic;
        this.supported = guide != null && setText != null;
    }

    private static SoftkeyBar unsupported(String diagnostic) {
        return new SoftkeyBar(null, null, null, null, null, null,
                new int[] {INDEX_SK1, INDEX_CSK, INDEX_SK2}, true, diagnostic);
    }

    private static boolean hasThreeButtonFeature(Window window) {
        try {
            Context ctx = window.getContext();
            if (ctx == null) return false;
            PackageManager pm = ctx.getPackageManager();
            return pm != null && pm.hasSystemFeature(FEATURE_3BUTTON);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Attaches to the Window and probes the ROM's native softkey guide class. */
    static SoftkeyBar attach(Window window) {
        if (window == null) return unsupported("not found (window=null; 3button=no)");
        boolean threeButton = hasThreeButtonFeature(window);
        StringBuilder tried = new StringBuilder();
        for (String name : CANDIDATES) {
            try {
                Class<?> cls = Class.forName(name);
                Object guide = createGuide(cls, window);
                if (guide == null) {
                    tried.append(simple(name)).append("=null; ");
                    continue;
                }
                return build(cls, guide, threeButton);
            } catch (Throwable t) {
                tried.append(simple(name)).append(':').append(t.getClass().getSimpleName()).append("; ");
            }
        }
        String msg = "not found (3button=" + (threeButton ? "yes" : "no")
                + "; tried: " + trim(tried.toString(), 150) + ")";
        Log.i(TAG, "SoftkeyBar: " + msg);
        return unsupported(msg);
    }

    private static String simple(String cn) {
        int dot = cn.lastIndexOf('.');
        return dot >= 0 ? cn.substring(dot + 1) : cn;
    }

    private static String trim(String s, int max) {
        if (s == null) return "";
        s = s.trim();
        if (s.endsWith(";")) s = s.substring(0, s.length() - 1).trim();
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static Object createGuide(Class<?> cls, Window window) throws Exception {
        String[] factoryNames = {"getSoftkeyGuide", "getSoftKeyGuide", "getInstance", "createFor"};
        for (String fn : factoryNames) {
            for (Method m : cls.getMethods()) {
                if (!m.getName().equals(fn) || !Modifier.isStatic(m.getModifiers())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 1 && Window.class.isAssignableFrom(p[0])) {
                    Object r = m.invoke(null, window);
                    if (r != null) return r;
                } else if (p.length == 0) {
                    Object r = m.invoke(null);
                    if (r != null) return r;
                }
            }
        }
        for (Constructor<?> c : cls.getConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 1 && Window.class.isAssignableFrom(p[0])) {
                return c.newInstance(window);
            }
        }
        return null;
    }

    /** Reads a verified int constant from the guide class, with its verified fallback. */
    private static int staticInt(Class<?> cls, String name, int fallback) {
        try {
            Field f = cls.getField(name);
            if (Modifier.isStatic(f.getModifiers()) && f.getType() == int.class) {
                return f.getInt(null);
            }
        } catch (Throwable ignored) {
            // Constant missing or hidden: use the value verified on SG805SH.
        }
        return fallback;
    }

    private static SoftkeyBar build(Class<?> cls, Object guide, boolean threeButton) {
        Method setTextCs = null;
        Method setTextStr = null;
        Method setTextInt = null;
        Method setEnabled = null;
        Method invalidate = null;
        Method show = null;
        Method translucent = null;
        for (Method m : cls.getMethods()) {
            String n = m.getName();
            Class<?>[] p = m.getParameterTypes();
            if (n.equals("setText") && p.length == 2 && p[0] == int.class) {
                if (p[1] == CharSequence.class) setTextCs = m;
                else if (p[1] == String.class) setTextStr = m;
                else if (p[1] == int.class) setTextInt = m;
            } else if (n.equals("setEnabled") && p.length == 2
                    && p[0] == int.class && p[1] == boolean.class) {
                setEnabled = m;
            } else if (n.equals("invalidate") && p.length == 0) {
                invalidate = m;
            } else if (n.equals("show") && p.length == 0) {
                show = m;
            } else if (n.equals("translucent") && p.length == 1 && p[0] == boolean.class) {
                translucent = m;
            }
        }
        Method textMethod = setTextCs != null ? setTextCs : setTextStr;
        if (textMethod == null && setTextInt != null) textMethod = setTextInt;

        boolean nextfp = NEXTFP_GUIDE.equals(cls.getName());
        int[] slots;
        StringBuilder diag = new StringBuilder();
        if (nextfp) {
            // Verified SG805SH layout: Left = SK1(1), Center = CSK(0), Right = SK2(2).
            int csk = staticInt(cls, "INDEX_CSK", INDEX_CSK);
            int sk1 = staticInt(cls, "INDEX_SK1", INDEX_SK1);
            int sk2 = staticInt(cls, "INDEX_SK2", INDEX_SK2);
            if (csk == sk1 || csk == sk2 || sk1 == sk2) {
                csk = INDEX_CSK;
                sk1 = INDEX_SK1;
                sk2 = INDEX_SK2;
            }
            slots = new int[] {sk1, csk, sk2};
            diag.append("NfpSoftkeyGuide: ok; 3button=").append(threeButton ? "yes" : "no")
                    .append("; slots=L").append(sk1).append("/C").append(csk).append("/R").append(sk2);
        } else {
            // Legacy Sharp / Kyocera fallbacks: discover the slot constants.
            Map<String, Integer> consts = new TreeMap<>();
            try {
                for (Field f : cls.getFields()) {
                    if (!Modifier.isStatic(f.getModifiers()) || f.getType() != int.class) continue;
                    String un = f.getName().toUpperCase(Locale.ROOT);
                    if (!containsAny(un, "LEFT", "RIGHT", "CENTER", "CENTRE", "MID", "TOP", "BOTTOM",
                            "KEY_", "POS", "SLOT", "SOFT")) continue;
                    try {
                        int val = f.getInt(null);
                        if (val >= 0 && val <= 8) consts.put(f.getName(), val);
                    } catch (Throwable ignored) {
                        // unreadable constant: skip
                    }
                }
            } catch (Throwable ignored) {
                // ignore
            }
            int base = cls.getName().contains("kyocera") ? 0 : 1;
            slots = resolveSlots(consts, base);
            diag.append(simple(cls.getName())).append(": ok; 3button=")
                    .append(threeButton ? "yes" : "no")
                    .append("; slots=").append(slots[0]).append('/').append(slots[1]).append('/').append(slots[2]);
            if (!consts.isEmpty()) {
                diag.append("; consts=");
                int k = 0;
                for (Map.Entry<String, Integer> e : consts.entrySet()) {
                    if (k++ > 0) diag.append(',');
                    diag.append(e.getKey()).append('=').append(e.getValue());
                    if (diag.length() > 170) break;
                }
            }
        }
        diag.append("; setText=").append(setTextCs != null ? "CharSequence"
                : setTextStr != null ? "String" : setTextInt != null ? "resId" : "no");
        diag.append("; setEnabled=").append(setEnabled != null ? "yes" : "no");
        diag.append("; show=").append(show != null ? "yes" : "no");
        diag.append("; invalidate=").append(invalidate != null ? "yes" : "no");
        diag.append("; translucent=").append(translucent != null ? "yes" : "no");
        String d = trim(diag.toString(), 220);
        Log.i(TAG, "SoftkeyBar: " + d);
        return new SoftkeyBar(guide, textMethod, setEnabled, invalidate, show, translucent,
                slots, nextfp, d);
    }

    private static boolean containsAny(String s, String... needles) {
        for (String n : needles) if (s.contains(n)) return true;
        return false;
    }

    private static int[] resolveSlots(Map<String, Integer> consts, int base) {
        Integer left = findConst(consts, "LEFT", "TOP_LEFT", "TOPLEFT", "UPPER_LEFT", "LEFT_SOFT");
        Integer center = findConst(consts, "CENTER", "CENTRE", "MID", "MIDDLE");
        Integer right = findConst(consts, "RIGHT", "TOP_RIGHT", "TOPRIGHT", "UPPER_RIGHT", "RIGHT_SOFT");
        if (left != null && center != null && right != null
                && !left.equals(center) && !center.equals(right) && !left.equals(right)) {
            return new int[] {left, center, right};
        }
        return new int[] {base, base + 1, base + 2};
    }

    private static Integer findConst(Map<String, Integer> consts, String... names) {
        for (String want : names) {
            for (Map.Entry<String, Integer> e : consts.entrySet()) {
                String n = e.getKey().toUpperCase(Locale.ROOT);
                if (n.equals(want) || n.endsWith("_" + want) || n.startsWith(want + "_")) {
                    return e.getValue();
                }
            }
        }
        return null;
    }

    /** True when the ROM exposes a usable native softkey guide on this Window. */
    boolean isNativeSupported() {
        return supported;
    }

    /** Short human-readable diagnostic string for Settings (includes current mode). */
    String diagnostic() {
        return baseDiagnostic + "; mode=" + mode
                + (lastError.isEmpty() ? "" : "; err=" + lastError);
    }

    /** Current center-button mode: {@link #MODE_NATIVE}, {@link #MODE_TEXT} or "unset". */
    String mode() {
        return mode;
    }

    /**
     * Sets the three OS softkey labels for non-D-pad states (typing / composing):
     * Left (SK1, メール), Center (CSK, 決定 as text), Right (SK2, インターネット).
     *
     * <p>Safety: the Center label is NEVER sent blank. If a null/empty center is
     * passed, the native {@link #AUTO_SELECT} token is used instead so the bar
     * can never become transparent (verified SG805SH failure mode).</p>
     */
    boolean setButtons(CharSequence left, CharSequence center, CharSequence right,
                       boolean leftEnabled, boolean centerEnabled, boolean rightEnabled) {
        String c = center == null ? "" : center.toString();
        if (c.length() == 0) {
            return apply(left, AUTO_SELECT, right, leftEnabled, true, rightEnabled, MODE_NATIVE);
        }
        return apply(left, c, right, leftEnabled, centerEnabled, rightEnabled, MODE_TEXT);
    }

    /**
     * Sets Left/Right labels and the NATIVE round 決定 button in the center
     * (CSK = {@link #AUTO_SELECT}) for D-pad selection-navigation states:
     * Settings menus, candidate grid, emoji grid, character-type / quick menu,
     * clipboard list.
     */
    boolean setButtonsNativeCenter(CharSequence left, CharSequence right,
                                   boolean leftEnabled, boolean rightEnabled) {
        return apply(left, AUTO_SELECT, right, leftEnabled, true, rightEnabled, MODE_NATIVE);
    }

    private boolean apply(CharSequence left, String centerText, CharSequence right,
                          boolean leftEnabled, boolean centerEnabled, boolean rightEnabled,
                          String wantedMode) {
        String m = wantedMode;
        String c = centerText;
        boolean ce = centerEnabled;
        if (MODE_NATIVE.equals(m) && !nextfp) {
            // @SK_AUTO_SELECT is NextFP-specific: other ROMs get a text 決定.
            m = MODE_TEXT;
            c = "決定";
            ce = true;
        }
        mode = m;
        if (!supported) return false;
        // Verified order: opaque first, then setText for all slots, then show()/invalidate().
        if (translucent != null) invokeQuiet(translucent, false);
        boolean ok = applySlot(0, left, leftEnabled);
        ok &= applySlot(1, c, ce);
        ok &= applySlot(2, right, rightEnabled);
        if (show != null) invokeQuiet(show);
        if (invalidate != null) invokeQuiet(invalidate);
        return ok;
    }

    private void invokeQuiet(Method m, Object... args) {
        try {
            m.invoke(guide, args);
        } catch (Throwable t) {
            Log.w(TAG, "SoftkeyBar " + m.getName() + " failed: " + t);
        }
    }

    private boolean applySlot(int which, CharSequence text, boolean enabled) {
        int idx = slots[which];
        CharSequence label = text;
        boolean on = enabled;
        if (which == 1) {
            // CSK: NEVER pass "" or null ("" = transparent bar, null = black blank).
            if (label == null || label.length() == 0) label = AUTO_SELECT;
        } else if (label == null || label.length() == 0) {
            // Unused side slot: keep a harmless non-empty token and disable it.
            label = " ";
            on = false;
        }
        String s = label.toString();
        try {
            if (setText.getParameterTypes()[1] == int.class) {
                return false; // resource-id overload only: cannot pass raw text
            }
            if (s.equals(shownLabel[which]) && shownEnabled[which] == on) {
                return true; // same label and enabled state already shown by the ROM
            }
            setText.invoke(guide, idx, label);
            if (setEnabled != null) {
                try {
                    setEnabled.invoke(guide, idx, on);
                } catch (InvocationTargetException ignored) {
                    // Some ROMs throw for unsupported slots; the label alone still works.
                }
            }
            shownLabel[which] = s;
            shownEnabled[which] = on;
            return true;
        } catch (Throwable t) {
            lastError = String.valueOf(t.getClass().getSimpleName());
            Log.w(TAG, "SoftkeyBar set slot " + idx + " failed: " + t);
            return false;
        }
    }
}
