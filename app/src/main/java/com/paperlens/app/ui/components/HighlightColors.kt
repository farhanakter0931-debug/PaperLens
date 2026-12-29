package com.paperlens.app.ui.components

import androidx.compose.ui.graphics.Color
import com.paperlens.app.data.model.HighlightCategory
import com.paperlens.app.ui.theme.HighlightYellow
import com.paperlens.app.ui.theme.ScholarAmber
import com.paperlens.app.ui.theme.ScholarIndigo
import com.paperlens.app.ui.theme.ScholarTeal

fun HighlightCategory.accentColor(): Color = when (this) {
    HighlightCategory.SUMMARY -> ScholarAmber
    HighlightCategory.METHOD -> ScholarTeal
    HighlightCategory.RESULTS -> ScholarIndigo
    HighlightCategory.QA -> HighlightYellow
}

fun HighlightCategory.borderColor(): Color = when (this) {
    HighlightCategory.SUMMARY -> Color(0xFFB45309)
    HighlightCategory.METHOD -> Color(0xFF0F766E)
    HighlightCategory.RESULTS -> Color(0xFF3730A3)
    HighlightCategory.QA -> Color(0xFFCA8A04)
}

fun HighlightCategory.softChipBg(): Color = when (this) {
    HighlightCategory.SUMMARY -> Color(0xFFFEF3C7)
    HighlightCategory.METHOD -> Color(0xFFCCFBF1)
    HighlightCategory.RESULTS -> Color(0xFFE0E7FF)
    HighlightCategory.QA -> Color(0xFFFEF9C3)
}
