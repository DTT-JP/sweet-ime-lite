// ARMv7 NEON inner-product helpers for the native IQ4_XS / Q8_0 matmuls.
//
// Snapdragon 210 (Cortex-A7) is ARMv7-A with NEON but without the ARMv8
// dot-product instruction, so the generic Rust loop otherwise runs scalar
// SMLABB chains.  These two tiny helpers compute exactly the same signed
// integer sum as the scalar GROUP=32 loops (wrapping i32 arithmetic is
// lossless here: the largest possible absolute sum is 32 * 127 * 128),
// keeping the surrounding f32 accumulation order identical.

.syntax unified
.arch armv7-a
.fpu neon
.text

// i32 sweet_zenz_dot_i8_32(const int8_t *x, const int8_t *w)
// Sum of 32 signed 8-bit products.
.global sweet_zenz_dot_i8_32
.type sweet_zenz_dot_i8_32, %function
.align 2
sweet_zenz_dot_i8_32:
    vld1.8      {d0, d1}, [r0]
    vld1.8      {d2, d3}, [r1]
    vmull.s8    q2, d0, d2
    vpaddl.s16  q2, q2
    vmull.s8    q3, d1, d3
    vpaddl.s16  q3, q3
    vadd.i32    q2, q2, q3
    add         r0, r0, #16
    add         r1, r1, #16
    vld1.8      {d0, d1}, [r0]
    vld1.8      {d2, d3}, [r1]
    vmull.s8    q3, d0, d2
    vpaddl.s16  q3, q3
    vadd.i32    q2, q2, q3
    vmull.s8    q3, d1, d3
    vpaddl.s16  q3, q3
    vadd.i32    q2, q2, q3
    vpadd.i32   d4, d4, d5
    vpadd.i32   d4, d4, d4
    vmov.32     r0, d4[0]
    bx          lr
.size sweet_zenz_dot_i8_32, .-sweet_zenz_dot_i8_32

// i32 sweet_zenz_dot_iq4_sub(const int8_t *x, const uint8_t *qs,
//                           const int8_t *lut)
// One 32-weight IQ4_XS sub-block: x[0..16] * lut[qs[t] & 15] +
// x[16..32] * lut[qs[t] >> 4], exactly as the scalar generic kernel.
.global sweet_zenz_dot_iq4_sub
.type sweet_zenz_dot_iq4_sub, %function
.align 2
sweet_zenz_dot_iq4_sub:
    vld1.8      {d0, d1}, [r2]       @ 16-entry signed LUT (bytes)
    vld1.8      {d2, d3}, [r1]       @ 16 packed nibble pairs
    vld1.8      {d4, d5}, [r0]       @ x[0..16]
    add         r3, r0, #16
    vld1.8      {d6, d7}, [r3]       @ x[16..32]
    vmov.i8     d20, #0x0f
    vand        d22, d2, d20         @ low nibbles, weights 0..7
    vand        d23, d3, d20         @ low nibbles, weights 8..15
    vtbl.8      d16, {d0, d1}, d22
    vtbl.8      d17, {d0, d1}, d23
    vshr.u8     d24, d2, #4          @ high nibbles, weights 16..23
    vshr.u8     d25, d3, #4          @ high nibbles, weights 24..31
    vtbl.8      d18, {d0, d1}, d24
    vtbl.8      d19, {d0, d1}, d25
    vmull.s8    q10, d4, d16
    vpaddl.s16  q10, q10
    vmull.s8    q11, d5, d17
    vpaddl.s16  q11, q11
    vadd.i32    q10, q10, q11
    vmull.s8    q11, d6, d18
    vpaddl.s16  q11, q11
    vadd.i32    q10, q10, q11
    vmull.s8    q11, d7, d19
    vpaddl.s16  q11, q11
    vadd.i32    q10, q10, q11
    vpadd.i32   d20, d20, d21
    vpadd.i32   d20, d20, d20
    vmov.32     r0, d20[0]
    bx          lr
