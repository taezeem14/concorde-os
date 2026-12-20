package com.concorde.os.superuser.model

import com.concorde.os.protocol.ConcordeControlMessage.RootGrantRequest
import com.concorde.os.protocol.RootVerdict

data class AppRootPolicy(
    val packageName: String,
    val label: String,
    val uid: Int,
    val allowed: Boolean,
)

data class RootAuditEntry(
    val id: String,
    val uid: Int,
    val pid: Int,
    val packageName: String,
    val command: String,
    val verdict: RootVerdict,
    val timestampLabel: String,
)

data class OverlayModule(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val enabled: Boolean,
)

object SuperuserCatalog {
    const val MODULES_DIR: String = "/data/adb/concorde_modules"

    val defaultPolicies: List<AppRootPolicy> = listOf(
        AppRootPolicy("com.concorde.os.terminal", "ConcordeTerminal", 10142, allowed = true),
        AppRootPolicy("com.android.shell", "ADB Shell", 2000, allowed = true),
        AppRootPolicy("com.concorde.os.settings", "Concorde Settings", 1000, allowed = true),
        AppRootPolicy("org.chromium.chrome", "Guest Browser", 10188, allowed = false),
    )

    val defaultAuditLogs: List<RootAuditEntry> = listOf(
        RootAuditEntry(
            id = "log_1",
            uid = 10142,
            pid = 4812,
            packageName = "com.concorde.os.terminal",
            command = "id && uname -a",
            verdict = RootVerdict.ALLOW_ALWAYS,
            timestampLabel = "15:48:12",
        ),
        RootAuditEntry(
            id = "log_2",
            uid = 2000,
            pid = 5104,
            packageName = "com.android.shell",
            command = "mount -o remount,ro /system",
            verdict = RootVerdict.ALLOW_ONCE,
            timestampLabel = "15:51:04",
        ),
        RootAuditEntry(
            id = "log_3",
            uid = 10188,
            pid = 6029,
            packageName = "org.chromium.chrome",
            command = "cat /data/adb/concorde_modules",
            verdict = RootVerdict.DENY,
            timestampLabel = "15:53:40",
        ),
    )

    val defaultModules: List<OverlayModule> = listOf(
        OverlayModule(
            id = "oxygen16_props",
            name = "OxygenOS 16 Spoof Overlay",
            version = "v1.6.0",
            description = "Systemless resetprop identity layer for OnePlus 15 parity",
            enabled = true,
        ),
        OverlayModule(
            id = "concorde_hosts",
            name = "Concorde Local Resolver",
            version = "v1.2.1",
            description = "Injects host.concorde.local bridge loopback route",
            enabled = true,
        ),
        OverlayModule(
            id = "trinity_sched",
            name = "Trinity Scheduler Tune",
            version = "v2.0.0",
            description = "Low-latency frame pacing governor for 120 Hz surfaces",
            enabled = false,
        ),
    )

    val samplePendingRequest: RootGrantRequest = RootGrantRequest(
        requestId = "req_live_4812",
        uid = 10142,
        pid = 7218,
        packageName = "com.concorde.os.terminal",
        command = "concorde-sud --mount-overlay /data/adb/concorde_modules",
        timestampMs = System.currentTimeMillis(),
    )

    fun applyPolicyToggle(
        policies: List<AppRootPolicy>,
        packageName: String,
        allowed: Boolean,
        uid: Int = 0,
        label: String = packageName,
    ): List<AppRootPolicy> {
        var found = false
        val updated = policies.map { policy ->
            if (policy.packageName == packageName) {
                found = true
                policy.copy(allowed = allowed)
            } else {
                policy
            }
        }
        return if (found) {
            updated
        } else {
            updated + AppRootPolicy(
                packageName = packageName,
                label = label,
                uid = uid,
                allowed = allowed,
            )
        }
    }

    fun recordVerdict(
        logs: List<RootAuditEntry>,
        request: RootGrantRequest,
        verdict: RootVerdict,
        timestampLabel: String,
    ): List<RootAuditEntry> {
        val entry = RootAuditEntry(
            id = "log_${request.requestId}_${logs.size + 1}",
            uid = request.uid,
            pid = request.pid,
            packageName = request.packageName,
            command = request.command,
            verdict = verdict,
            timestampLabel = timestampLabel,
        )
        return listOf(entry) + logs
    }
}
