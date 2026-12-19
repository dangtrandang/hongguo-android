package com.hongguo.android.screentranslate

import android.app.Activity
import com.hongguo.android.subtitle.SubtitleSettings
import com.hongguo.subengine.translation.TranslationApiFormat
import com.hongguo.subengine.translation.TranslationProvider
import com.hongguo.subengine.translation.TranslationProviderConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenTranslateCoreTest {
    @get:Rule val tempFolder = TemporaryFolder()

    private class FakeScanner(
        var nodes: List<ScannedNode> = emptyList(),
        override val isSupported: Boolean = true,
        override val unsupportedReason: String? = null,
    ) : ScreenScanner {
        var scanCalls = 0
        override fun scan(activity: Activity): List<ScannedNode> {
            scanCalls++
            return nodes
        }
    }

    private class FakeProvider(
        private val respond: suspend (String) -> String,
    ) : TranslationProvider {
        override val format: TranslationApiFormat = TranslationApiFormat.OPENAI_COMPATIBLE
        var calls = 0
        var lastUserPrompt: String? = null
        var cancellations = 0
        override suspend fun completeJson(
            config: TranslationProviderConfig,
            systemPrompt: String,
            userPrompt: String,
        ): String {
            calls++
            lastUserPrompt = userPrompt
            return try {
                respond(userPrompt)
            } catch (e: CancellationException) {
                cancellations++
                throw e
            }
        }
    }

    private fun configuredSettings(model: String = "gpt-4o-mini") = SubtitleSettings(
        llmProviderId = "openai",
        llmFormat = TranslationApiFormat.OPENAI_COMPATIBLE,
        llmBaseUrl = "https://api.openai.com/v1",
        llmApiKey = "sk-test-key",
        llmModel = model,
    )

    @Test fun nodeFilterDropsInvisibleNonCjkTinyAndExactDuplicatesButKeepsDifferentBounds() {
        val nodes = listOf(
            ScannedNode("1", "动作", RectPx(10, 100, 90, 140), visibleToUser = true),
            ScannedNode("2", "动作", RectPx(10, 100, 90, 140), visibleToUser = true), // exact duplicate
            ScannedNode("3", "动作", RectPx(10, 200, 90, 240), visibleToUser = true), // same text, new bounds
            ScannedNode("4", "Hidden 中文", RectPx(10, 300, 120, 340), visibleToUser = false),
            ScannedNode("5", "Trang chủ", RectPx(10, 400, 120, 440), visibleToUser = true), // no CJK
            ScannedNode("6", "小", RectPx(10, 500, 14, 540), visibleToUser = true), // too narrow
            ScannedNode("7", "爱情", RectPx(10, 50, 90, 90), visibleToUser = true), // sorted first
        )
        val filtered = NodeFilter.filter(nodes, maxItems = 10)
        assertEquals(listOf("7", "1", "3"), filtered.map { it.id })
        assertEquals(2, NodeFilter.filter(nodes, maxItems = 2).size)
    }

    @Test fun boundsNormalizerTranslatesClampsDropsMostlyOffscreenAndFlagsOverlaps() {
        val nodes = listOf(
            ScannedNode("ok1", "标题一", RectPx(100, 200, 400, 250), visibleToUser = true),
            ScannedNode("overlap", "标题二", RectPx(110, 205, 390, 245), visibleToUser = true), // overlaps ok1 > 55%
            ScannedNode("tiny", "短", RectPx(100, 300, 118, 312), visibleToUser = true), // smaller than reliable min
            ScannedNode("offscreen", "越界", RectPx(100, 990, 400, 1050), visibleToUser = true), // < 30% inside viewport 1000
            ScannedNode("partial_in", "半截", RectPx(100, 960, 400, 1020), visibleToUser = true), // 40/60 = 66% inside
        )
        val normalized = BoundsNormalizer.normalize(
            nodes = nodes,
            hostLocX = 100,
            hostLocY = 60,
            hostWidth = 1000,
            hostHeight = 940,
        )
        assertEquals(listOf("ok1", "overlap", "tiny", "partial_in"), normalized.map { it.id })
        assertEquals(RectPx(0, 140, 300, 190), normalized[0].hostBounds)
        assertTrue(normalized[0].reliablePosition)
        assertFalse(normalized[1].reliablePosition)
        assertFalse(normalized[2].reliablePosition)
        assertTrue(normalized[3].reliablePosition)
        assertEquals(RectPx(0, 900, 300, 940), normalized[3].hostBounds)
    }

    @Test fun cacheVersionsByModelAndPromptNeverStoresCoordinatesAndEvictsLru() {
        val dir = tempFolder.newFolder("st-cache")
        val cache = UiTranslationCache(cacheDir = dir, maxEntries = 2, promptVersion = "st-v1")
        cache.putAll(mapOf("动作" to "Hành động", "爱情" to "Tình cảm"), model = "model-a")
        assertEquals("Hành động", cache.get("动作", "model-a"))
        assertNull(cache.get("动作", "model-b"))

        // Prompt version bump invalidates old key.
        val v2 = UiTranslationCache(cacheDir = dir, maxEntries = 2, promptVersion = "st-v2")
        assertNull(v2.get("动作", "model-a"))

        // Touch "动作" so "爱情" becomes eldest and gets evicted when adding 3rd item.
        assertEquals("Hành động", cache.get("动作", "model-a"))
        cache.putAll(mapOf("悬疑" to "Huyền nghi"), model = "model-a")
        assertEquals(2, cache.size())
        assertEquals("Hành động", cache.get("动作", "model-a"))
        assertNull(cache.get("爱情", "model-a"))
        assertEquals("Huyền nghi", cache.get("悬疑", "model-a"))

        val json = File(dir, UiTranslationCache.CACHE_FILE_NAME).readText()
        assertFalse(json.contains("bounds"))
        assertFalse(json.contains("left"))
        assertFalse(json.contains("top"))

        // Corrupt file fails open cleanly.
        File(dir, UiTranslationCache.CACHE_FILE_NAME).writeText("{not-valid-json")
        val recovered = UiTranslationCache(cacheDir = dir)
        assertEquals(0, recovered.size())
        assertNull(recovered.get("动作", "model-a"))
    }

    @Test fun managerDeduplicatesBatchAndSecondScanHitsCacheWithFreshBounds() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scanner = FakeScanner(
            nodes = listOf(
                ScannedNode("a", "动作", RectPx(10, 100, 100, 140), true),
                ScannedNode("b", "动作", RectPx(10, 200, 100, 240), true), // repeated text
                ScannedNode("c", "悬疑", RectPx(200, 100, 300, 140), true),
            ),
        )
        val provider = FakeProvider {
            """{"translations":{"0":"Hành động","1":"Huyền nghi"}}"""
        }
        val cache = UiTranslationCache(tempFolder.newFolder("mgr-cache"))
        val manager = ScreenTranslationManager(
            scanner = scanner,
            cache = cache,
            settingsProvider = { configuredSettings() },
            scope = this,
            providerFactory = { provider },
            ioDispatcher = dispatcher,
        )

        manager.triggerScan(Activity(), 0, 0, 1600, 2560)
        runCurrent()

        assertEquals(1, provider.calls)
        val first = manager.state.value
        assertEquals(ScreenTranslateStatus.READY, first.status)
        assertTrue(first.overlayVisible)
        assertEquals(3, first.items.size)
        assertEquals(0, first.cacheHitCount)
        assertEquals(2, first.translatedCount)
        assertEquals("Hành động", first.items[0].translatedText)
        assertEquals("Huyền nghi", first.items[1].translatedText)
        assertEquals("Hành động", first.items[2].translatedText)
        assertEquals(RectPx(10, 100, 100, 140), first.items[0].hostBounds)
        assertEquals(RectPx(200, 100, 300, 140), first.items[1].hostBounds)
        assertEquals(RectPx(10, 200, 100, 240), first.items[2].hostBounds)

        // Dismiss and re-scan at shifted coordinates: 0 new LLM calls, fresh bounds!
        manager.dismissOverlay()
        scanner.nodes = listOf(
            ScannedNode("x", "动作", RectPx(50, 500, 140, 540), true),
            ScannedNode("y", "悬疑", RectPx(250, 500, 350, 540), true),
        )
        manager.triggerScan(Activity(), 0, 0, 1600, 2560)
        runCurrent()

        assertEquals(1, provider.calls) // cache hit!
        val second = manager.state.value
        assertEquals(ScreenTranslateStatus.READY, second.status)
        assertEquals(2, second.cacheHitCount)
        assertEquals(0, second.translatedCount)
        assertEquals(RectPx(50, 500, 140, 540), second.items[0].hostBounds)
        assertTrue(second.items[0].fromCache)
    }

    @Test fun onScreenChangedCancelsInFlightRequestAndDropsLateResult() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gate = CompletableDeferred<String>()
        val scanner = FakeScanner(
            nodes = listOf(ScannedNode("1", "动作", RectPx(10, 100, 100, 140), true)),
        )
        val provider = FakeProvider { gate.await() }
        val cache = UiTranslationCache(tempFolder.newFolder("cancel-cache"))
        val manager = ScreenTranslationManager(
            scanner = scanner,
            cache = cache,
            settingsProvider = { configuredSettings() },
            scope = this,
            providerFactory = { provider },
            ioDispatcher = dispatcher,
        )

        manager.triggerScan(Activity(), 0, 0, 1600, 2560)
        runCurrent()
        assertEquals(ScreenTranslateStatus.TRANSLATING, manager.state.value.status)

        manager.onScreenChanged()
        gate.complete("""{"translations":{"0":"Hành động"}}""")
        runCurrent()

        assertEquals(1, provider.cancellations)
        assertEquals(ScreenTranslateStatus.IDLE, manager.state.value.status)
        assertFalse(manager.state.value.overlayVisible)
        assertTrue(manager.state.value.items.isEmpty())
    }

    @Test fun rapidReTapCancelsActiveRequestInsteadOfLaunchingDuplicate() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gate = CompletableDeferred<String>()
        val scanner = FakeScanner(
            nodes = listOf(ScannedNode("1", "动作", RectPx(10, 100, 100, 140), true)),
        )
        val provider = FakeProvider { gate.await() }
        val manager = ScreenTranslationManager(
            scanner = scanner,
            cache = UiTranslationCache(tempFolder.newFolder("retap-cache")),
            settingsProvider = { configuredSettings() },
            scope = this,
            providerFactory = { provider },
            ioDispatcher = dispatcher,
        )

        manager.triggerScan(Activity(), 0, 0, 1600, 2560)
        runCurrent()
        assertEquals(ScreenTranslateStatus.TRANSLATING, manager.state.value.status)
        assertEquals(1, provider.calls)

        // Second tap cancels the running scan instead of stacking a second request.
        manager.triggerScan(Activity(), 0, 0, 1600, 2560)
        runCurrent()
        assertEquals(1, provider.calls)
        assertEquals(1, provider.cancellations)
        assertEquals(ScreenTranslateStatus.IDLE, manager.state.value.status)
    }

    @Test fun failOpenOnUnsupportedSdkMissingKeyEmptyCjkAndProviderError() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cache = UiTranslationCache(tempFolder.newFolder("fail-cache"))

        val unsupported = ScreenTranslationManager(
            scanner = FakeScanner(isSupported = false, unsupportedReason = "API 34+ only"),
            cache = cache,
            settingsProvider = { configuredSettings() },
            scope = this,
            ioDispatcher = dispatcher,
        )
        unsupported.triggerScan(Activity(), 0, 0, 1600, 2560)
        assertEquals(ScreenTranslateStatus.ERROR, unsupported.state.value.status)
        assertEquals("API 34+ only", unsupported.state.value.message)

        val missingKey = ScreenTranslationManager(
            scanner = FakeScanner(),
            cache = cache,
            settingsProvider = { SubtitleSettings(llmApiKey = "") },
            scope = this,
            ioDispatcher = dispatcher,
        )
        missingKey.triggerScan(Activity(), 0, 0, 1600, 2560)
        assertEquals(ScreenTranslateStatus.ERROR, missingKey.state.value.status)
        assertNotNull(missingKey.state.value.message)

        val noCjk = ScreenTranslationManager(
            scanner = FakeScanner(nodes = listOf(ScannedNode("1", "Trang chủ", RectPx(0, 0, 200, 60), true))),
            cache = cache,
            settingsProvider = { configuredSettings() },
            scope = this,
            ioDispatcher = dispatcher,
        )
        noCjk.triggerScan(Activity(), 0, 0, 1600, 2560)
        assertEquals(ScreenTranslateStatus.IDLE, noCjk.state.value.status)
        assertNotNull(noCjk.state.value.message)

        val failingProvider = ScreenTranslationManager(
            scanner = FakeScanner(nodes = listOf(ScannedNode("1", "动作", RectPx(0, 0, 200, 60), true))),
            cache = cache,
            settingsProvider = { configuredSettings() },
            scope = this,
            providerFactory = { FakeProvider { throw IOException("network down") } },
            ioDispatcher = dispatcher,
        )
        failingProvider.triggerScan(Activity(), 0, 0, 1600, 2560)
        runCurrent()
        assertEquals(ScreenTranslateStatus.ERROR, failingProvider.state.value.status)
        assertFalse(failingProvider.state.value.overlayVisible)
        assertTrue(failingProvider.state.value.message.orEmpty().isNotBlank())
    }

    @Test fun parseBatchResponseStripsMarkdownAndHandlesPartialJson() {
        val parsed = ScreenTranslationManager.parseBatchResponse(
            "```json\n{\"translations\":{\"0\":\"Hành động\",\"1\":\"null\"}}\n```",
            listOf("动作", "爱情"),
        )
        assertEquals(mapOf("动作" to "Hành động"), parsed)
        assertTrue(ScreenTranslationManager.parseBatchResponse("not json", listOf("动作")).isEmpty())
    }

    @Test fun bubbleDockMathSnapsClampsAndComputesDockedAndExpandedPositions() {
        val hostW = 1600f
        val hostH = 2560f
        val bubblePx = 102f
        val marginPx = 25.5f
        val tabW = 51f

        assertEquals(BubbleSide.LEFT, BubbleDockMath.snapSide(centerX = 799f, hostWidth = hostW))
        assertEquals(BubbleSide.RIGHT, BubbleDockMath.snapSide(centerX = 800f, hostWidth = hostW))
        assertEquals(BubbleSide.RIGHT, BubbleDockMath.snapSide(centerX = 1500f, hostWidth = hostW))

        assertEquals(marginPx, BubbleDockMath.clampY(-50f, hostH, bubblePx, marginPx), 0.01f)
        assertEquals(hostH - bubblePx - marginPx, BubbleDockMath.clampY(3000f, hostH, bubblePx, marginPx), 0.01f)
        assertEquals(900f, BubbleDockMath.clampY(900f, hostH, bubblePx, marginPx), 0.01f)

        assertEquals(marginPx, BubbleDockMath.expandedX(BubbleSide.LEFT, hostW, bubblePx, marginPx), 0.01f)
        assertEquals(hostW - bubblePx - marginPx, BubbleDockMath.expandedX(BubbleSide.RIGHT, hostW, bubblePx, marginPx), 0.01f)

        assertEquals(0f, BubbleDockMath.dockedX(BubbleSide.LEFT, hostW, tabW), 0.01f)
        assertEquals(hostW - tabW, BubbleDockMath.dockedX(BubbleSide.RIGHT, hostW, tabW), 0.01f)

        assertEquals(
            BubbleDockMath.MIN_Y_FRACTION,
            BubbleDockMath.yFraction(0f, hostH),
            0.001f,
        )
        assertEquals(
            BubbleDockMath.MAX_Y_FRACTION,
            BubbleDockMath.yFraction(hostH, hostH),
            0.001f,
        )
        assertEquals(
            hostH * 0.68f,
            BubbleDockMath.yFromFraction(0.68f, hostH, bubblePx, marginPx),
            0.1f,
        )
    }
}