.size sweet_zenz_dot_iq4_sub, .-sweet_zenz_dot_iq4_sub

// void sweet_zenz_gelu_f32(float *x, uint32_t n4)
// In-place GPT-2 GELU for n4 (a multiple of 4) floats. Uses the same
// Cody-Waite exp polynomial as the AVX2/AArch64 kernels, with an
// ARMv7 NEON reciprocal estimate + two Newton steps for the division.
.global sweet_zenz_gelu_f32
.type sweet_zenz_gelu_f32, %function
.align 2
sweet_zenz_gelu_f32:
    push        {r4-r11, lr}
    vpush       {d8-d15}
    ldr         r4, =0x3f000000      @ 0.5
    ldr         r8, =0x3ab60b61      @ c1
    ldr         r9, =0x3c088889      @ c2
    ldr         r10, =0x3d2aaaab     @ c3
    ldr         r11, =0x3e2aaaab     @ c4
    ldr         ip, =0x4b400000      @ 1.5*2^23 (round to nearest)
    vdup.32     q12, ip
    ldr         ip, =0x3fb8aa3b      @ log2(e)
    vdup.32     q11, ip
    ldr         ip, =0x3f318000      @ ln2_hi
    vdup.32     q13, ip
    ldr         ip, =0xb95e8083      @ ln2_lo
    vdup.32     q14, ip
    ldr         ip, =0xc2b0c0a5      @ clamp lo
    vdup.32     q8, ip
    ldr         ip, =0x42b0c0a5      @ clamp hi
    vdup.32     q9, ip
    ldr         ip, =0x3f800000      @ 1.0
    vdup.32     q4, ip
    ldr         ip, =0x0000007f      @ 127
    vdup.32     q6, ip
    ldr         ip, =0x3d372713      @ 0.044715
    vdup.32     q5, ip
    ldr         ip, =0xbfcc422a      @ -1.5957692
    vdup.32     q7, ip
.Lgelu_loop:
    vld1.32     {d0, d1}, [r0]
    vmul.f32    q1, q0, q0
    vmul.f32    q1, q1, q0
    vmov.f32    q2, q0
    vmla.f32    q2, q5, q1           @ inner = x + 0.044715*x^3
    vmul.f32    q10, q2, q7          @ exponent = C*inner
    @ exp(exponent) using the shared polynomial
    vmax.f32    q10, q10, q8
    vmin.f32    q10, q10, q9
    vmul.f32    q1, q10, q11
    vadd.f32    q15, q1, q12
    vsub.f32    q15, q15, q12        @ fx = round_nearest(scaled)
    vmul.f32    q1, q15, q13
    vsub.f32    q3, q10, q1
    vmul.f32    q1, q15, q14
    vsub.f32    q3, q3, q1           @ r
    vcvt.s32.f32 q15, q15
    vadd.i32    q15, q15, q6
    vshl.i32    q15, q15, #23        @ 2^k as f32 bits
    vdup.32     q1, r8
    vdup.32     q2, r9
    vmla.f32    q2, q1, q3           @ c2 + c1*r
    vdup.32     q1, r10
    vmla.f32    q1, q2, q3           @ c3 + ...
    vdup.32     q2, r11
    vmla.f32    q2, q1, q3           @ c4 + ...
    vdup.32     q1, r4
    vmla.f32    q1, q2, q3           @ p5 = 0.5 + ...
    vmul.f32    q2, q3, q3           @ r^2
    vadd.f32    q3, q3, q4           @ r + 1
    vmla.f32    q3, q1, q2           @ p = (r+1) + p5*r^2
    vmul.f32    q10, q3, q15         @ exp(exponent)
    vadd.f32    q10, q10, q4         @ 1 + exp
    vrecpe.f32  q1, q10
    vrecps.f32  q2, q10, q1
    vmul.f32    q1, q1, q2
    vrecps.f32  q2, q10, q1
    vmul.f32    q1, q1, q2           @ 1 / (1 + exp)
    vmul.f32    q0, q0, q1
    vst1.32     {d0, d1}, [r0]!
    subs        r1, r1, #4
    bne         .Lgelu_loop
    vpop        {d8-d15}
    pop         {r4-r11, pc}
