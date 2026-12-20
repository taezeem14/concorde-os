package com.concorde.os.protocol

import com.concorde.os.protocol.ConcordeControlMessage.FluidCloudEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/**
 * Priority rank for OxygenOS 16 Fluid Cloud Live Alerts (higher value preempts lower value):
 * `ROOT_PROMPT` > `FILE_DROP` > `OTA_DOWNLOAD` > `SCREEN_RECORD` > `TIMER` > `MEDIA_PLAYBACK` > `VM_STATUS`.
 */
fun FluidAlertCategory.priorityRank(): Int = when (this) {
    FluidAlertCategory.ROOT_PROMPT -> 70
    FluidAlertCategory.FILE_DROP -> 60
    FluidAlertCategory.OTA_DOWNLOAD -> 50
    FluidAlertCategory.SCREEN_RECORD -> 40
    FluidAlertCategory.TIMER -> 30
    FluidAlertCategory.MEDIA_PLAYBACK -> 20
    FluidAlertCategory.VM_STATUS -> 10
}

/**
 * Immutable snapshot of the Fluid Cloud capsule state across primary/secondary pill slots.
 */
@Serializable
data class FluidCloudSnapshot(
    val primaryAlert: FluidCloudEvent? = null,
    val secondaryAlert: FluidCloudEvent? = null,
    val queuedAlerts: List<FluidCloudEvent> = emptyList(),
    val expandedAlertId: String? = null,
) {
    val isExpanded: Boolean
        get() = primaryAlert != null && expandedAlertId == primaryAlert.alertId

    val totalActiveCount: Int
        get() = queuedAlerts.size

    val overflowCount: Int
        get() = (queuedAlerts.size - 2).coerceAtLeast(0)
}

/**
 * Deterministic, thread-safe priority state machine driving the OxygenOS 16 Fluid Cloud Live Alerts pill
 * in both `host-app` and `ConcordeSystemUI`.
 */
class FluidCloudStateMachine {
    private data class AlertRecord(
        val event: FluidCloudEvent,
        val sequenceOrder: Long,
    )

    private val lock = Any()
    private val activeRecords = LinkedHashMap<String, AlertRecord>()
    private var monotonicSequence: Long = 0L
    private var expandedAlertId: String? = null

    private val _state = MutableStateFlow(FluidCloudSnapshot())
    val state: StateFlow<FluidCloudSnapshot> = _state.asStateFlow()

    fun snapshot(): FluidCloudSnapshot = _state.value

    fun primaryAlert(): FluidCloudEvent? = _state.value.primaryAlert

    fun secondaryAlert(): FluidCloudEvent? = _state.value.secondaryAlert

    fun activeQueue(): List<FluidCloudEvent> = _state.value.queuedAlerts

    /**
     * Inserts or updates an active [FluidCloudEvent] (or removes it when `event.active == false`).
     */
    fun upsert(event: FluidCloudEvent): FluidCloudSnapshot = synchronized(lock) {
        if (!event.active) {
            return dismissLocked(event.alertId)
        }
        val normalized = event.copy(
            progress = event.progress?.coerceIn(0f, 1f),
        )
        val previousPrimaryId = computeSortedQueueLocked().firstOrNull()?.alertId
        monotonicSequence += 1L
        activeRecords[normalized.alertId] = AlertRecord(
            event = normalized,
            sequenceOrder = monotonicSequence,
        )

        val sorted = computeSortedQueueLocked()
        val newPrimaryId = sorted.firstOrNull()?.alertId
        if (expandedAlertId != null && expandedAlertId != newPrimaryId && previousPrimaryId != newPrimaryId) {
            // Higher-priority preemption collapses the previous expanded capsule cleanly.
            expandedAlertId = null
        }
        publishSnapshotLocked(sorted)
    }

    /**
     * Dismisses the alert matching [alertId].
     */
    fun dismiss(alertId: String): FluidCloudSnapshot = synchronized(lock) {
        dismissLocked(alertId)
    }

    /**
     * Toggles the expanded action sheet state of the current primary Fluid Cloud pill.
     */
    fun toggleExpand(): FluidCloudSnapshot = synchronized(lock) {
        val sorted = computeSortedQueueLocked()
        val primary = sorted.firstOrNull()
        expandedAlertId = when {
            primary == null -> null
            expandedAlertId == primary.alertId -> null
            else -> primary.alertId
        }
        publishSnapshotLocked(sorted)
    }

    /**
     * Explicitly expands or collapses the current primary Fluid Cloud pill.
     */
    fun setExpanded(expanded: Boolean): FluidCloudSnapshot = synchronized(lock) {
        val sorted = computeSortedQueueLocked()
        val primary = sorted.firstOrNull()
        expandedAlertId = if (expanded && primary != null) primary.alertId else null
        publishSnapshotLocked(sorted)
    }

    /**
     * Clears all active alerts and resets expansion state.
     */
    fun clearAll(): FluidCloudSnapshot = synchronized(lock) {
        activeRecords.clear()
        expandedAlertId = null
        publishSnapshotLocked(emptyList())
    }

    private fun dismissLocked(alertId: String): FluidCloudSnapshot {
        activeRecords.remove(alertId)
        if (expandedAlertId == alertId) {
            expandedAlertId = null
        }
        val sorted = computeSortedQueueLocked()
        if (expandedAlertId != null && sorted.firstOrNull()?.alertId != expandedAlertId) {
            expandedAlertId = null
        }
        return publishSnapshotLocked(sorted)
    }

    private fun computeSortedQueueLocked(): List<FluidCloudEvent> {
        return activeRecords.values
            .sortedWith(
                compareByDescending<AlertRecord> { it.event.category.priorityRank() }
                    .thenByDescending { it.sequenceOrder }
                    .thenBy { it.event.alertId },
            )
            .map { it.event }
    }

    private fun publishSnapshotLocked(sortedQueue: List<FluidCloudEvent>): FluidCloudSnapshot {
        val next = FluidCloudSnapshot(
            primaryAlert = sortedQueue.getOrNull(0),
            secondaryAlert = sortedQueue.getOrNull(1),
            queuedAlerts = sortedQueue,
            expandedAlertId = expandedAlertId,
        )
        _state.value = next
        return next
    }
}
