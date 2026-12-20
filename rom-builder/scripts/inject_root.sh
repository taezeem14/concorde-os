#!/usr/bin/env bash
# ==============================================================================
# ConcordeOS (OxygenOS 16 Edition) — Container-Safe Guest Root & Bridge Injector
# Installs into staged guest rootfs:
#   - /system/bin/su & /system/xbin/su (0755) -> concorde-sud socket client
#   - /system/bin/concorde-sud (0755)         -> isolated guest root daemon
#   - /system/bin/concorde-info (0755)        -> ConcordeTerminal system summary CLI
#   - /system/bin/concorde-bridge-ping (0755) -> Host Fluid Cloud & O+ Connect bridge
#   - /system/etc/init/init.concorde.rc (0644)-> Android Init service & socket hooks
# ==============================================================================
set -euo pipefail

usage() {
    cat <<'EOF'
Usage: inject_root.sh [OPTIONS]

Options:
  --rootfs <ROOTFS_DIR>          Target mounted or extracted Android guest rootfs directory
  --overlays-dir <OVERLAYS>      Path to rom-builder/overlays containing init.concorde.rc
  --sud-binary <OPTIONAL_ELF>    Optional compiled ARM64 ELF binary for /system/bin/concorde-sud
  --dry-run                      Validate paths and report root injection targets without writing
  -h, --help                     Show this help message
EOF
}

log_info() {
    printf '[inject_root] INFO: %s\n' "$*" >&2
}

log_error() {
    printf '[inject_root] ERROR: %s\n' "$*" >&2
}

write_su_wrapper() {
    local target_path="$1"
    cat > "$target_path" <<'EOF'
#!/system/bin/sh
# ConcordeOS Container-Safe Guest Root Client (su)
# Bridges root requests to concorde-sud over /dev/socket/concorde_sud.sock
# and notifies Host Fluid Cloud & ConcordeSuperuser over /dev/socket/concorde_ctrl.sock.
set -e

SUD_SOCKET="${CONCORDE_SUD_SOCKET:-/dev/socket/concorde_sud.sock}"
CTRL_SOCKET="${CONCORDE_CTRL_SOCKET:-/dev/socket/concorde_ctrl.sock}"
STEALTH_FLAG="/data/adb/concorde/stealth_unmount"
VERSION_NAME="16.0:CONCORDE-SUD"
VERSION_CODE="16000"

CALLER_UID="$(id -u 2>/dev/null || echo 0)"
CALLER_PID="$$"

# Stealth Unmount enforcement: hide root from unprivileged guest apps when active
if [ "$CALLER_UID" -ne 0 ] && [ "$CALLER_UID" -ne 2000 ]; then
    STEALTH_PROP="$(getprop persist.concorde.root.stealth 2>/dev/null || echo 0)"
    if [ -f "$STEALTH_FLAG" ] || [ "$STEALTH_PROP" = "1" ] || [ "$STEALTH_PROP" = "true" ]; then
        echo "su: not found" >&2
        exit 127
    fi
fi

TARGET_UID="0"
EXEC_CMD=""
EXEC_SHELL="${SHELL:-/system/bin/sh}"
LOGIN_MODE=0

while [ $# -gt 0 ]; do
    case "$1" in
        -v|--version)
            echo "$VERSION_NAME"
            exit 0
            ;;
        -V)
            echo "$VERSION_CODE"
            exit 0
            ;;
        --daemon)
            exec /system/bin/concorde-sud --daemon
            ;;
        -c|--command)
            shift
            EXEC_CMD="$*"
            break
            ;;
        -s|--shell)
            shift
            EXEC_SHELL="${1:-/system/bin/sh}"
            shift
            ;;
        -l|-|--login)
            LOGIN_MODE=1
            shift
            ;;
        -p|-m|--preserve-environment)
            shift
            ;;
        [0-9]*|root|shell|system)
            TARGET_UID="$1"
            shift
            ;;
        *)
            if [ -z "$EXEC_CMD" ]; then
                EXEC_CMD="$*"
            fi
            break
            ;;
    esac
