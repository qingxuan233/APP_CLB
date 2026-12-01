package com.teaching.magnetplayer.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MockEngineTest {

    @Test
    fun simulatesLifecycleAndSpeedLimit() = runBlocking {
        val engine = MockEngine()
        assertTrue(engine.init())

        val meta = engine.resolveTorrent("/tmp/demo.torrent")
        assertEquals(4, meta.files.size)

        val id = engine.addTorrent("/tmp/demo.torrent", "/tmp", intArrayOf(0))
        assertTrue(id > 0)

        engine.setSpeedLimit(512)
        val snap = engine.snapshot(id)
        assertTrue(snap.speed <= 512L * 1024L + 1024L)

        engine.pause(id)
        assertEquals(TaskState.STOPPED, engine.snapshot(id).state)

        engine.resume(id)
        assertEquals(TaskState.RUNNING, engine.snapshot(id).state)

        engine.injectFailure(id, 404)
        val errSnap = engine.snapshot(id)
        assertEquals(TaskState.FAILED, errSnap.state)
        assertEquals(404, errSnap.errorCode)
    }
}
