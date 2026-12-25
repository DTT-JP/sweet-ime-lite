//! Runtime-gated ARMv7 NEON fast paths (Cortex-A7 / Snapdragon 210).
//!
//! The assembly helpers live in `neon_armv7.s`; every function has only
//! integer/pointer arguments so the AAPCS soft-float and hard-float ABIs
//! agree. On Android, `getauxval(AT_HWCAP)` guards the calls so a non-NEON
//! ARMv7 device keeps using the portable Rust loops.

use std::sync::OnceLock;

unsafe extern "C" {
    pub(super) fn sweet_zenz_dot_i8_32(x: *const i8, w: *const i8) -> i32;
    pub(super) fn sweet_zenz_dot_iq4_sub(
        x: *const i8,
        qs: *const u8,
        lut: *const i8,
    ) -> i32;
    pub(super) fn sweet_zenz_gelu_f32(x: *mut f32, n4: u32);
    pub(super) fn sweet_zenz_exp_sum_f32(
        x: *const f32,
        n4: u32,
        mx: *const f32,
        out: *mut f32,
    );
}

#[cfg(target_os = "android")]
#[inline]
pub(super) fn available() -> bool {
    static HAS: OnceLock<bool> = OnceLock::new();
    *HAS.get_or_init(|| unsafe {
        unsafe extern "C" {
            fn getauxval(kind: u32) -> usize;
        }
        const AT_HWCAP: u32 = 16;
        const HWCAP_NEON: usize = 1 << 12;
        (getauxval(AT_HWCAP) & HWCAP_NEON) != 0
    })
}

#[cfg(not(target_os = "android"))]
#[inline]
pub(super) fn available() -> bool {
    cfg!(target_feature = "neon")
}
