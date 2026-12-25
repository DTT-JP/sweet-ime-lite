fn main() {
    println!("cargo:rerun-if-changed=src/kernels/neon_armv7.s");
    if std::env::var("CARGO_CFG_TARGET_ARCH").as_deref() == Ok("arm") {
        cc::Build::new()
            .file("src/kernels/neon_armv7.s")
            .flag("-Wno-unused-command-line-argument")
            .compile("sweet_zenz_neon_armv7");
    }
}
