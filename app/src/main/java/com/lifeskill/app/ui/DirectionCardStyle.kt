package com.lifeskill.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.lifeskill.app.R
import com.lifeskill.app.model.Entry
import com.lifeskill.app.model.EntryIcon

@Composable
internal fun Modifier.directionCardShadows(): Modifier {
    val color = studyColors.cardShadow
    return dropShadow(PanelShape, Shadow(9.dp, color.copy(alpha = .17f), offset = DpOffset(0.dp, 4.dp)))
        .dropShadow(PanelShape, Shadow(2.dp, color.copy(alpha = .19f), offset = DpOffset(0.dp, 1.dp)))
}

@Composable
internal fun DirectionCardIcon(entry: Entry, tint: Color) {
    val tile = tint.copy(alpha = .16f)
    Box(Modifier.size(34.dp).background(tile, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        Icon(painterResource(entry.displayIcon.directionIconResource), null, Modifier.size(24.dp),
            tint = tint,
        )
    }
}

private val EntryIcon.directionIconResource: Int
    get() = when (this) {
        EntryIcon.DIAMOND -> R.drawable.lucide_diamond
        EntryIcon.TREE -> R.drawable.lucide_git_fork
        EntryIcon.WORK -> R.drawable.lucide_briefcase_business
        EntryIcon.SIDE -> R.drawable.lucide_trending_up
        EntryIcon.HOBBY -> R.drawable.lucide_star
        EntryIcon.PRACTICAL -> R.drawable.lucide_square_check
        EntryIcon.EXPLORE -> R.drawable.lucide_compass
        EntryIcon.TARGET -> R.drawable.lucide_target
        EntryIcon.BOOK -> R.drawable.lucide_book_open
        EntryIcon.CODE -> R.drawable.lucide_code
        EntryIcon.CHART -> R.drawable.lucide_chart_no_axes_column
        EntryIcon.SPEECH -> R.drawable.lucide_message_circle
        EntryIcon.MUSIC -> R.drawable.lucide_headphones
        EntryIcon.CAMERA -> R.drawable.lucide_camera
        EntryIcon.LEAF -> R.drawable.lucide_leaf
        EntryIcon.TOOLS -> R.drawable.lucide_wrench
    }
