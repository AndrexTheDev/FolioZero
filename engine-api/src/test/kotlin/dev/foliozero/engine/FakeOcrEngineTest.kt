package dev.foliozero.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeOcrEngineTest {

    @Test
    fun recognizesFixtureLinesWithBoxesAndProgress() = runBlocking {
        val engine = FakeOcrEngine()
        val result = engine.recognize(PageImageRef("x.jpg", 1000, 1400), OcrOptions())
        assertEquals(FakeOcrEngine.DEFAULT_LINES.size, result.regions.single().lines.size)
        assertTrue(result.plainText.contains("ſiefigen"))
        assertTrue(result.regions.single().lines.first().words.isNotEmpty())
        assertEquals(0.95f, result.regions.single().lines.first().confidence)
    }

    @Test
    fun cancellationIsPropagatedNotSwallowed() = runBlocking {
        val engine = FakeOcrEngine(perLineDelayMs = 5_000)
        var cancelled = false
        val job = launch {
            try {
                engine.recognize(PageImageRef("x.jpg"), OcrOptions())
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            }
        }
        kotlinx.coroutines.delay(50)
        job.cancel()
        job.join()
        assertTrue(cancelled)
    }

    @Test
    fun progressEventsAreEmitted() = runBlocking {
        val engine = FakeOcrEngine()
        val events = mutableListOf<EngineProgress>()
        val collectJob = launch { engine.progress().collect { events += it } }
        val results = coroutineScope {
            val deferred = async { engine.recognize(PageImageRef("x.jpg"), OcrOptions()) }
            awaitAll(deferred)
        }
        kotlinx.coroutines.delay(20)
        collectJob.cancel()
        assertTrue(results.isNotEmpty())
        assertTrue(events.any { it is EngineProgress.Done })
        assertTrue(events.filterIsInstance<EngineProgress.Token>().isNotEmpty())
    }

    @Test
    fun capabilitiesAdvertiseBoxes() {
        val caps = FakeOcrEngine().capabilities
        assertTrue(caps.supportsLineBoxes && caps.supportsWordConfidence)
    }
}
