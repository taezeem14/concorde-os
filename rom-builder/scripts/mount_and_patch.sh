#!/usr/bin/env bash
# ==============================================================================
# ConcordeOS (OxygenOS 16 Edition) — GSI Sparse/Ext4 Unpacker & ROM Patcher
# - Detects Android sparse images (magic 0xED26FF3A) & converts via simg2img
# - Checks & expands ext4 headroom (e2fsck + fallocate/truncate + resize2fs)
# - Loop-mounts ext4 rw (with debugfs / 7z extraction fallback in rootless CI)
# - Debloats stock packages from overlays/debloat.list
# - Appends overlays/build.prop.append to system/build.prop
# - Installs privapp-permissions-concorde.xml (0644)
# - Installs OxygenOS 16 RRO theme into product/overlay/ConcordeOxygenTheme/
# - Injects all 5 ConcordeOS System Suite APKs with strict 0755/0644 modes
# ==============================================================================
set -euo pipefail

HEADROOM_MB="${CONCORDE_EXT4_HEADROOM_MB:-512}"
MOUNTED_LOOP=0
KEEP_MOUNTED=0
ACTIVE_MOUNT_DIR=""

PRIV_APPS=(
    "ConcordeLauncher"
    "ConcordeSystemUI"
    "ConcordeSettings"
    "ConcordeSuperuser"
)
PRODUCT_APPS=(
    "ConcordeTerminal"
)

usage() {
    cat <<'EOF'
Usage: mount_and_patch.sh [OPTIONS]

Options:
  --image <IMG_PATH>        Path to raw or Android sparse (.img) GSI file
  --mount-dir <MNT>         Mount or rootless extraction directory
  --overlays-dir <OVERLAYS> Path to rom-builder/overlays directory
  --apks-dir <APKS>         Directory containing compiled ConcordeOS APKs
  --bootanim <ZIP_PATH>     Optional path to bootanimation.zip to install into system/media/
  --keep-mounted            Leave image mounted at --mount-dir upon completion for root injection/tar
  --allow-missing-apks      Warn instead of failing when one of the 5 suite APKs is absent
  --dry-run                 Validate inputs and print planned filesystem mutations without mounting
  -h, --help                Show this help message
EOF
}

log_info() {
    printf '[mount_and_patch] INFO: %s\n' "$*" >&2
}

log_warn() {
    printf '[mount_and_patch] WARN: %s\n' "$*" >&2
}

log_error() {
    printf '[mount_and_patch] ERROR: %s\n' "$*" >&2
}

run_privileged() {
    if [[ "$(id -u)" -eq 0 ]]; then
        "$@"
    elif command -v sudo >/dev/null 2>&1 && sudo -n true >/dev/null 2>&1; then
        sudo -n "$@"
    else
        return 1
    fi
}

is_sparse_image() {
    local img="$1"
    if [[ ! -f "$img" ]]; then
        return 1
    fi
    # Android sparse header magic 0xED26FF3A is stored little-endian: 3a ff 26 ed
    if command -v od >/dev/null 2>&1; then
        local magic_bytes
        magic_bytes="$(od -An -tx1 -N4 "$img" 2>/dev/null | tr -d ' \t\r\n' | tr '[:upper:]' '[:lower:]')"
        if [[ "$magic_bytes" == "3aff26ed" ]]; then
            return 0
        fi
    fi
    if command -v file >/dev/null 2>&1; then
        if file "$img" | grep -qi "Android sparse"; then
            return 0
        fi
    fi
    return 1
}

