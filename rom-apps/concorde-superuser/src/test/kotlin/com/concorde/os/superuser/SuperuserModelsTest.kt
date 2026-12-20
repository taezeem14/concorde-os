package com.concorde.os.superuser

import com.concorde.os.protocol.RootVerdict
import com.concorde.os.superuser.model.SuperuserCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SuperuserModelsTest {
    @Test
    fun policyToggleUpdatesTargetPackage() {
        val updated = SuperuserCatalog.applyPolicyToggle(
            SuperuserCatalog.defaultPolicies,
            "com.concorde.os.terminal",
            allowed = false,
        )
        val term = updated.first { it.packageName == "com.concorde.os.terminal" }
        assertFalse(term.allowed)
    }

    @Test
    fun recordVerdictPrependsAuditEntry() {
        val next = SuperuserCatalog.recordVerdict(
            SuperuserCatalog.defaultAuditLogs,
            SuperuserCatalog.samplePendingRequest,
            RootVerdict.ALLOW_ONCE,
            "16:00:00",
        )
        assertEquals(SuperuserCatalog.defaultAuditLogs.size + 1, next.size)
        assertEquals(RootVerdict.ALLOW_ONCE, next.first().verdict)
    }
}
