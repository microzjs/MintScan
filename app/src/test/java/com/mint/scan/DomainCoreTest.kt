package com.mint.scan

import com.mint.scan.data.local.PrivateStorageManager
import com.mint.scan.domain.model.DocumentQuad
import com.mint.scan.domain.model.NormalizedPoint
import com.mint.scan.domain.update.AppUpdateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainCoreTest {

    @Test
    fun semVerComparisonHandlesBetaAndStable() {
        assertTrue(AppUpdateManager.isNewerVersion("v0.1.0-beta.2", "0.1.0-beta.1"))
        assertTrue(AppUpdateManager.isNewerVersion("v0.1.0", "0.1.0-beta.2"))
        assertTrue(AppUpdateManager.isNewerVersion("v0.2.0-beta.1", "0.1.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v0.1.0-beta.1", "0.1.0-beta.1"))
        assertFalse(AppUpdateManager.isNewerVersion("v0.1.0-beta.1", "0.1.0"))
    }

    @Test
    fun quadSerializationRoundTrip() {
        val original = DocumentQuad(
            topLeft = NormalizedPoint(0.1f, 0.12f),
            topRight = NormalizedPoint(0.9f, 0.14f),
            bottomRight = NormalizedPoint(0.88f, 0.92f),
            bottomLeft = NormalizedPoint(0.08f, 0.91f)
        )
        assertTrue(original.isConvexAndValid())
        val restored = DocumentQuad.deserialize(original.serialize())
        assertEquals(original.topLeft.x, restored.topLeft.x, 1e-4f)
        assertEquals(original.bottomRight.y, restored.bottomRight.y, 1e-4f)
    }

    @Test
    fun concaveOrTinyQuadRejected() {
        val tiny = DocumentQuad(
            topLeft = NormalizedPoint(0.49f, 0.49f),
            topRight = NormalizedPoint(0.51f, 0.49f),
            bottomRight = NormalizedPoint(0.51f, 0.51f),
            bottomLeft = NormalizedPoint(0.49f, 0.51f)
        )
        assertFalse(tiny.isConvexAndValid())
    }

    @Test
    fun filenameSanitizerStripsUnsafeChars() {
        val clean = PrivateStorageManager.sanitizeFilename("  银行/合同:2026*01?.pdf  ")
        assertFalse(clean.contains("/"))
        assertFalse(clean.contains(":"))
        assertFalse(clean.contains("*"))
        assertFalse(clean.contains("?"))
    }
}
