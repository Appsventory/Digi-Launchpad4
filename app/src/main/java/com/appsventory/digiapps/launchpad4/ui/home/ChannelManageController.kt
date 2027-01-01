package com.appsventory.digiapps.launchpad4.ui.home

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.TextView
import com.appsventory.digiapps.launchpad4.MainActivity

/**
 * Mode pindah langsung di Home. Channel: atas/bawah memindahkan baris.
 * Favorite: kiri/kanan memindahkan kartu. OK = simpan, Back = batal.
 */
class ChannelManageController(private val activity: MainActivity) {

    private var card: View? = null
    private var hint: View? = null
    private var moved = 0
    private var favorite = false

    private val focusWatcher =
        ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
            if (card != null && newFocus !== card) finish()
        }

    fun isOpen(): Boolean = card != null

    fun start(target: View) = begin(target, isFavorite = false)

    fun startFavorite(target: View) = begin(target, isFavorite = true)

    private fun begin(target: View, isFavorite: Boolean) {
        if (card != null || !target.isFocused) return
        favorite = isFavorite
        card = target
        moved = 0
        target.isPressed = false
        if (favorite) activity.highlightFavoriteCard(target) else activity.highlightChannelRow(target)
        showHint()
        target.viewTreeObserver.addOnGlobalFocusChangeListener(focusWatcher)
    }

    fun handleKey(event: KeyEvent): Boolean {
        val held = card ?: return false
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (!favorite) move(held, -1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (!favorite) move(held, +1)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (favorite) move(held, -1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (favorite) move(held, +1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                if (event.repeatCount == 0) finish()
        }
        return true
    }

    fun handleBack(): Boolean {
        val held = card ?: return false
        // Batal: kembalikan ke posisi semula.
        while (moved > 0 && move(held, -1)) Unit
        while (moved < 0 && move(held, +1)) Unit
        finish()
        return true
    }

    private fun move(held: View, delta: Int): Boolean {
        val ok = if (favorite) activity.moveFavoriteCard(held, delta)
        else activity.moveChannelRow(held, delta)
        if (ok) moved += delta
        return ok
    }

    private fun finish() {
        val held = card ?: return
        card = null
        held.viewTreeObserver.removeOnGlobalFocusChangeListener(focusWatcher)
        hint?.let { (it.parent as? ViewGroup)?.removeView(it) }
        hint = null
        if (favorite) {
            activity.highlightFavoriteCard(null)
            activity.saveFavoriteOrder()
        } else {
            activity.highlightChannelRow(null)
            activity.saveChannelRowOrder()
        }
    }

    private fun showHint() {
        val root = activity.findViewById<ViewGroup>(com.appsventory.digiapps.launchpad4.R.id.root) ?: return
        val d = activity.resources.displayMetrics.density
        val view = TextView(activity).apply {
            text = if (favorite) "◀ ▶  Move app     OK  Save     Back  Cancel"
            else "▲ ▼  Move row     OK  Save     Back  Cancel"
            textSize = 14f
            setTextColor(0xFF111112.toInt())
            setPadding((24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt(), (12 * d).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 28 * d
                setColor(0xF2FFFFFF.toInt())
            }
            elevation = 24 * d
        }
        root.addView(view, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = (24 * d).toInt() })
        hint = view
    }
}
