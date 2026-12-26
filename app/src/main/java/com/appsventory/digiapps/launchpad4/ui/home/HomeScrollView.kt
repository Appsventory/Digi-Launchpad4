package com.appsventory.digiapps.launchpad4.ui.home

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import android.widget.ScrollView
import com.appsventory.digiapps.launchpad4.R

/**
 * Selama fokus ada di dalam hero (Top Picks / Favorite app), Home selalu
 * diam di posisi paling atas, jadi Favorite app tetap menempel di bawah.
 * Di luar hero, perilaku scroll ScrollView biasa.
 */
class HomeScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ScrollView(context, attrs) {

    private fun isInHero(view: View): Boolean {
        val hero = findViewById<View>(R.id.heroSection) ?: return false
        var v: Any? = view
        while (v is View) {
            if (v === hero) return true
            v = v.parent
        }
        return false
    }

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int {
        val focused = findFocus()
        return if (focused != null && isInHero(focused)) -scrollY
        else super.computeScrollDeltaToGetChildRectOnScreen(rect)
    }

    override fun requestChildFocus(child: View, focused: View) {
        super.requestChildFocus(child, focused)
        // Juga saat delta 0: hentikan animasi turun yang masih berjalan.
        if (isInHero(focused)) smoothScrollTo(0, 0)
    }
}
