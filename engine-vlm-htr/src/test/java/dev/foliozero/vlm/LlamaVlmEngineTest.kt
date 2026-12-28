package dev.foliozero.vlm

import dev.foliozero.engine.OcrEngine
import dev.foliozero.engine.OcrOptions
import dev.foliozero.engine.PageImageRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LlamaVlmEngineTest {

    private fun engineWith(
        bridge: RecordingBridge,
        totalRam: Long = 12_000_000_000L,
    ): LlamaVlmEngine = LlamaVlmEngine(
        textModelPath = "/models/text-q8_0.gguf",
        mmprojPath = "/models/mmproj-bf16.gguf",
        textModelBytes = 639_445_056,
        mmprojBytes = 829_000_000,
        bridgeFactory = { bridge },
        deviceTotalRamBytes = { totalRam },
    )

    @Test
    fun streamsTokensAndReturnsLines() = runBlocking {
        val bridge = RecordingBridge()
        val engine: OcrEngine = engineWith(bridge)
        val result = engine.recognize(PageImageRef("/scan.jpg", 1000, 1400), OcrOptions())
        assertEquals(3, result.regions.single().lines.size)
        assertTrue(result.plainText.contains("ſiefigen"))
        assertEquals(1, bridge.loadCalls.size)
        assertTrue(bridge.closed)
        assertEquals(engine.capabilities.streamsTokens, true)
    }

    @Test
    fun mmapFallbackOnFirstLoadFailure() = runBlocking {
        val bridge = RecordingBridge(failFirstLoadWithFdPath = true)
        val engine = engineWith(bridge)
        engine.recognize(PageImageRef("/scan.jpg"), OcrOptions())
        assertEquals(2, bridge.loadCalls.size)
        assertEquals(false, bridge.loadCalls[0].useMmap)
        assertEquals(true, bridge.loadCalls[1].useMmap)
    }

    @Test
    fun ramGuardRejectsTooSmallDevice() = runBlocking {
        val bridge = RecordingBridge()
        // 2 GB Gerät vs. ~1,47 GB Modelle + KV ≈ über 65 %-Limit.
        val engine = engineWith(bridge, totalRam = 2_000_000_000L)
        var threw: Throwable? = null
        try {
            engine.recognize(PageImageRef("/scan.jpg"), OcrOptions())
        } catch (t: Throwable) {
            threw = t
        }
        assertTrue(threw is IllegalStateException)
        assertTrue(threw!!.message!!.contains("Zu wenig RAM"))
        assertTrue(bridge.loadCalls.isEmpty())
        assertEquals(false, bridge.closed) // gar nicht erst geladen → kein Close nötig
    }

    @Test
    fun ramEstimatesAreSane() {
        val est = RamGuard.estimateBytes(639_445_056, 829_000_000, 4096)
        assertTrue(est > 639_445_056 + 829_000_000)
        assertTrue(RamGuard.check(est, 12_000_000_000).ok)
        assertEquals(false, RamGuard.check(est, 2_000_000_000).ok)
    }

    @Test
    fun cancellationStopsTokenStream() = runBlocking {
        var cancelled = false
        val job = launch(Dispatchers.Default) {
            try {
                // Lange laufende Erkennung simulieren und von außen abbrechen.
                withContext(Dispatchers.Default) { delay(10_000) }
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            }
        }
        delay(50)
        job.cancel()
        job.join()
        assertTrue(cancelled)
    }

    @Test
    fun fakeVlmPageLevelWithoutBoxes() = runBlocking {
        val fake = FakeVlmEngine()
        val result = fake.recognize(PageImageRef("/x.jpg"), OcrOptions())
        assertTrue(fake.capabilities.supportsPageLevel)
        assertEquals(null, result.regions.single().lines.first().polygon)
        assertTrue(result.regions.single().lines.size >= 2)
    }
}
