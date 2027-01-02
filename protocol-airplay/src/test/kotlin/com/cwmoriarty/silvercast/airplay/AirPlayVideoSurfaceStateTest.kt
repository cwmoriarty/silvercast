package com.cwmoriarty.silvercast.airplay

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AirPlayVideoSurfaceStateTest {

    @Test
    fun `buffers codec config NAL units until surface attaches and replays them`() {
        val state = VideoDecoderBufferState()
        val sps = byteArrayOf(0, 0, 0, 1, 0x67, 0x42)
        val idr = byteArrayOf(0, 0, 0, 1, 0x65, 0x01)

        assertFalse(state.isSurfaceAttached)
        state.recordNal(sps, isCodecConfig = true)
        state.recordNal(idr, isCodecConfig = false)

        val replay = state.onSurfaceAttached()
        assertTrue(state.isSurfaceAttached)
        assertEquals(1, replay.size)
        assertArrayEquals(sps, replay[0])
    }

    @Test
    fun `detaching surface marks detached while preserving cached codec config for resume`() {
        val state = VideoDecoderBufferState()
        val sps = byteArrayOf(0, 0, 0, 1, 0x67, 0x42)

        state.recordNal(sps, isCodecConfig = true)
        state.onSurfaceAttached()
        state.onSurfaceDetached()
        assertFalse(state.isSurfaceAttached)

        val replayOnResume = state.onSurfaceAttached()
        assertEquals(1, replayOnResume.size)
        assertArrayEquals(sps, replayOnResume[0])
    }

    @Test
    fun `reset clears cached codec config`() {
        val state = VideoDecoderBufferState()
        state.recordNal(byteArrayOf(0, 0, 0, 1, 0x67), isCodecConfig = true)
        state.reset()
        assertTrue(state.onSurfaceAttached().isEmpty())
    }
}
