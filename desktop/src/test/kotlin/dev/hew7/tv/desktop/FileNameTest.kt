package dev.hew7.tv.desktop

import dev.hew7.tv.record.FileRecorder
import kotlin.test.Test
import kotlin.test.assertEquals

class FileNameTest {
    @Test
    fun windowsDeviceNamesGetAPrefix() {
        assertEquals("_CON", FileRecorder.clean("CON"))
        assertEquals("_nul - News", FileRecorder.clean("nul - News"))
        assertEquals("_Com1.part", FileRecorder.clean("Com1.part"))
    }

    @Test
    fun ordinaryNamesStayAsTheyAre() {
        assertEquals("Console Wars", FileRecorder.clean("Console Wars"))
        assertEquals("Auxiliary - Film", FileRecorder.clean("Auxiliary - Film"))
        assertEquals("News at 10", FileRecorder.clean("News / at 10"))
    }
}
