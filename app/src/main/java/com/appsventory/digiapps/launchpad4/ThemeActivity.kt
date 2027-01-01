package com.appsventory.digiapps.launchpad4

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.appsventory.digiapps.launchpad4.data.ThemeStore
import java.io.File
import kotlin.concurrent.thread

class ThemeActivity : Activity() {
    private lateinit var grid: GridLayout
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        grid = GridLayout(this).apply { columnCount = 4 }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(48), dp(32), dp(48), dp(32))
            addView(text("Icon Pack", 26f))
            addView(grid)
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#101418"))
            addView(page)
        })
        render()
    }

    private fun text(value: String, size: Float) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    private fun box(stroke: Int) = GradientDrawable().apply {
        setColor(Color.parseColor("#1D242C"))
        cornerRadius = dp(12).toFloat()
        setStroke(dp(3), stroke)
    }

    /** Kartu 5:4 penuh, nama di bawah, pita miring di kanan atas untuk tema aktif. */
    private fun card(
        title: String, preview: String?, label: String, active: Boolean, onClick: () -> Unit
    ): LinearLayout {
        val frame = FrameLayout(this).apply {
            isFocusable = true
            background = box(Color.TRANSPARENT)
            clipToOutline = true
            foreground = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(3), Color.WHITE)
                })
                addState(intArrayOf(), GradientDrawable())
            }
            setOnClickListener { onClick() }
        }
        val bmp = preview?.let { BitmapFactory.decodeFile(it) }
        if (bmp != null) {
            frame.addView(ImageView(this).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }, FrameLayout.LayoutParams(-1, -1))
        } else {
            frame.addView(text(label, 16f), FrameLayout.LayoutParams(-1, -1))
        }
        if (active) {
            frame.addView(text("TERPASANG", 10f).apply {
                setBackgroundColor(Color.parseColor("#2E9E5B"))
                setPadding(0, dp(3), 0, dp(3))
                rotation = 45f
            }, FrameLayout.LayoutParams(dp(130), -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(20)
                rightMargin = -dp(34)
            })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(frame, LinearLayout.LayoutParams(dp(200), dp(160)))
            addView(text(title, 14f), LinearLayout.LayoutParams(dp(200), -2))
            layoutParams = GridLayout.LayoutParams().apply { setMargins(0, dp(12), dp(16), 0) }
        }
    }

    private fun render() {
        grid.removeAllViews()
        val active = ThemeStore.activeId(this)
        grid.addView(card("Default", null, "Default", active == null) { apply(null) })
        for ((id, meta) in ThemeStore.installed(this)) {
            val name = meta.optString("name", id)
            val preview = File(filesDir, "themes/$id/preview.png").path
            val title = "$name  v${meta.optString("version", "0")}"
            val tile = card(title, preview, name, active == id) { apply(id) }
            tile.getChildAt(0).setOnLongClickListener {
                AlertDialog.Builder(this)
                    .setMessage("Hapus tema $name?")
                    .setPositiveButton("Hapus") { _, _ -> ThemeStore.delete(this, id); render() }
                    .setNegativeButton("Batal", null)
                    .show()
                true
            }
            grid.addView(tile)
        }
        grid.addView(card("Tambah tema", null, "+", false) { pick() })
        (grid.getChildAt(0) as LinearLayout).getChildAt(0).requestFocus()
    }

    private fun apply(id: String?) {
        ThemeStore.setActive(this, id)
        render()
    }

    private fun pick() {
        for (action in listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT)) {
            val intent = Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            if (runCatching { startActivityForResult(intent, 1) }.isSuccess) return
        }
        toast("Tidak ada file picker di perangkat ini")
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != 1 || resultCode != RESULT_OK) return
        toast("Memasang tema...")
        thread {
            val result = runCatching { ThemeStore.install(applicationContext, uri) }
            runOnUiThread {
                result.onSuccess { apply(it) }
                    .onFailure { toast("Gagal: ${it.message}") }
            }
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
