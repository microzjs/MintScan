package com.mint.scan

import com.mint.scan.data.local.PrivateStorageManager
import com.mint.scan.domain.collage.IdCardCollageEngine
import com.mint.scan.domain.model.A4LayoutMode
import com.mint.scan.domain.model.DocumentQuad
import com.mint.scan.domain.model.NormalizedPoint
import com.mint.scan.domain.model.PdfQualityPreset
import com.mint.scan.domain.model.ScanFilter
import com.mint.scan.domain.update.AppUpdateManager
import com.mint.scan.domain.vision.A4Restorer
import com.mint.scan.domain.watermark.WatermarkRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainCoreTest {

    @Test
    fun semVerComparisonHandlesBetaAndStable() {
        assertTrue(AppUpdateManager.isNewerVersion("v0.1.0-beta.2", "0.1.0-beta.1"))
        assertTrue(AppUpdateManager.isNewerVersion("v0.1.0", "0.1.0-beta.2"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.0.0", "0.1.0-beta.1"))
        assertTrue(AppUpdateManager.isNewerVersion("v1.0.1", "1.0.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(AppUpdateManager.isNewerVersion("v0.1.0-beta.1", "1.0.0"))
    }

    @Test
    fun trustedUpdateUrlRejectsHttpAndUntrustedHosts() {
        assertTrue(
            AppUpdateManager.isTrustedDownloadUrl(
                "https://github.com/microzjs/MintScan/releases/download/v1.0.0/MintScan-v1.0.0-arm64.apk"
            )
        )
        assertTrue(
            AppUpdateManager.isTrustedDownloadUrl(
                "https://ghfast.top/https://github.com/microzjs/MintScan/releases/download/v1.0.0/MintScan.apk"
            )
        )
        assertFalse(AppUpdateManager.isTrustedDownloadUrl("http://github.com/microzjs/MintScan/a.apk"))
        assertFalse(AppUpdateManager.isTrustedDownloadUrl("https://evil.example.com/fake.apk"))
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
    fun filenameSanitizerStripsUnsafeCharsAndTraversal() {
        val clean = PrivateStorageManager.sanitizeFilename("  ../../银行/合同:2026*01?.pdf  ")
        assertFalse(clean.contains("/"))
        assertFalse(clean.contains("\\"))
        assertFalse(clean.contains(":"))
        assertFalse(clean.contains("*"))
        assertFalse(clean.contains("?"))
        assertFalse(clean.startsWith("."))
    }

    @Test
    fun a4AndIdCardPhysicalProportionsMatch300Dpi() {
        // 300 DPI A4 = 2480 x 3508 (210mm x 297mm)
        assertEquals(2480, A4Restorer.A4_PORTRAIT_WIDTH)
        assertEquals(3508, A4Restorer.A4_PORTRAIT_HEIGHT)
        // 300 DPI 二代身份证 = 1011 x 638 (85.6mm x 54.0mm => ratio ~1.585)
        val ratio = IdCardCollageEngine.CARD_WIDTH_300DPI.toFloat() / IdCardCollageEngine.CARD_HEIGHT_300DPI.toFloat()
        assertEquals(85.6f / 54.0f, ratio, 0.01f)
    }

    @Test
    fun enumsAndWatermarkPresetsValid() {
        assertEquals(ScanFilter.COLOR_ENHANCED, ScanFilter.fromName("UNKNOWN"))
        assertEquals(A4LayoutMode.SMART_A4, A4LayoutMode.fromName("UNKNOWN"))
        assertTrue(WatermarkRenderer.presets.isNotEmpty())
        assertTrue(WatermarkRenderer.withTodayDate("仅限办理业务").contains("仅限办理业务"))
        assertTrue((PdfQualityPreset.UNDER_2MB.targetMaxBytes ?: 0L) < 2_000_000L)
    }
}
