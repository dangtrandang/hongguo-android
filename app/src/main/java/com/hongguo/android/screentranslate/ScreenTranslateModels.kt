package com.hongguo.android.screentranslate

private val CJK_REGEX = Regex("[\\u4e00-\\u9fff]")

internal fun containsCjk(text: String): Boolean = CJK_REGEX.containsMatchIn(text)

/** Pure JVM pixel rectangle (no Android framework dependency). */
internal data class RectPx(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val area: Long get() = width.toLong() * height.toLong()

    fun intersect(other: RectPx): RectPx? {
        val l = maxOf(left, other.left)
        val t = maxOf(top, other.top)
        val r = minOf(right, other.right)
        val b = minOf(bottom, other.bottom)
        return if (r > l && b > t) RectPx(l, t, r, b) else null
    }

    /** Returns intersection area divided by this rectangle's area (0f..1f). */
    fun overlapRatio(other: RectPx): Float {
        val selfArea = area
        if (selfArea <= 0L) return 0f
        val inter = intersect(other) ?: return 0f
        return inter.area.toFloat() / selfArea.toFloat()
    }
}

internal data class ScannedNode(
    val id: String,
    val text: String,
    val boundsInScreen: RectPx,
    val visibleToUser: Boolean,
)

internal data class NormalizedNode(
    val id: String,
    val sourceText: String,
    val hostBounds: RectPx,
    val reliablePosition: Boolean,
)

internal data class TranslatedItem(
    val id: String,
    val sourceText: String,
    val translatedText: String,
    val hostBounds: RectPx,
    val reliablePosition: Boolean,
    val fromCache: Boolean,
)

internal enum class ScreenTranslateStatus {
    IDLE,
    SCANNING,
    TRANSLATING,
    READY,
    ERROR,
}

internal data class ScreenTranslateUiState(
    val status: ScreenTranslateStatus = ScreenTranslateStatus.IDLE,
    val items: List<TranslatedItem> = emptyList(),
    val overlayVisible: Boolean = false,
    val fallbackPanelVisible: Boolean = false,
    val message: String? = null,
    val scanId: Long = 0L,
    val cacheHitCount: Int = 0,
    val translatedCount: Int = 0,
    val unsupportedReason: String? = null,
)