resolve_subdir_in_rootfs() {
    local rootfs="$1"
    local rel_path="$2"
    local candidate="$rootfs/$rel_path"

    # Handle system-as-root symlinks such as /product -> /system/product safely inside rootfs
    if [[ -L "$rootfs/product" && "$rel_path" == product/* ]]; then
        local link_target
        link_target="$(readlink "$rootfs/product")"
        if [[ "$link_target" == /system/product || "$link_target" == system/product ]]; then
            candidate="$rootfs/system/$rel_path"
        fi
    fi
    printf '%s\n' "$candidate"
}

apply_patches_to_rootfs() {
    local rootfs="$1"
    local overlays_dir="$2"
    local apks_dir="$3"
    local bootanim_zip="$4"
    local allow_missing_apks="$5"

    local system_dir="$rootfs/system"
    if [[ ! -d "$system_dir" && -f "$rootfs/build.prop" ]]; then
        # Legacy system-only layout where rootfs IS /system
        system_dir="$rootfs"
    fi
    mkdir -p "$system_dir"

    # 1. Strip stock AOSP bloat listed in overlays/debloat.list
    local debloat_file="$overlays_dir/debloat.list"
    local removed_count=0
    if [[ -f "$debloat_file" ]]; then
        local pkg_name
        while IFS= read -r raw_line || [[ -n "$raw_line" ]]; do
            pkg_name="${raw_line%%#*}"
            pkg_name="${pkg_name#"${pkg_name%%[![:space:]]*}"}"
            pkg_name="${pkg_name%"${pkg_name##*[![:space:]]}"}"
            if [[ -z "$pkg_name" ]]; then
                continue
            fi
            # Safety guard against path traversal in package names
            if [[ "$pkg_name" == *"/"* || "$pkg_name" == *".."* ]]; then
                log_warn "Skipping unsafe debloat entry: '$pkg_name'"
                continue
            fi
            local search_base
            for search_base in \
                "$system_dir/app" \
                "$system_dir/priv-app" \
                "$(resolve_subdir_in_rootfs "$rootfs" "product/app")" \
                "$(resolve_subdir_in_rootfs "$rootfs" "product/priv-app")" \
                "$system_dir/product/app" \
                "$system_dir/product/priv-app" \
                "$rootfs/system_ext/app" \
                "$rootfs/system_ext/priv-app" \
                "$system_dir/system_ext/app" \
                "$system_dir/system_ext/priv-app"; do
                if [[ -d "$search_base/$pkg_name" ]]; then
                    rm -rf "${search_base:?}/$pkg_name"
                    removed_count=$((removed_count + 1))
                fi
            done
        done < "$debloat_file"
    fi
    log_info "Debloat pass complete ($removed_count package directories removed)."

    # 2. Append overlays/build.prop.append to system/build.prop
    local build_prop="$system_dir/build.prop"
    local build_prop_append="$overlays_dir/build.prop.append"
    touch "$build_prop"
    if ! grep -q "ro.concorde.version=" "$build_prop" 2>/dev/null; then
        printf '\n' >> "$build_prop"
        cat "$build_prop_append" >> "$build_prop"
    fi
    chmod 0644 "$build_prop"
    log_info "Appended ConcordeOS OxygenOS 16 build properties -> $build_prop"

    # 3. Install privileged permission whitelist (0644)
    local perms_dir="$system_dir/etc/permissions"
    mkdir -p "$perms_dir"
    chmod 0755 "$system_dir/etc" "$perms_dir"
    cp -f "$overlays_dir/privapp-permissions-concorde.xml" "$perms_dir/privapp-permissions-concorde.xml"
    chmod 0644 "$perms_dir/privapp-permissions-concorde.xml"
    log_info "Installed privapp-permissions-concorde.xml (0644)."

    # 4. Install OxygenOS 16 RRO Theme Overlay -> product/overlay/ConcordeOxygenTheme/
    local rro_src="$overlays_dir/rro-oxygen-theme"
    local rro_dest
    rro_dest="$(resolve_subdir_in_rootfs "$rootfs" "product/overlay/ConcordeOxygenTheme")"
    mkdir -p "$rro_dest"
    chmod 0755 "$(dirname "$rro_dest")" "$rro_dest"

    if [[ -f "$rro_src/build/ConcordeOxygenTheme.apk" ]]; then
        cp -f "$rro_src/build/ConcordeOxygenTheme.apk" "$rro_dest/ConcordeOxygenTheme.apk"
        chmod 0644 "$rro_dest/ConcordeOxygenTheme.apk"
        log_info "Installed compiled RRO APK -> $rro_dest/ConcordeOxygenTheme.apk"
    else
        cp -f "$rro_src/AndroidManifest.xml" "$rro_dest/AndroidManifest.xml"
        chmod 0644 "$rro_dest/AndroidManifest.xml"
        mkdir -p "$rro_dest/res/values"
        chmod 0755 "$rro_dest/res" "$rro_dest/res/values"
        local xml_file
        for xml_file in "$rro_src"/res/values/*.xml; do
            if [[ -f "$xml_file" ]]; then
                cp -f "$xml_file" "$rro_dest/res/values/$(basename "$xml_file")"
                chmod 0644 "$rro_dest/res/values/$(basename "$xml_file")"
            fi
        done
        log_info "Installed RRO resource overlay tree -> $rro_dest"
    fi

    # 5. Optional bootanimation.zip installation -> system/media/bootanimation.zip
    if [[ -n "$bootanim_zip" && -f "$bootanim_zip" ]]; then
        mkdir -p "$system_dir/media"
        chmod 0755 "$system_dir/media"
        cp -f "$bootanim_zip" "$system_dir/media/bootanimation.zip"
        chmod 0644 "$system_dir/media/bootanimation.zip"
        log_info "Installed bootanimation.zip (0644) -> $system_dir/media/bootanimation.zip"
    fi

    # 6. Inject all 5 ConcordeOS System Suite APKs (0755 dirs, 0644 files)
    local priv_app_base="$system_dir/priv-app"
    mkdir -p "$priv_app_base"
    chmod 0755 "$priv_app_base"

    local app_name
    for app_name in "${PRIV_APPS[@]}"; do
        local src_apk="$apks_dir/${app_name}.apk"
        local dest_dir="$priv_app_base/$app_name"
        if [[ -f "$src_apk" ]]; then
            mkdir -p "$dest_dir"
            chmod 0755 "$dest_dir"
            cp -f "$src_apk" "$dest_dir/${app_name}.apk"
            chmod 0644 "$dest_dir/${app_name}.apk"
            log_info "Injected privileged APK: $dest_dir/${app_name}.apk"
        elif [[ "$allow_missing_apks" -eq 1 ]]; then
            log_warn "Missing privileged APK '$src_apk' (skipped due to --allow-missing-apks)."
        else
            log_error "Required privileged APK not found: '$src_apk'"
            return 1
        fi
    done

    local product_app_base
    product_app_base="$(resolve_subdir_in_rootfs "$rootfs" "product/app")"
    mkdir -p "$product_app_base"
    chmod 0755 "$(dirname "$product_app_base")" "$product_app_base"

    for app_name in "${PRODUCT_APPS[@]}"; do
        local src_apk="$apks_dir/${app_name}.apk"
        local dest_dir="$product_app_base/$app_name"
        if [[ -f "$src_apk" ]]; then
            mkdir -p "$dest_dir"
            chmod 0755 "$dest_dir"
            cp -f "$src_apk" "$dest_dir/${app_name}.apk"
            chmod 0644 "$dest_dir/${app_name}.apk"
            log_info "Injected product APK: $dest_dir/${app_name}.apk"
        elif [[ "$allow_missing_apks" -eq 1 ]]; then
            log_warn "Missing product APK '$src_apk' (skipped due to --allow-missing-apks)."
        else
            log_error "Required product APK not found: '$src_apk'"
            return 1
        fi
    done
}

cleanup_mount() {
    if [[ "$MOUNTED_LOOP" -eq 1 && "$KEEP_MOUNTED" -eq 0 && -n "$ACTIVE_MOUNT_DIR" ]]; then
        sync
        run_privileged umount "$ACTIVE_MOUNT_DIR" || log_warn "Deferred unmount on '$ACTIVE_MOUNT_DIR'"
    fi
}

main() {
    local image_path=""
    local mount_dir=""
    local overlays_dir=""
    local apks_dir=""
    local bootanim_zip=""
    local allow_missing_apks=0
    local dry_run=0

    while [[ $# -gt 0 ]]; do
        case "$1" in
            --image)
                if [[ $# -lt 2 || -z "$2" ]]; then
                    log_error "--image requires a file path."
                    exit 1
                fi
                image_path="$2"
                shift 2
                ;;
            --mount-dir)
                if [[ $# -lt 2 || -z "$2" ]]; then
                    log_error "--mount-dir requires a directory path."
                    exit 1
                fi
                mount_dir="$2"
                shift 2
                ;;
            --overlays-dir)
                if [[ $# -lt 2 || -z "$2" ]]; then
                    log_error "--overlays-dir requires a directory path."
                    exit 1
                fi
                overlays_dir="$2"
                shift 2
                ;;
            --apks-dir)
                if [[ $# -lt 2 || -z "$2" ]]; then
                    log_error "--apks-dir requires a directory path."
                    exit 1
                fi
                apks_dir="$2"
                shift 2
                ;;
            --bootanim)
                if [[ $# -lt 2 || -z "$2" ]]; then
                    log_error "--bootanim requires a file path."
                    exit 1
                fi
                bootanim_zip="$2"
                shift 2
                ;;
            --keep-mounted)
                KEEP_MOUNTED=1
                shift
                ;;
            --allow-missing-apks)
                allow_missing_apks=1
                shift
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

    if [[ -z "$image_path" || -z "$mount_dir" || -z "$overlays_dir" || -z "$apks_dir" ]]; then
        log_error "Required arguments: --image, --mount-dir, --overlays-dir, --apks-dir"
        usage >&2
        exit 1
    fi

    local required_overlay
    for required_overlay in \
        "$overlays_dir/debloat.list" \
        "$overlays_dir/build.prop.append" \
        "$overlays_dir/privapp-permissions-concorde.xml" \
        "$overlays_dir/rro-oxygen-theme/AndroidManifest.xml"; do
        if [[ ! -f "$required_overlay" ]]; then
            log_error "Missing required overlay file: '$required_overlay'"
            exit 1
        fi
    done

    if [[ "$dry_run" -eq 1 ]]; then
        log_info "[DRY-RUN] Validated mount_and_patch plan:"
        log_info "[DRY-RUN]   GSI Image     : $image_path"
        log_info "[DRY-RUN]   Mount Target  : $mount_dir"
        log_info "[DRY-RUN]   Overlays Dir  : $overlays_dir"
        log_info "[DRY-RUN]   APKs Dir      : $apks_dir"
        log_info "[DRY-RUN]   Headroom (+MB): $HEADROOM_MB"
        log_info "[DRY-RUN]   Priv-Apps     : ${PRIV_APPS[*]} -> system/priv-app/<App>/<App>.apk (0755/0644)"
        log_info "[DRY-RUN]   Product-Apps  : ${PRODUCT_APPS[*]} -> product/app/<App>/<App>.apk (0755/0644)"
        log_info "[DRY-RUN]   RRO Overlay   : product/overlay/ConcordeOxygenTheme/"
        exit 0
    fi

    if [[ ! -f "$image_path" ]]; then
        log_error "GSI image file does not exist: '$image_path'"
        exit 1
    fi

    local working_img="$image_path"
    if is_sparse_image "$image_path"; then
        if ! command -v simg2img >/dev/null 2>&1; then
            log_error "Image '$image_path' is Android sparse (0xED26FF3A), but 'simg2img' is not installed."
            exit 1
        fi
        working_img="${image_path%.img}.raw.img"
        log_info "Detected Android sparse image (0xED26FF3A); converting via simg2img -> $working_img"
        simg2img "$image_path" "$working_img"
    fi

    # Verify ext4 integrity & expand headroom (+512 MiB default)
    if command -v e2fsck >/dev/null 2>&1; then
        log_info "Checking ext4 filesystem before resize..."
        local fsck_rc=0
        e2fsck -fy "$working_img" >/dev/null 2>&1 || fsck_rc=$?
        if [[ "$fsck_rc" -ge 4 ]]; then
            log_error "e2fsck reported unrecoverable filesystem errors (exit code $fsck_rc)."
            exit 1
        fi
    fi

    if command -v resize2fs >/dev/null 2>&1; then
        local current_bytes
        current_bytes="$(wc -c < "$working_img" | tr -d '[:space:]')"
        local extra_bytes=$((HEADROOM_MB * 1024 * 1024))
        local target_bytes=$((current_bytes + extra_bytes))
        log_info "Expanding ext4 image headroom by ${HEADROOM_MB} MiB -> ${target_bytes} bytes"
        if command -v fallocate >/dev/null 2>&1; then
            if ! fallocate -l "$target_bytes" "$working_img" 2>/dev/null; then
                truncate -s "$target_bytes" "$working_img"
            fi
        else
            truncate -s "$target_bytes" "$working_img"
        fi
        resize2fs -f "$working_img" >/dev/null
    fi

    mkdir -p "$mount_dir"
    ACTIVE_MOUNT_DIR="$mount_dir"
    MOUNTED_LOOP=0

    if run_privileged mount -o loop,rw "$working_img" "$mount_dir" 2>/dev/null; then
        MOUNTED_LOOP=1
        log_info "Loop-mounted '$working_img' rw at '$mount_dir'."
    else
        log_warn "Loop-mount unavailable (rootless container); falling back to user-space ext4 extraction."
        if command -v debugfs >/dev/null 2>&1; then
            log_info "Extracting ext4 filesystem via debugfs rdump -> $mount_dir"
            debugfs -R "rdump / \"$mount_dir\"" "$working_img" >/dev/null 2>&1
        elif command -v 7z >/dev/null 2>&1; then
            log_info "Extracting ext4 filesystem via 7z -> $mount_dir"
            7z x -y -o"$mount_dir" "$working_img" >/dev/null
        else
            log_error "Neither loop-mount capability nor debugfs/7z rootless fallback is available."
            exit 1
        fi
    fi

    trap cleanup_mount EXIT

    if [[ "$MOUNTED_LOOP" -eq 1 && "$(id -u)" -ne 0 ]]; then
        # When mounted via passwordless sudo on CI runners, execute patching as root
        sudo -n bash "$0" \
            --internal-apply "$mount_dir" "$overlays_dir" "$apks_dir" "$bootanim_zip" "$allow_missing_apks"
    else
        apply_patches_to_rootfs "$mount_dir" "$overlays_dir" "$apks_dir" "$bootanim_zip" "$allow_missing_apks"
    fi

    sync
    log_info "ConcordeOS GSI patching complete at '$mount_dir'."
}

if [[ "${1:-}" == "--internal-apply" ]]; then
    shift
    apply_patches_to_rootfs "$1" "$2" "$3" "$4" "$5"
    exit 0
fi

main "$@"
