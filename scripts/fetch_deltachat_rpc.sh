#!/usr/bin/env bash
set -euo pipefail

ABI_MODE="${ABI_MODE:-arm64}"
BASE_URL="https://github.com/chatmail/core/releases/download/v2.73.0"
OUT_ROOT="protocol/deltachat/src/main/jniLibs"

fetch_abi() {
    local abi="$1"
    local asset="$2"
    local sha256="$3"
    local dest_dir="${OUT_ROOT}/${abi}"
    local dest="${dest_dir}/libdeltachat_rpc_server.so"

    mkdir -p "${dest_dir}"
    if [[ -f "${dest}" ]] && echo "${sha256}  ${dest}" | sha256sum -c - >/dev/null 2>&1; then
        echo "OK (cached): ${dest}"
        chmod +x "${dest}"
        return 0
    fi

    echo "Downloading ${asset} -> ${dest}"
    curl -fsSL "${BASE_URL}/${asset}" -o "${dest}.tmp"
    echo "${sha256}  ${dest}.tmp" | sha256sum -c -
    mv "${dest}.tmp" "${dest}"
    chmod +x "${dest}"
    echo "Verified & installed: ${dest}"
}

fetch_abi "arm64-v8a" "deltachat-rpc-server-arm64-v8a-android" "eaec507ee420d80f9fb71519964d1091b1ee336aa3a5a4274a4895f23f347b31"
if [[ "${ABI_MODE}" == "release" ]]; then
    fetch_abi "armeabi-v7a" "deltachat-rpc-server-armeabi-v7a-android" "2a8925679904599bbc7bc6f46c202bad0a1b6cc3fcf6c7e165cfba9fdea8b7f1"
fi