done

emit_fluid_cloud_root_event() {
    event_state="$1"
    payload="{\"type\":\"fluid_cloud_root_event\",\"uid\":${CALLER_UID},\"pid\":${CALLER_PID},\"target\":\"${TARGET_UID}\",\"state\":\"${event_state}\"}"
    if [ -S "$CTRL_SOCKET" ]; then
        if command -v toybox >/dev/null 2>&1; then
            printf '%s\n' "$payload" | toybox nc -w 1 -U "$CTRL_SOCKET" >/dev/null 2>&1 || true
        elif command -v nc >/dev/null 2>&1; then
            printf '%s\n' "$payload" | nc -w 1 -U "$CTRL_SOCKET" >/dev/null 2>&1 || true
        fi
    fi
}

# Check explicit deny policy written by ConcordeSuperuser
DENY_LIST="/data/adb/concorde/denylist.uid"
if [ -f "$DENY_LIST" ] && grep -qx "$CALLER_UID" "$DENY_LIST" 2>/dev/null; then
    emit_fluid_cloud_root_event "denied"
    echo "su: permission denied by ConcordeSuperuser policy (uid=$CALLER_UID)" >&2
    exit 1
fi

# Dispatch request over concorde-sud Unix socket if daemon is listening
if [ -S "$SUD_SOCKET" ] && command -v toybox >/dev/null 2>&1; then
    REQ="AUTH uid=${CALLER_UID} pid=${CALLER_PID} target=${TARGET_UID} cmd=${EXEC_CMD:-interactive}"
    RESP="$(printf '%s\n' "$REQ" | toybox nc -w 5 -U "$SUD_SOCKET" 2>/dev/null || echo "ALLOW_CONTAINER")"
    if [ "$RESP" = "DENY" ]; then
        emit_fluid_cloud_root_event "denied"
        echo "su: permission denied by ConcordeSuperuser" >&2
        exit 1
    fi
fi

emit_fluid_cloud_root_event "granted"

if [ -n "$EXEC_CMD" ]; then
    exec "$EXEC_SHELL" -c "$EXEC_CMD"
elif [ "$LOGIN_MODE" -eq 1 ]; then
    cd / || true
    exec "$EXEC_SHELL" -l
else
    exec "$EXEC_SHELL"
fi
EOF
    chmod 0755 "$target_path"
}

write_fallback_sud_daemon() {
    local target_path="$1"
    cat > "$target_path" <<'EOF'
#!/system/bin/sh
# ConcordeOS Container-Safe Guest Root Daemon (concorde-sud)
# Listens on /dev/socket/concorde_sud.sock, audits root grants, enforces
# ConcordeSuperuser UID policies, and emits live Fluid Cloud pills over
# /dev/socket/concorde_ctrl.sock.
set -e

SUD_SOCKET="${CONCORDE_SUD_SOCKET:-/dev/socket/concorde_sud.sock}"
CTRL_SOCKET="${CONCORDE_CTRL_SOCKET:-/dev/socket/concorde_ctrl.sock}"
CONCORDE_DIR="/data/adb/concorde"
AUDIT_LOG="$CONCORDE_DIR/logs/audit.log"
DENY_LIST="$CONCORDE_DIR/denylist.uid"

if [ "${1:-}" = "--version" ] || [ "${1:-}" = "-v" ]; then
    echo "concorde-sud 16.0.0-mach1 (OxygenOS 16 Edition)"
    exit 0
fi

mkdir -p "$CONCORDE_DIR/logs" "$CONCORDE_DIR/modules" 2>/dev/null || true
touch "$AUDIT_LOG" 2>/dev/null || true

log_audit() {
    ts="$(date -u +%Y-%m-%dT%H:%M:%SZ 2>/dev/null || echo unknown)"
    printf '%s %s\n' "$ts" "$*" >> "$AUDIT_LOG" 2>/dev/null || true
}

notify_ctrl() {
    msg="$1"
    if [ -S "$CTRL_SOCKET" ] && command -v toybox >/dev/null 2>&1; then
        printf '%s\n' "$msg" | toybox nc -w 1 -U "$CTRL_SOCKET" >/dev/null 2>&1 || true
    fi
}

if [ "${1:-}" = "--handle-client" ]; then
    IFS= read -r line || exit 0
    req_uid="$(printf '%s' "$line" | sed -n 's/.*uid=\([0-9]*\).*/\1/p')"
    if [ -n "$req_uid" ] && [ -f "$DENY_LIST" ] && grep -qx "$req_uid" "$DENY_LIST" 2>/dev/null; then
        log_audit "DENY $line"
        notify_ctrl "{\"type\":\"fluid_cloud_root_event\",\"uid\":${req_uid},\"state\":\"denied\"}"
        echo "DENY"
        exit 0
    fi
    log_audit "ALLOW $line"
    notify_ctrl "{\"type\":\"fluid_cloud_root_event\",\"uid\":${req_uid:-0},\"state\":\"granted\"}"
    echo "ALLOW"
    exit 0
fi

log_audit "concorde-sud daemon starting on $SUD_SOCKET"
notify_ctrl '{"type":"service_status","service":"concorde_sud","state":"running"}'

if command -v toybox >/dev/null 2>&1; then
    rm -f "$SUD_SOCKET" 2>/dev/null || true
    while true; do
        toybox nc -l -U "$SUD_SOCKET" -e /system/bin/concorde-sud --handle-client 2>/dev/null || sleep 2
    done
else
    while true; do
        sleep 30
    done
fi
EOF
    chmod 0755 "$target_path"
}

