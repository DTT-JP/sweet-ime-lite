package io.github.sweetime;

import android.view.KeyEvent;

/**
 * AQUOSケータイ3 (805SH / 806SH, Android 8.1) physical keycode table,
 * measured directly on the device (key investigation #1061):
 *
 * <pre>
 *  メール（左ソフト）        : F1  (131)  KEYCODE_F1
 *  インターネット（右ソフト）: F2  (132)  KEYCODE_F2
 *  文字（Shift）             : F3  (133)  KEYCODE_F3
 *  カメラ／テレビ            : F4  (134)  KEYCODE_F4   -> OS pass-through
 *  外画面点灯                : F9  (139)  KEYCODE_F9   -> OS pass-through
 *  電話を繋ぐ／かける         : 5   (KEYCODE_CALL)      -> OS pass-through
 *  上下左右                  : 19, 20, 21, 22
 *  決定                      : 23  (KEYCODE_DPAD_CENTER)
 *  戻る／クリア              : 4   (KEYCODE_BACK)
 *  0〜9                      : 7..16 (KEYCODE_0 = 7 .. KEYCODE_9 = 16)
 *  *                         : 17  (KEYCODE_STAR)
 *  #                         : 18  (KEYCODE_POUND)
 * </pre>
 *
 * <p>Everything here is a compile-time int constant from
 * {@link android.view.KeyEvent}, so the class also runs on a plain host JVM
 * for unit tests (tools/aquos_keys_test.sh).</p>
 */
final class AquosKeys {
    static final int KEY_MAIL_LEFT = KeyEvent.KEYCODE_F1;       // 131
    static final int KEY_INTERNET_RIGHT = KeyEvent.KEYCODE_F2;  // 132
    static final int KEY_MOJI_SHIFT = KeyEvent.KEYCODE_F3;      // 133
    static final int KEY_CAMERA_TV = KeyEvent.KEYCODE_F4;       // 134
    static final int KEY_EXT_DISPLAY = KeyEvent.KEYCODE_F9;     // 139
    static final int KEY_DECIDE = KeyEvent.KEYCODE_DPAD_CENTER; // 23
    static final int KEY_BACK_CLEAR = KeyEvent.KEYCODE_BACK;    // 4
    static final int KEY_CALL_PHONE = KeyEvent.KEYCODE_CALL;    // 5

    private AquosKeys() {}

    /** 左ソフト: メール (F1=131); fallback SOFT_LEFT (1) / MENU (82). */
    static boolean isLeftSoft(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_F1
                || keyCode == KeyEvent.KEYCODE_SOFT_LEFT
                || keyCode == KeyEvent.KEYCODE_MENU;
    }

    /** 右ソフト: インターネット (F2=132); fallback SOFT_RIGHT (2). */
    static boolean isRightSoft(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_F2
                || keyCode == KeyEvent.KEYCODE_SOFT_RIGHT;
    }

    /** 決定: DPAD_CENTER (23) + ENTER / NUMPAD_ENTER. */
    static boolean isCenter(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    /** 文字 (Shift): F3 (133) + SWITCH_CHARSET (95) / LANGUAGE_SWITCH (204) + custom. */
    static boolean isShift(int keyCode, int customKeyCode) {
        return keyCode == KeyEvent.KEYCODE_F3
                || keyCode == KeyEvent.KEYCODE_SWITCH_CHARSET
                || keyCode == KeyEvent.KEYCODE_LANGUAGE_SWITCH
                || (customKeyCode != 0 && keyCode == customKeyCode);
    }

    /**
     * Keys that belong to the phone / OS and must pass straight through
     * (return false from the IME, not consumed by SettingsActivity):
     * camera/TV (F4=134), external display light (F9=139), call (5),
     * end call (6), volume, power, camera, headset, TV, voice assist.
     * Mirrors crates/android/src/aquos.rs::os_passthrough_key.
     */
    static boolean isPassThrough(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_CALL
                || keyCode == KeyEvent.KEYCODE_ENDCALL
                || keyCode == KeyEvent.KEYCODE_VOLUME_UP
                || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                || keyCode == KeyEvent.KEYCODE_POWER
                || keyCode == KeyEvent.KEYCODE_CAMERA
                || keyCode == KeyEvent.KEYCODE_HEADSETHOOK
                || keyCode == KeyEvent.KEYCODE_F4     // 134: カメラ／テレビ
                || keyCode == KeyEvent.KEYCODE_F9     // 139: 外画面点灯
                || keyCode == KeyEvent.KEYCODE_TV
                || keyCode == KeyEvent.KEYCODE_TV_POWER
                || keyCode == KeyEvent.KEYCODE_TV_INPUT
                || keyCode == KeyEvent.KEYCODE_VOICE_ASSIST;
    }

    /** Clear / Back: BACK (4), DEL (67), FORWARD_DEL (112), ESCAPE (111). */
    static boolean isClearOrBack(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_BACK
                || keyCode == KeyEvent.KEYCODE_DEL
                || keyCode == KeyEvent.KEYCODE_FORWARD_DEL
                || keyCode == KeyEvent.KEYCODE_ESCAPE;
    }

    /** 12-key jump keys: 0..9 (KEYCODE_0=7 .. KEYCODE_9=16), * (17), # (18). */
    static boolean isJumpKeyCode(int keyCode) {
        return keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_POUND;
    }

    /**
     * 12-key jump index 0..11 in phone order 1 2 3 4 5 6 7 8 9 * 0 #,
     * or -1 when the key is not one of the 12. Mirrors aquos.rs jump_index.
     * The unicode character is accepted as a fallback for ROMs that only
     * report digits / * / # through getUnicodeChar(). Note KEYCODE_0 is 7.
     */
    static int jumpIndex(int keyCode, int unicodeChar) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_1: return 0;
            case KeyEvent.KEYCODE_2: return 1;
            case KeyEvent.KEYCODE_3: return 2;
            case KeyEvent.KEYCODE_4: return 3;
            case KeyEvent.KEYCODE_5: return 4;
            case KeyEvent.KEYCODE_6: return 5;
            case KeyEvent.KEYCODE_7: return 6;
            case KeyEvent.KEYCODE_8: return 7;
            case KeyEvent.KEYCODE_9: return 8;
            case KeyEvent.KEYCODE_STAR: return 9;
            case KeyEvent.KEYCODE_0: return 10;
            case KeyEvent.KEYCODE_POUND: return 11;
            default:
                break;
        }
        if (unicodeChar >= '1' && unicodeChar <= '9') return unicodeChar - '1';
        if (unicodeChar == '*') return 9;
        if (unicodeChar == '0') return 10;
        if (unicodeChar == '#') return 11;
        return -1;
    }
}
