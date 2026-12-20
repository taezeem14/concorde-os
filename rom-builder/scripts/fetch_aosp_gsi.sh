#!/usr/bin/env bash
# ==============================================================================
# ConcordeOS (OxygenOS 16 Edition) — Upstream ARM64 AOSP GSI Fetcher & Verifier
# Downloads, verifies (SHA-256), and decompresses (.xz / .gz / .zip) an ARM64
# AOSP / TrebleDroid vanilla GSI image for cloud or local repacking.
# ==============================================================================
set -euo pipefail

DEFAULT_GSI_URL="${DEFAULT_GSI_URL:-https://github.com/TrebleDroid/treble_experimentations/releases/download/ci-20250415/system-td-arm64-ab-vanilla.img.xz}"

usage() {
    cat <<'EOF'
Usage: fetch_aosp_gsi.sh [OPTIONS]

Options:
  --url <GSI_URL>         Source ARM64 AOSP GSI URL (default: TrebleDroid ARM64 AB Vanilla)
  --output <DIR>          Destination directory for downloaded & unpacked .img
  --sha256 <EXPECTED_HEX> Optional expected SHA-256 hex digest of the downloaded archive
  --dry-run               Validate parameters and simulate fetch/decompression without network I/O
  -h, --help              Show this help message
EOF
}

log_info() {
    printf '[fetch_aosp_gsi] INFO: %s\n' "$*" >&2
}

log_error() {
    printf '[fetch_aosp_gsi] ERROR: %s\n' "$*" >&2
}

compute_sha256() {
    local target_file="$1"
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$target_file" | awk '{print tolower($1)}'
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$target_file" | awk '{print tolower($1)}'
    elif command -v openssl >/dev/null 2>&1; then
        openssl dgst -sha256 "$target_file" | awk '{print tolower($NF)}'
    else
        log_error "No SHA-256 tool found (expected sha256sum, shasum, or openssl)."
        return 1
    fi
}

verify_checksum() {
    local file_path="$1"
    local expected_hex
    expected_hex="$(printf '%s' "$2" | tr '[:upper:]' '[:lower:]')"

    if [[ ! "$expected_hex" =~ ^[0-9a-f]{64}$ ]]; then
        log_error "Invalid --sha256 digest format: '$2' (expected 64 hex characters)."
        return 1
    fi

    local actual_hex
    actual_hex="$(compute_sha256 "$file_path")"
    if [[ "$actual_hex" != "$expected_hex" ]]; then
        log_error "SHA-256 mismatch for '$file_path'!"
        log_error "  Expected: $expected_hex"
        log_error "  Actual:   $actual_hex"
        return 1
    fi
    log_info "SHA-256 verified: $actual_hex"
}

derive_img_filename() {
    local archive_name="$1"
    case "$archive_name" in
        *.img.xz)  printf '%s\n' "${archive_name%.xz}" ;;
        *.img.gz)  printf '%s\n' "${archive_name%.gz}" ;;
        *.xz)      printf '%s.img\n' "${archive_name%.xz}" ;;
        *.gz)      printf '%s.img\n' "${archive_name%.gz}" ;;
        *.zip)     printf '%s.img\n' "${archive_name%.zip}" ;;
        *.img)     printf '%s\n' "$archive_name" ;;
        *)         printf '%s.img\n' "$archive_name" ;;
    esac
}

