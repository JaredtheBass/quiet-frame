package com.quietframe.launcher

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.widget.HorizontalScrollView

/**
 * Horizontal row that, when scrolling a focused tile into view, keeps a margin on both sides.
 * A plain HorizontalScrollView parks the focused tile flush against its edge, so the
 * focus zoom and highlight border got clipped.
 */
class TileRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : HorizontalScrollView(context, attrs) {

    private val focusMargin = context.dp(28)

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int {
        val padded = Rect(rect)
        padded.left -= focusMargin
        padded.right += focusMargin
        return super.computeScrollDeltaToGetChildRectOnScreen(padded)
    }
}