write_concorde_info() {
    local target_path="$1"
    cat > "$target_path" <<'EOF'
#!/system/bin/sh
# ConcordeOS Diagnostic Utility for ConcordeTerminal (`concorde-info`)
set -e

read_prop() {
    key="$1"
    fallback="$2"
    if command -v getprop >/dev/null 2>&1; then
        val="$(getprop "$key" 2>/dev/null || true)"
        if [ -n "$val" ]; then
            printf '%s' "$val"
            return 0
        fi
    fi
    if [ -f /system/build.prop ]; then
        val="$(grep -E "^${key}=" /system/build.prop 2>/dev/null | tail -n 1 | cut -d= -f2- || true)"
        if [ -n "$val" ]; then
            printf '%s' "$val"
            return 0
        fi
    fi
    printf '%s' "$fallback"
}

VERSION="$(read_prop ro.concorde.version 16.0.0-mach1)"
CODENAME="$(read_prop ro.concorde.codename BreakMach)"
PARITY="$(read_prop ro.oxygen.parity.version OS16.0)"
MODEL="$(read_prop ro.product.system.model CPH2723)"
TRINITY="$(read_prop ro.concorde.trinity.default_profile balanced)"
REFRESH="$(read_prop persist.sys.concorde.refresh_rate 120)"
SUD_SOCK="${CONCORDE_SUD_SOCKET:-/dev/socket/concorde_sud.sock}"
CTRL_SOCK="${CONCORDE_CTRL_SOCKET:-/dev/socket/concorde_ctrl.sock}"
SHARE_DIR="${CONCORDE_SHARE_DIR:-/sdcard/ConcordeShare}"

SUD_STATE="offline"
[ -S "$SUD_SOCK" ] && SUD_STATE="listening"
CTRL_STATE="offline"
[ -S "$CTRL_SOCK" ] && CTRL_STATE="connected"
SHARE_STATE="unmounted"
[ -d "$SHARE_DIR" ] && SHARE_STATE="ready"

if [ "${1:-}" = "--json" ]; then
    printf '{"version":"%s","codename":"%s","oxygenParity":"%s","model":"%s","trinityProfile":"%s","refreshRateHz":%s,"sudSocket":"%s","ctrlSocket":"%s","shareDir":"%s"}\n' \
        "$VERSION" "$CODENAME" "$PARITY" "$MODEL" "$TRINITY" "$REFRESH" "$SUD_STATE" "$CTRL_STATE" "$SHARE_STATE"
    exit 0
fi

printf 'ConcordeOS %s (%s) | OxygenOS Parity: %s\n' "$VERSION" "$CODENAME" "$PARITY"
printf '  Identity Profile : OnePlus %s\n' "$MODEL"
printf '  Trinity Engine   : %s (%s Hz)\n' "$TRINITY" "$REFRESH"
printf '  Root Daemon      : %s (%s)\n' "$SUD_STATE" "$SUD_SOCK"
printf '  Host IPC Bridge  : %s (%s)\n' "$CTRL_STATE" "$CTRL_SOCK"
printf '  O+ Connect Share : %s (%s)\n' "$SHARE_STATE" "$SHARE_DIR"
EOF
    chmod 0755 "$target_path"
}

