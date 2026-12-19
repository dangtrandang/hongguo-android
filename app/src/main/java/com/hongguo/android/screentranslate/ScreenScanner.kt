package com.hongguo.android.screentranslate

import android.app.Activity
import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider

internal interface ScreenScanner {
    val isSupported: Boolean
    val unsupportedReason: String?
    fun scan(activity: Activity): List<ScannedNode>
}

/**
 * On-demand Compose/View text collector backed by public AccessibilityNodeProvider.
 *
 * Guardrails:
 * - Only activates in-process querying for the duration of a single explicit scan and disables it in `finally`.
 * - Reads `node.text` only (skips `contentDescription` by default to avoid poster/avatar false positives).
 * - Skips subtrees tagged with `screen_translate_`.
 * - Verified on Android 16 (API 36); API 34-35 should be validated on physical devices before advertising broad support.
 */
internal class AccessibilityNodeProviderScanner : ScreenScanner {
    override val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= 34

    override val unsupportedReason: String?
        get() = if (isSupported) null else "Dịch toàn khung hình hiện mới hỗ trợ Android 14+ (API 34+)."

    override fun scan(activity: Activity): List<ScannedNode> {
        if (!isSupported) return emptyList()
        val decorView = runCatching { activity.window?.decorView }.getOrNull() ?: return emptyList()
        val providerViews = mutableListOf<View>()
        findProviderViews(decorView, providerViews)
        if (providerViews.isEmpty()) return emptyList()

        val results = mutableListOf<ScannedNode>()
        var idCounter = 0
        for (view in providerViews) {
            val provider = view.accessibilityNodeProvider ?: continue
            val root = try {
                provider.createAccessibilityNodeInfo(AccessibilityNodeProvider.HOST_VIEW_ID)
            } catch (_: Throwable) {
                null
            } ?: continue

            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    root.setQueryFromAppProcessEnabled(view, true)
                }
                val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
                stack.addLast(root to 0)
                var visited = 0
                while (stack.isNotEmpty() && visited < MAX_VISITED_NODES) {
                    val (node, depth) = stack.removeLast()
                    visited++

                    val resName = runCatching { node.viewIdResourceName.orEmpty() }.getOrDefault("")
                    if (resName.contains(SELF_TAG_PREFIX)) continue

                    val text = runCatching { node.text?.toString().orEmpty() }.getOrDefault("").trim()
                    if (text.isNotEmpty()) {
                        val rect = Rect()
                        runCatching { node.getBoundsInScreen(rect) }
                        val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
                        results += ScannedNode(
                            id = "n${idCounter++}",
                            text = text,
                            boundsInScreen = RectPx(rect.left, rect.top, rect.right, rect.bottom),
                            visibleToUser = visible,
                        )
                    }

                    if (depth < MAX_DEPTH) {
                        val count = runCatching { node.childCount }.getOrDefault(0)
                        for (i in count - 1 downTo 0) {
                            if (visited + stack.size >= MAX_VISITED_NODES) break
                            val child = try {
                                node.getChild(i)
                            } catch (_: Throwable) {
                                null
                            }
                            if (child != null) {
                                stack.addLast(child to (depth + 1))
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // Fail-open: never crash host Activity on unexpected platform accessibility exceptions.
            } finally {
                if (Build.VERSION.SDK_INT >= 34) {
                    runCatching { root.setQueryFromAppProcessEnabled(view, false) }
                }
            }
        }
        return results
    }

    private fun findProviderViews(view: View, out: MutableList<View>) {
        if (view.accessibilityNodeProvider != null) {
            out += view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findProviderViews(view.getChildAt(i), out)
            }
        }
    }

    companion object {
        const val SELF_TAG_PREFIX = "screen_translate_"
        private const val MAX_VISITED_NODES = 2000
        private const val MAX_DEPTH = 40
    }
}

internal object NodeFilter {
    private const val MIN_DIM_PX = 8
    const val DEFAULT_MAX_ITEMS = 40

    fun filter(nodes: List<ScannedNode>, maxItems: Int = DEFAULT_MAX_ITEMS): List<ScannedNode> {
        if (nodes.isEmpty() || maxItems <= 0) return emptyList()
        val seen = LinkedHashSet<Pair<String, RectPx>>()
        val kept = mutableListOf<ScannedNode>()
        for (node in nodes) {
            if (!node.visibleToUser) continue
            val cleanText = node.text.trim()
            if (cleanText.isEmpty() || !containsCjk(cleanText)) continue
            if (node.boundsInScreen.width < MIN_DIM_PX || node.boundsInScreen.height < MIN_DIM_PX) continue
            val dedupeKey = cleanText to node.boundsInScreen
            if (!seen.add(dedupeKey)) continue
            kept += if (cleanText == node.text) node else node.copy(text = cleanText)
        }
        return kept
            .sortedWith(compareBy<ScannedNode> { it.boundsInScreen.top }.thenBy { it.boundsInScreen.left })
            .take(maxItems)
    }
}

internal object BoundsNormalizer {
    private const val MIN_VISIBLE_RATIO = 0.30f
    private const val MIN_RELIABLE_WIDTH_PX = 24
    private const val MIN_RELIABLE_HEIGHT_PX = 14
    private const val MAX_OVERLAP_RATIO = 0.55f

    fun normalize(
        nodes: List<ScannedNode>,
        hostLocX: Int,
        hostLocY: Int,
        hostWidth: Int,
        hostHeight: Int,
    ): List<NormalizedNode> {
        if (nodes.isEmpty()) return emptyList()
        val hasViewport = hostWidth > 0 && hostHeight > 0
        val viewport = if (hasViewport) RectPx(0, 0, hostWidth, hostHeight) else null
        val placedReliable = mutableListOf<RectPx>()
        val result = mutableListOf<NormalizedNode>()

        for (node in nodes) {
            val raw = RectPx(
                left = node.boundsInScreen.left - hostLocX,
                top = node.boundsInScreen.top - hostLocY,
                right = node.boundsInScreen.right - hostLocX,
                bottom = node.boundsInScreen.bottom - hostLocY,
            )
            val clamped = if (viewport != null) {
                val inter = raw.intersect(viewport) ?: continue
                if (raw.area <= 0L) continue
                val visibleRatio = inter.area.toFloat() / raw.area.toFloat()
                if (visibleRatio < MIN_VISIBLE_RATIO) continue
                inter
            } else {
                raw
            }

            val sizeOk = clamped.width >= MIN_RELIABLE_WIDTH_PX && clamped.height >= MIN_RELIABLE_HEIGHT_PX
            val overlapsExisting = placedReliable.any { existing ->
                clamped.overlapRatio(existing) > MAX_OVERLAP_RATIO ||
                    existing.overlapRatio(clamped) > MAX_OVERLAP_RATIO
            }
            val reliable = sizeOk && !overlapsExisting
            if (reliable) {
                placedReliable += clamped
            }
            result += NormalizedNode(
                id = node.id,
                sourceText = node.text,
                hostBounds = clamped,
                reliablePosition = reliable,
            )
        }
        return result
    }
}
