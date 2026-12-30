use std::{env, fs, path::PathBuf};

fn main() {
    println!("cargo:rerun-if-env-changed=WETYPE_ENGINE_SRC");
    let source =
        PathBuf::from(env::var_os("WETYPE_ENGINE_SRC").expect("Use tools/build-wetype.py"));
    let mut modules = String::new();
    for name in ["fbank", "kernels", "model", "stream", "xnet"] {
        let path = source.join(format!("{name}.rs")).canonicalize().unwrap();
        println!("cargo:rerun-if-changed={}", path.display());
        modules.push_str(&format!("#[path = {path:?}] mod {name};\n"));
    }
    let output = PathBuf::from(env::var_os("OUT_DIR").unwrap());
    fs::write(output.join("engine.rs"), modules).unwrap();
}
