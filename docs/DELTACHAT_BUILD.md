# Building `deltachat-rpc-server` from Source (F-Droid / Reproducible)

During fast CI builds, `scripts/fetch_deltachat_rpc.sh` downloads and SHA-256 verifies
the official `chatmail/core v2.73.0` reproducible Android binaries into:

- `protocol/deltachat/src/main/jniLibs/arm64-v8a/libdeltachat_rpc_server.so`
  - SHA-256: `eaec507ee420d80f9fb71519964d1091b1ee336aa3a5a4274a4895f23f347b31`
- `protocol/deltachat/src/main/jniLibs/armeabi-v7a/libdeltachat_rpc_server.so`
  - SHA-256: `2a8925679904599bbc7bc6f46c202bad0a1b6cc3fcf6c7e165cfba9fdea8b7f1`

## Source Build Recipe

To rebuild from source (e.g. for F-Droid or adding `x86_64`):

```bash
git clone --depth 1 --branch v2.73.0 https://github.com/chatmail/core.git
cd core
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o /path/to/jniLibs build \
    --release --package deltachat-rpc-server
```

Rename each `deltachat-rpc-server` output binary to `libdeltachat_rpc_server.so` inside
its ABI directory and ensure `packaging.jniLibs.useLegacyPackaging = true` in `:app`.
