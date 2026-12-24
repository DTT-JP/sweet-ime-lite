package io.github.sweetime;

import android.util.Log;
import android.view.Window;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.TreeMap;

/**
 * Controls the REAL Android system softkey bar on Sharp / NextFP AQUOSケータイ
 * feature-phone ROMs (AQUOSケータイ3 805SH/806SH, Android 8.1).
 *
 * <p>The AQUOSケータイ3 has a 3-slot OS bottom bar: Left (メール key F1),
 * Center (決定 key DPAD_CENTER), Right (インターネット key F2). Preinstalled
 * apps and S-Shoin fill it through
 * {@code com.nextfp.android.util.NfpSoftkeyGuide}.</p>
 *
 * <p>Reflection only: zero compile-time dependency on the proprietary Sharp
 * framework, and every call is guarded so an ordinary Android phone or
 * emulator can never crash.</p>
 */
final class SoftkeyBar {
    private static final String TAG = "SweetIME";

    private static final String[] CANDIDATES = {
            "com.nextfp.android.util.NfpSoftkeyGuide",
            "jp.co.sharp.android.util.SharpSoftkeyGuide",
            "com.sharp.android.util.SoftkeyGuide",
            "jp.kyocera.kcfp.util.KCfpSoftkeyGuide",
    };

    private final Object guide;
    private final Method setText;      // (int, CharSequence|String|int)
    private final Method setEnabled;   // (int, boolean)
    private final Method invalidate;   // ()
    private final int[] slots;         // [left, center, right]
    private final String diagnostic;
    private final boolean supported;

    private SoftkeyBar(Object guide, Method setText, Method setEnabled, Method invalidate,
                       int[] slots, String diagnostic) {
        this.guide = guide;
        this.setText = setText;
        this.setEnabled = setEnabled;
        this.invalidate = invalidate;
        this.slots = slots;
        this.diagnostic = diagnostic;
        this.supported = guide != null && setText != null;
    }

    private static SoftkeyBar unsupported(String diagnostic) {
        return new SoftkeyBar(null, null, null, null, new int[] {1, 2, 3}, diagnostic);
    }

    /** Attaches to the Window and probes the ROM's native softkey guide class. */
    static SoftkeyBar attach(Window window) {
        if (window == null) return unsupported("not found (window=null)");
        StringBuilder tried = new StringBuilder();
        for (String name : CANDIDATES) {
            try {
                Class<?> cls = Class.forName(name);
                Object guide = createGuide(cls, window);
                if (guide == null) {
                    tried.append(simple(name)).append("=null; ");
                    continue;
                }
                return build(cls, guide);
            } catch (Throwable t) {
                tried.append(simple(name)).append(':').append(t.getClass().getSimpleName()).append("; ");
            }
        }
        String msg = "not found (tried: " + trim(tried.toString(), 150) + ")";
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

    private static SoftkeyBar build(Class<?> cls, Object guide) {
        Method setTextCs = null;
        Method setTextStr = null;
        Method setTextInt = null;
        Method setEnabled = null;
        Method invalidate = null;
        Method show = null;
        Method hide = null;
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
            } else if (n.equals("hide") && p.length == 0) {
                hide = m;
            }
        }
        Method textMethod = setTextCs != null ? setTextCs : setTextStr;
        if (textMethod == null && setTextInt != null) textMethod = setTextInt;

        Map<String, Integer> consts = new TreeMap<>();
        try {
            for (Field f : cls.getFields()) {
                if (!Modifier.isStatic(f.getModifiers()) || f.getType() != int.class) continue;
                String un = f.getName().toUpperCase(java.util.Locale.ROOT);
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
        int[] slots = resolveSlots(consts, base);

        StringBuilder diag = new StringBuilder();
        diag.append(simple(cls.getName())).append(": ok; slots=")
                .append(slots[0]).append('/').append(slots[1]).append('/').append(slots[2]);
        diag.append("; setText=").append(setTextCs != null ? "CharSequence"
                : setTextStr != null ? "String" : setTextInt != null ? "resId" : "no");
        diag.append("; setEnabled=").append(setEnabled != null ? "yes" : "no");
        diag.append("; invalidate=").append(invalidate != null ? "yes" : "no");
        diag.append("; show=").append(show != null ? "yes" : "no");
        diag.append("; hide=").append(hide != null ? "yes" : "no");
        if (!consts.isEmpty()) {
            diag.append("; consts=");
            int k = 0;
            for (Map.Entry<String, Integer> e : consts.entrySet()) {
                if (k++ > 0) diag.append(',');
                diag.append(e.getKey()).append('=').append(e.getValue());
                if (diag.length() > 185) break;
            }
        }
        String d = trim(diag.toString(), 220);
        Log.i(TAG, "SoftkeyBar: " + d);
        return new SoftkeyBar(guide, textMethod, setEnabled, invalidate, slots, d);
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
                String n = e.getKey().toUpperCase(java.util.Locale.ROOT);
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

    /** Short human-readable diagnostic string for Settings. */
    String diagnostic() {
        return diagnostic;
    }

    /**
     * Sets the three OS softkey labels: Left (F1 メール), Center (決定),
     * Right (F2 インターネット). Null or empty disables that slot.
     */
    boolean setKeys(CharSequence left, CharSequence center, CharSequence right) {
        if (!supported) return false;
        boolean okLeft = applySlot(0, left);
        boolean okCenter = applySlot(1, center);
        boolean okRight = applySlot(2, right);
        if (invalidate != null) {
            try {
                invalidate.invoke(guide);
            } catch (Throwable t) {
                Log.w(TAG, "SoftkeyBar invalidate failed: " + t);
            }
        }
        return okLeft && okCenter && okRight;
    }

    void clear() {
        setKeys("", "", "");
    }

    private boolean applySlot(int which, CharSequence text) {
        int idx = slots[which];
        boolean enabled = text != null && text.length() > 0;
        try {
            if (setText.getParameterTypes()[1] == int.class) {
                if (enabled) return false; // resource-id overload only: cannot pass raw text
            } else if (enabled) {
                setText.invoke(guide, idx, text);
            } else {
                // null is explicitly allowed by NfpSoftkeyGuide#setText; "" is also safe.
                setText.invoke(guide, idx, "");
            }
            if (setEnabled != null) {
                try {
                    setEnabled.invoke(guide, idx, enabled);
                } catch (InvocationTargetException ignored) {
                    // Some ROMs throw for unsupported slots; the label alone still works.
                }
            }
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "SoftkeyBar set slot " + idx + " failed: " + t);
            return false;
        }
    }
}