main() {
    local gsi_url="$DEFAULT_GSI_URL"
    local output_dir=""
    local expected_sha256=""
    local dry_run=0

    while [[ $# -gt 0 ]]; do
        case "$1" in
            --url)
                if [[ $# -lt 2 || -z "$2" ]]; then
                    log_error "--url requires a non-empty URL argument."
                    exit 1
                fi
                gsi_url="$2"
                shift 2
                ;;
            --output)
                if [[ $# -lt 2 || -z "$2" ]]; then
                    log_error "--output requires a directory path."
                    exit 1
                fi
                output_dir="$2"
                shift 2
                ;;
            --sha256)
                if [[ $# -lt 2 || -z "$2" ]]; then
                    log_error "--sha256 requires a 64-character hex digest."
                    exit 1
                fi
                expected_sha256="$2"
                shift 2
                ;;
            --dry-run)
                dry_run=1
                shift
                ;;
            -h|--help)
                usage
                exit 0
                ;;
            *)
                log_error "Unknown argument: '$1'"
                usage >&2
                exit 1
                ;;
        esac
    done

    if [[ -z "$output_dir" ]]; then
        log_error "Missing required --output <DIR> argument."
        usage >&2
        exit 1
    fi

    if [[ -n "$expected_sha256" ]]; then
        local normalized_sha
        normalized_sha="$(printf '%s' "$expected_sha256" | tr '[:upper:]' '[:lower:]')"
        if [[ ! "$normalized_sha" =~ ^[0-9a-f]{64}$ ]]; then
            log_error "Invalid --sha256 digest: '$expected_sha256' (must be 64 hex chars)."
            exit 1
        fi
        expected_sha256="$normalized_sha"
    fi

    mkdir -p "$output_dir"

    local url_without_query="${gsi_url%%\?*}"
    local archive_basename="${url_without_query##*/}"
    if [[ -z "$archive_basename" ]]; then
        archive_basename="aosp-arm64-gsi.img.xz"
    fi

    local archive_path="$output_dir/$archive_basename"
    local img_basename
    img_basename="$(derive_img_filename "$archive_basename")"
    local output_img="$output_dir/$img_basename"

    if [[ "$dry_run" -eq 1 ]]; then
        log_info "[DRY-RUN] Validated GSI fetch configuration:"
        log_info "[DRY-RUN]   Source URL : $gsi_url"
        log_info "[DRY-RUN]   Archive    : $archive_path"
        log_info "[DRY-RUN]   Output IMG : $output_img"
        if [[ -n "$expected_sha256" ]]; then
            log_info "[DRY-RUN]   SHA-256    : $expected_sha256"
        else
            log_info "[DRY-RUN]   SHA-256    : (not enforced)"
        fi
        printf '%s\n' "$output_img"
        exit 0
    fi

    if ! command -v curl >/dev/null 2>&1; then
        log_error "'curl' is required to download the upstream GSI archive."
        exit 1
    fi

    local need_download=1
    if [[ -f "$archive_path" && -n "$expected_sha256" ]]; then
        local cached_sha
        cached_sha="$(compute_sha256 "$archive_path")"
        if [[ "$cached_sha" == "$expected_sha256" ]]; then
            log_info "Cached archive matches expected SHA-256; skipping download."
            need_download=0
        fi
    fi

    if [[ "$need_download" -eq 1 ]]; then
        log_info "Downloading ARM64 GSI from: $gsi_url"
        if ! curl -fL --retry 3 --retry-delay 2 -C - -o "$archive_path" "$gsi_url"; then
            log_info "Resume offset rejected or interrupted; retrying clean full download..."
            rm -f "$archive_path"
            curl -fL --retry 3 --retry-delay 2 -o "$archive_path" "$gsi_url"
        fi
    fi

    if [[ -n "$expected_sha256" ]]; then
        verify_checksum "$archive_path" "$expected_sha256"
    else
        local downloaded_sha
        downloaded_sha="$(compute_sha256 "$archive_path")"
        log_info "Downloaded archive SHA-256: $downloaded_sha"
    fi

    local tmp_img="${output_img}.part"
    rm -f "$tmp_img"

    case "$archive_basename" in
        *.xz)
            if ! command -v xz >/dev/null 2>&1; then
                log_error "'xz' is required to decompress '$archive_path'."
                exit 1
            fi
            log_info "Decompressing XZ archive -> $output_img"
            xz -dc -T0 "$archive_path" > "$tmp_img"
            mv -f "$tmp_img" "$output_img"
            ;;
        *.gz)
            if ! command -v gzip >/dev/null 2>&1; then
                log_error "'gzip' is required to decompress '$archive_path'."
                exit 1
            fi
            log_info "Decompressing GZIP archive -> $output_img"
            gzip -dc "$archive_path" > "$tmp_img"
            mv -f "$tmp_img" "$output_img"
            ;;
        *.zip)
            if ! command -v unzip >/dev/null 2>&1; then
                log_error "'unzip' is required to extract '$archive_path'."
                exit 1
            fi
            log_info "Extracting .img payload from ZIP archive -> $output_img"
            local inner_img
            inner_img="$(unzip -Z1 "$archive_path" | grep -E '\.img$' | head -n 1 || true)"
            if [[ -z "$inner_img" ]]; then
                log_error "No .img entry found inside '$archive_path'."
                exit 1
            fi
            unzip -p "$archive_path" "$inner_img" > "$tmp_img"
            mv -f "$tmp_img" "$output_img"
            ;;
        *.img)
            if [[ "$archive_path" != "$output_img" ]]; then
                cp -f "$archive_path" "$output_img"
            fi
            ;;
        *)
            log_info "Unrecognized archive extension; treating downloaded payload as raw image -> $output_img"
            cp -f "$archive_path" "$output_img"
            ;;
    esac

    log_info "GSI image ready: $output_img"
    printf '%s\n' "$output_img"
}

main "$@"
