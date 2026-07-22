package com.clickassistant.model

import android.graphics.Rect

/**
 * 畫面掃描到的元素資訊
 */
data class ScannedElement(
    val text: String = "",
    val contentDesc: String = "",
    val viewId: String = "",
    val className: String = "",
    val bounds: Rect = Rect()
) {
    val primaryLabel: String
        get() = when {
            text.isNotBlank() -> text
            contentDesc.isNotBlank() -> contentDesc
            viewId.isNotBlank() -> viewId.substringAfterLast("/")
            else -> "未命名元素"
        }

    val fullSummary: String
        get() {
            val parts = mutableListOf<String>()
            if (text.isNotBlank()) parts.add("【文字】$text")
            if (contentDesc.isNotBlank()) parts.add("【描述】$contentDesc")
            if (viewId.isNotBlank()) parts.add("【ID】$viewId")
            return parts.joinToString("\n")
        }

    val boundsSummary: String
        get() = "座標: (${bounds.centerX()}, ${bounds.centerY()}) | 尺寸: ${bounds.width()}x${bounds.height()}"
}
