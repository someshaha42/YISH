package app.absentmotion.ui.editor

import androidx.annotation.DrawableRes
import app.absentmotion.R

internal object SelectionIcons {
    @DrawableRes val Cancel = R.drawable.ic_selection_cancel
    @DrawableRes val Next = R.drawable.ic_selection_next
    @DrawableRes val Previous = R.drawable.ic_selection_previous
    @DrawableRes val Group = R.drawable.ic_selection_group
    @DrawableRes val Mask = R.drawable.ic_selection_mask
    @DrawableRes val Exclude = R.drawable.ic_selection_exclude
    val Align: List<Int> = listOf(
        R.drawable.ic_selection_align_left,
        R.drawable.ic_selection_align_centre,
        R.drawable.ic_selection_align_right,
        R.drawable.ic_selection_align_top,
        R.drawable.ic_selection_align_middle,
        R.drawable.ic_selection_align_bottom,
    )
    @DrawableRes val DistributeHorizontal = R.drawable.ic_selection_distribute_horizontal
    @DrawableRes val DistributeVertical = R.drawable.ic_selection_distribute_vertical
}