.size sweet_zenz_gelu_f32, .-sweet_zenz_gelu_f32

// void sweet_zenz_exp_sum_f32(const float *x, uint32_t n4,
//                             const float *mx_ptr, float *out)
// Stores sum_{i < n4} exp(x[i] - *mx_ptr) into *out (n4 multiple of 4).
// The caller adds the scalar tail and takes ln(sum).
.global sweet_zenz_exp_sum_f32
.type sweet_zenz_exp_sum_f32, %function
.align 2
sweet_zenz_exp_sum_f32:
    push        {r4-r11, lr}
    vpush       {d8-d15}
    ldr         ip, [r2]
    vdup.32     q8, ip               @ mx
    ldr         r2, =0x3f000000      @ 0.5
    ldr         r4, =0x3ab60b61      @ c1
    ldr         r5, =0x3c088889      @ c2
    ldr         r6, =0x3d2aaaab      @ c3
    ldr         r7, =0x3e2aaaab      @ c4
    ldr         ip, =0x3fb8aa3b
    vdup.32     q11, ip              @ log2(e)
    ldr         ip, =0x4b400000
    vdup.32     q12, ip              @ rounding magic
    ldr         ip, =0x3f318000
    vdup.32     q13, ip              @ ln2_hi
    ldr         ip, =0xb95e8083
    vdup.32     q14, ip              @ ln2_lo
    ldr         ip, =0xc2b0c0a5
    vdup.32     q9, ip               @ clamp lo
    ldr         ip, =0x42b0c0a5
    vdup.32     q10, ip              @ clamp hi
    ldr         ip, =0x3f800000
    vdup.32     q4, ip               @ 1.0
    ldr         ip, =0x0000007f
    vdup.32     q6, ip               @ 127
    vmov.i32    q15, #0              @ sum
    cmp         r1, #0
    beq         .Lexp_done
.Lexp_loop:
    vld1.32     {d0, d1}, [r0]!
    vsub.f32    q0, q0, q8
    vmax.f32    q0, q0, q9
    vmin.f32    q0, q0, q10
    vmul.f32    q1, q0, q11
    vadd.f32    q2, q1, q12
    vsub.f32    q2, q2, q12          @ fx
    vmul.f32    q1, q2, q13
    vsub.f32    q3, q0, q1
    vmul.f32    q1, q2, q14
    vsub.f32    q3, q3, q1           @ r
    vcvt.s32.f32 q2, q2
    vadd.i32    q2, q2, q6
    vshl.i32    q2, q2, #23          @ 2^k
    vdup.32     q1, r4
    vdup.32     q0, r5
    vmla.f32    q0, q1, q3
    vdup.32     q1, r6
    vmla.f32    q1, q0, q3
    vdup.32     q0, r7
    vmla.f32    q0, q1, q3
    vdup.32     q1, r2
    vmla.f32    q1, q0, q3           @ p5
    vmul.f32    q0, q3, q3
    vadd.f32    q3, q3, q4
    vmla.f32    q3, q1, q0           @ p
    vmul.f32    q0, q3, q2
    vadd.f32    q15, q15, q0
    subs        r1, r1, #4
    bne         .Lexp_loop
.Lexp_done:
    vpadd.f32   d0, d30, d31
    vpadd.f32   d0, d0, d0
    vstr        s0, [r3]
    vpop        {d8-d15}
    pop         {r4-r11, pc}
.size sweet_zenz_exp_sum_f32, .-sweet_zenz_exp_sum_f32

.section .note.GNU-stack,"",%progbits
