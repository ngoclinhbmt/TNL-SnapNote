fn main() {
    let commit = std::env::var("GITHUB_SHA").map(|s| s.chars().take(7).collect::<String>()).unwrap_or_else(|_| "local".into());
    println!("cargo:rustc-env=TNL_COMMIT={commit}");
    println!("cargo:rerun-if-env-changed=GITHUB_SHA");
    println!("cargo:rerun-if-env-changed=TNL_CLIENT_SECRET");
    slint_build::compile("ui/app.slint").unwrap();
}
