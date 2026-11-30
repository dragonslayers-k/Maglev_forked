package com.maglev.engine.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YtdlpRuntimePackageCatalogTest {
    @Test
    fun catalogUsesOfficialHelperPackageIdsAndPayloadNames() {
        val specs = YtdlpRuntimePackageCatalog.specs.associateBy { it.id }
        assertEquals(5, specs.size)
        assertEquals("com.deniscerri.ytdl.python", specs["python"]?.packageName)
        assertEquals("com.deniscerri.ytdl.ffmpeg", specs["ffmpeg"]?.packageName)
        assertEquals("com.deniscerri.ytdl.nodejs", specs["nodejs"]?.packageName)
        assertEquals("com.deniscerri.ytdl.deno", specs["deno"]?.packageName)
        assertEquals("com.deniscerri.ytdl.aria2c", specs["aria2c"]?.packageName)
        assertEquals("python", specs["python"]?.executable)
        assertEquals("node", specs["nodejs"]?.executable)
        assertTrue(specs["python"]?.requiredForParity == true)
        assertTrue(specs["nodejs"]?.requiredForParity == false)
    }
}
