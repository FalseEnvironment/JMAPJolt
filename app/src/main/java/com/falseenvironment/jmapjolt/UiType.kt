package com.falseenvironment.jmapjolt

import android.util.TypedValue
import android.widget.TextView
import androidx.annotation.DimenRes

/** One step of the app's type scale (see the text_* dimens). */
internal enum class TextRole(@DimenRes val dimenRes: Int) {
    Xs(R.dimen.text_xs),
    Sm(R.dimen.text_sm),
    Body(R.dimen.text_body),
    Md(R.dimen.text_md),
    Lg(R.dimen.text_lg),
    Title(R.dimen.text_title),
    Display(R.dimen.text_display),
}

/** Applies a type-scale step; the dimens are in sp, so the system font scale still applies. */
internal fun TextView.typeRole(role: TextRole): TextView {
    setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(role.dimenRes))
    return this
}
