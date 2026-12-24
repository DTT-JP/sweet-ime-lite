package io.github.sweetime;

/**
 * Host-JVM unit test for the measured AQUOSケータイ3 keycode table
 * (AquosKeys.java). KeyEvent.KEYCODE_* are compile-time constants, so this
 * runs without an Android runtime.
 */
public final class AquosKeysTest {
    private static int checks;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }

    public static void main(String[] args) {
        // Exact measured table (#1061):
        // Left soft = F1(131), Right soft = F2(132), 文字(Shift) = F3(133),
        // Camera/TV = F4(134) pass-through, external display = F9(139) pass-through,
        // CALL = 5 pass-through, 決定 = 23, 戻る/クリア = 4.
        check(AquosKeys.isLeftSoft(131), "F1(131) is LeftSoft (メール)");
        check(AquosKeys.isLeftSoft(1), "SOFT_LEFT(1) fallback is LeftSoft");
        check(AquosKeys.isLeftSoft(82), "MENU(82) fallback is LeftSoft");
        check(!AquosKeys.isLeftSoft(132), "F2 is not LeftSoft");
        check(!AquosKeys.isLeftSoft(133), "F3 is not LeftSoft");
        check(!AquosKeys.isLeftSoft(134), "F4 is not LeftSoft");

        check(AquosKeys.isRightSoft(132), "F2(132) is RightSoft (インターネット)");
        check(AquosKeys.isRightSoft(2), "SOFT_RIGHT(2) fallback is RightSoft");
        check(!AquosKeys.isRightSoft(131), "F1 is not RightSoft");
        check(!AquosKeys.isRightSoft(134), "F4 is NOT RightSoft (camera/TV pass-through)");
        check(!AquosKeys.isRightSoft(133), "F3 is not RightSoft");

        check(AquosKeys.isCenter(23), "DPAD_CENTER(23) is Center");
        check(AquosKeys.isCenter(66), "ENTER(66) is Center");
        check(AquosKeys.isCenter(160), "NUMPAD_ENTER(160) is Center");
        check(!AquosKeys.isCenter(131), "F1 is not Center");
        check(!AquosKeys.isCenter(132), "F2 is not Center");
        check(!AquosKeys.isCenter(134), "F4 is not Center");

        check(AquosKeys.isShift(133, 0), "F3(133) is Shift (文字)");
        check(AquosKeys.isShift(95, 0), "SWITCH_CHARSET(95) is Shift");
        check(AquosKeys.isShift(204, 0), "LANGUAGE_SWITCH(204) is Shift");
        check(AquosKeys.isShift(222, 222), "custom keycode is Shift");
        check(!AquosKeys.isShift(131, 0), "F1 is not Shift");
        check(!AquosKeys.isShift(132, 0), "F2 is not Shift");
        check(!AquosKeys.isShift(134, 0), "F4 is not Shift");
        check(!AquosKeys.isShift(139, 0), "F9 is not Shift");
        check(!AquosKeys.isShift(222, 0), "unconfigured custom is not Shift");

        for (int k : new int[] {5, 6, 24, 25, 26, 27, 79, 134, 139, 170, 177, 178, 231}) {
            check(AquosKeys.isPassThrough(k), "keycode " + k + " must pass through to OS");
        }
        check(AquosKeys.isPassThrough(134), "F4(134) camera/TV passes through");
        check(AquosKeys.isPassThrough(139), "F9(139) external display passes through");
        check(AquosKeys.isPassThrough(5), "CALL(5) passes through");
        for (int k : new int[] {4, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18,
                19, 20, 21, 22, 23, 66, 67, 82, 111, 131, 132, 133}) {
            check(!AquosKeys.isPassThrough(k), "keycode " + k + " must NOT pass through");
        }

        for (int k : new int[] {4, 67, 112, 111}) {
            check(AquosKeys.isClearOrBack(k), "clear/back " + k);
        }
        check(!AquosKeys.isClearOrBack(23), "Center is not backward");
        check(!AquosKeys.isClearOrBack(131) && !AquosKeys.isClearOrBack(132)
                && !AquosKeys.isClearOrBack(133) && !AquosKeys.isClearOrBack(134),
                "soft/shift/pass-through keys are not Clear/Back");

        // 12-key jump: KEYCODE_0 is 7, KEYCODE_1=8 .. KEYCODE_9=16, *=17, #=18.
        int[] codes = {8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 7, 18};
        for (int i = 0; i < codes.length; i++) {
            check(AquosKeys.jumpIndex(codes[i], 0) == i, "jump index for keycode " + codes[i]);
            check(AquosKeys.isJumpKeyCode(codes[i]), "isJumpKeyCode " + codes[i]);
        }
        for (int i = 0; i < 12; i++) {
            check(AquosKeys.jumpIndex(0, "123456789*0#".charAt(i)) == i,
                    "unicode fallback " + "123456789*0#".charAt(i));
        }
        for (int k : new int[] {4, 5, 6, 19, 20, 21, 22, 23, 66, 67, 82, 131, 132, 133, 134, 139}) {
            check(AquosKeys.jumpIndex(k, 0) == -1, "not a 12-key jump: " + k);
            check(!AquosKeys.isJumpKeyCode(k), "not a jump keycode: " + k);
        }
        System.out.println("AquosKeysTest OK: " + checks + " checks passed (AQUOSケータイ3 measured keycode table)");
    }
}