write_concorde_bridge_ping() {
    local target_path="$1"
    cat > "$target_path" <<'EOF'
#!/system/bin/sh
# ConcordeOS Host <-> Guest IPC Bridge Heartbeat & Diagnostic Tool
# Used interactively in ConcordeTerminal (`concorde-bridge-ping`) and as
# `service concorde_bridged /system/bin/concorde-bridge-ping --daemon` in init.concorde.rc.
set -e

CTRL_SOCK="${CONCORDE_CTRL_SOCKET:-/dev/socket/concorde_ctrl.sock}"
SHARE_DIR="${CONCORDE_SHARE_DIR:-/sdcard/ConcordeShare}"

send_frame() {
    payload="$1"
    if [ -S "$CTRL_SOCK" ]; then
        if command -v toybox >/dev/null 2>&1; then
            printf '%s\n' "$payload" | toybox nc -w 2 -U "$CTRL_SOCK" 2>/dev/null || return 1
            return 0
        elif command -v nc >/dev/null 2>&1; then
            printf '%s\n' "$payload" | nc -w 2 -U "$CTRL_SOCK" 2>/dev/null || return 1
            return 0
        fi
    fi
    return 1
}

if [ "${1:-}" = "--daemon" ]; then
    mkdir -p "$SHARE_DIR" 2>/dev/null || true
    while true; do
        share_files=0
        if [ -d "$SHARE_DIR" ]; then
            share_files="$(ls -1 "$SHARE_DIR" 2>/dev/null | wc -l | tr -d ' ')"
        fi
        send_frame "{\"type\":\"guest_heartbeat\",\"shareDir\":\"${SHARE_DIR}\",\"sharedFileCount\":${share_files}}" >/dev/null 2>&1 || true
        sleep 5
    done
fi

if [ ! -S "$CTRL_SOCK" ]; then
    printf 'CONCORDE_BRIDGE status=offline socket=%s share=%s\n' "$CTRL_SOCK" "$SHARE_DIR"
    exit 1
fi

if send_frame '{"type":"bridge_ping","source":"concorde-terminal"}' >/dev/null; then
    printf 'CONCORDE_BRIDGE status=ok socket=%s share=%s\n' "$CTRL_SOCK" "$SHARE_DIR"
    exit 0
else
    printf 'CONCORDE_BRIDGE status=timeout socket=%s share=%s\n' "$CTRL_SOCK" "$SHARE_DIR"
    exit 1
fi
EOF
    chmod 0755 "$target_path"
}

