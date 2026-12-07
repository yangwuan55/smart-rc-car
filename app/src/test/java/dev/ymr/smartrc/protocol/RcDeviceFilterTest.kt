package dev.ymr.smartrc.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RcDeviceFilterTest {

    @Test
    fun `jimny and rubicon and bootloader are accepted`() {
        assertTrue(RcDeviceFilter.isCompatible("AJ1-SN44388"))
        assertTrue(RcDeviceFilter.isCompatible("AJ2-SN44388"))
        assertTrue(RcDeviceFilter.isCompatible("AJ-SN44388"))
        assertTrue(RcDeviceFilter.isCompatible("AR1-SN44388"))
        assertTrue(RcDeviceFilter.isCompatible("AR-SN44388"))
        assertTrue(RcDeviceFilter.isCompatible("DfuTarg"))
    }

    @Test
    fun `unnamed advertisements are rejected`() {
        // This is the exact case that produced the "Unknown device" rows.
        assertFalse(RcDeviceFilter.isCompatible(null))
        assertFalse(RcDeviceFilter.isCompatible(""))
        assertFalse(RcDeviceFilter.isCompatible("   "))
    }

    @Test
    fun `unrelated devices are rejected`() {
        assertFalse(RcDeviceFilter.isCompatible("Unknown device"))
        assertFalse(RcDeviceFilter.isCompatible("Mi Band 7"))
        assertFalse(RcDeviceFilter.isCompatible("AirPods Pro"))
        assertFalse(RcDeviceFilter.isCompatible("Galaxy Buds"))
        // Prefix must be at the start, not anywhere in the name.
        assertFalse(RcDeviceFilter.isCompatible("MyAJ1"))
    }

    @Test
    fun `jimny names are rewritten`() {
        assertEquals("Jimny 绿色 SN44388", RcDeviceFilter.displayName("AJ1-SN44388"))
        assertEquals("Jimny 黑色 SN44388", RcDeviceFilter.displayName("AJ2-SN44388"))
        assertEquals("Jimny SN44388", RcDeviceFilter.displayName("AJ-SN44388"))
    }

    @Test
    fun `rubicon names are rewritten`() {
        assertEquals("Rubicon 黑色 SN44388", RcDeviceFilter.displayName("AR1-SN44388"))
        assertEquals("Rubicon SN44388", RcDeviceFilter.displayName("AR-SN44388"))
    }

    @Test
    fun `bootloader name is shown verbatim`() {
        assertEquals("DfuTarg", RcDeviceFilter.displayName("DfuTarg"))
    }

    @Test
    fun `missing serial does not leave a dangling separator`() {
        assertEquals("Jimny 绿色", RcDeviceFilter.displayName("AJ1"))
    }

    @Test
    fun `bare two-letter prefix stays verbatim`() {
        // Only the documented model prefixes are rewritten; a plain "AJ" matches
        // none of them and is therefore passed through unchanged.
        assertEquals("AJ", RcDeviceFilter.displayName("AJ"))
    }
}