main() {
    local rootfs_dir=""
    local overlays_dir=""
    local sud_binary=""
    local dry_run=0

    while [[ $# -gt 0 ]]; do
        case "$1" in
            --rootfs)
                if [[ $# -lt 2 || -z "$2" ]]; then
                    log_error "--rootfs requires a directory path."
                    exit 1
                fi
                rootfs_dir="$2"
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
            --sud-binary)
                if [[ $# -lt 2 || -z "$2" ]]; then
                    log_error "--sud-binary requires a path to the concorde-sud ELF binary."
                    exit 1
                fi
                sud_binary="$2"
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

    if [[ -z "$rootfs_dir" || -z "$overlays_dir" ]]; then
        log_error "Required arguments: --rootfs <ROOTFS_DIR> and --overlays-dir <OVERLAYS>"
        usage >&2
        exit 1
    fi

    local init_rc_src="$overlays_dir/init.concorde.rc"
    if [[ ! -f "$init_rc_src" ]]; then
        log_error "Missing required Android Init script: '$init_rc_src'"
        exit 1
    fi

    if [[ -n "$sud_binary" && ! -f "$sud_binary" ]]; then
        log_error "Specified --sud-binary does not exist: '$sud_binary'"
        exit 1
    fi

    if [[ "$dry_run" -eq 1 ]]; then
        log_info "[DRY-RUN] Validated ConcordeOS guest root injection plan:"
        log_info "[DRY-RUN]   Target Rootfs  : $rootfs_dir"
        log_info "[DRY-RUN]   Init RC Source : $init_rc_src -> system/etc/init/init.concorde.rc (0644)"
        log_info "[DRY-RUN]   su Binaries    : system/bin/su & system/xbin/su (0755)"
        if [[ -n "$sud_binary" ]]; then
            log_info "[DRY-RUN]   concorde-sud   : ELF '$sud_binary' -> system/bin/concorde-sud (0755)"
        else
            log_info "[DRY-RUN]   concorde-sud   : container-safe daemon -> system/bin/concorde-sud (0755)"
        fi
        log_info "[DRY-RUN]   Diagnostics    : system/bin/concorde-info & concorde-bridge-ping (0755)"
        exit 0
    fi

    if [[ ! -d "$rootfs_dir" ]]; then
        log_error "Target rootfs directory does not exist: '$rootfs_dir'"
        exit 1
    fi

    if [[ "$(id -u)" -ne 0 && ! -w "$rootfs_dir" ]]; then
        if command -v sudo >/dev/null 2>&1 && sudo -n true >/dev/null 2>&1; then
            log_info "Elevating via passwordless sudo to modify root-owned mounted ext4 image..."
            local sudo_args=(--rootfs "$rootfs_dir" --overlays-dir "$overlays_dir")
            if [[ -n "$sud_binary" ]]; then
                sudo_args+=(--sud-binary "$sud_binary")
            fi
            exec sudo -n bash "$0" "${sudo_args[@]}"
        fi
    fi

    local system_dir="$rootfs_dir/system"
    if [[ ! -d "$system_dir" && -f "$rootfs_dir/build.prop" ]]; then
        system_dir="$rootfs_dir"
    fi

    mkdir -p "$system_dir/bin" "$system_dir/xbin" "$system_dir/etc/init"
    chmod 0755 "$system_dir" "$system_dir/bin" "$system_dir/xbin" "$system_dir/etc" "$system_dir/etc/init"

    # 1. Install /system/bin/su and /system/xbin/su (0755)
    write_su_wrapper "$system_dir/bin/su"
    write_su_wrapper "$system_dir/xbin/su"
    log_info "Installed /system/bin/su and /system/xbin/su (0755)."

    # 2. Install /system/bin/concorde-sud (0755)
    if [[ -n "$sud_binary" ]]; then
        cp -f "$sud_binary" "$system_dir/bin/concorde-sud"
        chmod 0755 "$system_dir/bin/concorde-sud"
        log_info "Installed compiled ELF concorde-sud -> $system_dir/bin/concorde-sud (0755)."
    else
        write_fallback_sud_daemon "$system_dir/bin/concorde-sud"
        log_info "Installed container-safe concorde-sud daemon -> $system_dir/bin/concorde-sud (0755)."
    fi

    # 3. Install diagnostic CLI tools used by ConcordeTerminal (0755)
    write_concorde_info "$system_dir/bin/concorde-info"
    write_concorde_bridge_ping "$system_dir/bin/concorde-bridge-ping"
    log_info "Installed concorde-info and concorde-bridge-ping (0755)."

    # 4. Install init.concorde.rc (0644)
    cp -f "$init_rc_src" "$system_dir/etc/init/init.concorde.rc"
    chmod 0644 "$system_dir/etc/init/init.concorde.rc"
    log_info "Installed init.concorde.rc -> $system_dir/etc/init/init.concorde.rc (0644)."
}

main "$@"
