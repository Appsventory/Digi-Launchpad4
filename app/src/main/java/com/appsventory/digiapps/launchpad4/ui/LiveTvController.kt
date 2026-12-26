package com.appsventory.digiapps.launchpad4.ui

import android.app.Activity
import android.content.*
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.Rect
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.animation.DecelerateInterpolator
import android.net.Uri
import android.os.IBinder
import android.util.LruCache
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.appsventory.digiapps.digitv.ipc.ILiveTvService
import com.appsventory.digiapps.launchpad4.R
import org.json.JSONObject
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

/** Data Live TV dari Digi TV lewat Bound Service (AIDL). */
class LiveTvController(private val activity: Activity, private val openDigiTv: () -> Unit) {
    private class Item(val id: String, val name: String, val logo: String, val group: String,
                       val categories: List<String>,
                       val now: String, val start: Long, val end: Long, val next: String, val fav: Boolean)

    private val pkg = "com.appsventory.digiapps.digitv"
    private val io = Executors.newFixedThreadPool(3)
    private val logos = LruCache<String, android.graphics.Bitmap>(60)
    private var service: ILiveTvService? = null
    private var bound = false
    private var items = emptyList<Item>()
    private var group = ALL
    private var heroId: String? = null
    private var columns = COLUMNS - 1

    private val chips: LinearLayout = activity.findViewById(R.id.liveTvCategoryFilterRow)
    private val row: GridLayout = activity.findViewById(R.id.liveTvChannelRow)
    private val hero: View = activity.findViewById(R.id.liveTvHeroCard)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = ILiveTvService.Stub.asInterface(binder)
            if (items.isEmpty()) message("Terhubung. Memuat channel…")
            refresh()
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
        override fun onBindingDied(name: ComponentName) { unbind(); message("Koneksi Digi TV terputus. Buka ulang tab Live TV.") }
    }

    init {
        hero.setOnClickListener { play(heroId) }
        // ukur ulang saat lebar grid berubah (kategori disembunyikan / ditampilkan)
        (chips.parent.parent as View).addOnLayoutChangeListener { v, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL) v.post { sizeCards() }
        }
        hero.setBackgroundResource(R.drawable.bg_live_hero)
        message("Menghubungkan ke Digi TV…")
    }

    /** Dipanggil saat tab Live TV dibuka. */
    fun refresh() {
        val s = service
        if (s == null) {
            if (!bound) {
                val intent = Intent().setClassName(pkg, "$pkg.ipc.LiveTvService")
                bound = try { activity.bindService(intent, connection, Context.BIND_AUTO_CREATE) }
                        catch (_: SecurityException) { false }
                if (!bound) message("Digi TV belum terpasang atau tanda tangan APK berbeda")
                else hero.postDelayed({
                    if (bound && service == null) {
                        unbind()
                        message("Service Digi TV tidak merespons. Buka Digi TV sekali, lalu buka tab ini lagi.")
                    }
                }, 10_000)
            }
            return
        }
        io.execute {
            val json = try { s.getLiveTv(120) } catch (_: Exception) { null }
            activity.runOnUiThread { if (json != null) show(json) else message("Gagal mengambil data Digi TV") }
        }
    }

    fun release() { unbind(); io.shutdownNow() }

    private fun unbind() {
        if (bound) activity.unbindService(connection)
        bound = false
        service = null
    }

    private fun show(json: String) {
        val root = JSONObject(json)
        val array = root.optJSONArray("channels")
        items = (0 until (array?.length() ?: 0)).map { i ->
            val o = array!!.getJSONObject(i)
            val rawGroup = o.optString("group")
            Item(o.getString("id"), o.optString("name"), o.optString("logo"), rawGroup,
                 rawGroup.split(',', ';').map(String::trim).filter(String::isNotEmpty).distinct(),
                 o.optString("now"), o.optLong("start"), o.optLong("end"), o.optString("next"), o.optBoolean("fav"))
        }
        if (items.isEmpty()) { message(root.optString("error")); return }
        hero.isFocusable = false
        hero.isClickable = false
        showChips()
        showGrid()
    }

    /** View dipakai ulang (tidak dihapus lalu dibuat lagi) agar fokus D-pad tidak hilang. */
    private fun showChips() {
        val groups = listOf(ALL, FAVORITE) + items.flatMap { it.categories }.filter { it != FAVORITE }.distinct()
        if (group !in groups) group = ALL
        val hadFocus = chips.hasFocus()
        while (chips.childCount < groups.size) {
            val chip = TextView(activity).apply {
                id = View.generateViewId()
                setTextColor(activity.getColorStateList(R.color.live_text))
                setBackgroundResource(R.drawable.bg_live_item)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                maxLines = 1
                isFocusable = true
                isClickable = true
            }
            // Fokus pada kategori langsung menampilkan isinya
            chip.setOnFocusChangeListener { _, has -> if (has) select(chip.tag as String) }
            chips.addView(chip, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        while (chips.childCount > groups.size) chips.removeViewAt(chips.childCount - 1)
        groups.forEachIndexed { i, g ->
            (chips.getChildAt(i) as TextView).apply { text = g; tag = g; isSelected = g == group }
        }
        if (hadFocus && !chips.hasFocus()) selectedChip()?.requestFocus()
    }

    private fun select(value: String) {
        if (value == group) return
        group = value
        for (i in 0 until chips.childCount) chips.getChildAt(i).let { it.isSelected = it.tag == group }
        showGrid()
    }

    /**
     * Ukuran kartu tetap: seperenam lebar layar Live TV. Kolom kategori selebar satu slot,
     * sehingga saat tampil grid menjadi 5 kolom dan saat sembunyi 6 kolom, tanpa sisa ruang.
     */
    private fun sizeCards() {
        val rail = chips.parent as View
        val content = rail.parent as ViewGroup
        val slot = (content.width - content.paddingLeft - content.paddingRight - row.paddingLeft - row.paddingRight) / COLUMNS
        if (slot > 0) {
            val margin = (rail.layoutParams as ViewGroup.MarginLayoutParams).marginEnd
            if (rail.layoutParams.width != slot - margin) {
                rail.layoutParams = rail.layoutParams.apply { width = slot - margin }
            }
        }
        for (i in 0 until row.childCount) {
            val card = row.getChildAt(i)
            val params = card.layoutParams as GridLayout.LayoutParams
            params.rowSpec = GridLayout.spec(i / columns)
            params.columnSpec = GridLayout.spec(i % columns)
            if (slot > 0) {
                params.width = slot - dp(10)
                params.height = params.width * 9 / 16
            }
            card.layoutParams = params
        }
    }

    private fun showRail(show: Boolean) {
        val rail = chips.parent as View
        if ((rail.visibility == View.VISIBLE) == show) return
        val content = rail.parent as ViewGroup
        // Satu kali layout, lalu posisi dan ukuran dianimasikan agar ringan di TV box
        TransitionManager.beginDelayedTransition(content, TransitionSet()
            .addTransition(ChangeBounds())
            .addTransition(Fade().addTarget(rail))
            .setDuration(280)
            .setInterpolator(DecelerateInterpolator(1.5f)))
        rail.visibility = if (show) View.VISIBLE else View.GONE
        columns = if (show) COLUMNS - 1 else COLUMNS
        sizeCards()
        wireFocus()
    }

    /** Beri ruang di atas dan bawah kartu terfokus agar border tidak terpotong. */
    private fun reveal(card: View) {
        card.post { card.requestRectangleOnScreen(Rect(0, -dp(20), card.width, card.height + dp(28))) }
    }

    private fun selectedChip(): View? = (0 until chips.childCount).map { chips.getChildAt(it) }.find { it.tag == group }

    private fun showGrid() {
        val focusedId = row.focusedChild?.tag
        val visible = items.filter {
            when (group) { ALL -> true; FAVORITE -> it.fav; else -> group in it.categories }
        }
        while (row.childCount < visible.size) {
            val card = activity.layoutInflater.inflate(R.layout.item_live_channel, row, false)
            card.id = View.generateViewId()
            (card.layoutParams as ViewGroup.MarginLayoutParams).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) }
            row.addView(card)
        }
        sizeCards()
        val extraFocused = (visible.size until row.childCount).any { row.getChildAt(it).hasFocus() }
        if (extraFocused) {
            if (visible.isNotEmpty()) row.getChildAt(visible.size - 1).requestFocus()
            else {
                showRail(true)
                selectedChip()?.requestFocus()
            }
        }
        val empty = visible.isEmpty()
        activity.findViewById<View>(R.id.liveTvEmpty).visibility = if (empty) View.VISIBLE else View.GONE
        hero.visibility = if (empty) View.INVISIBLE else View.VISIBLE
        if (empty) heroId = null
        while (row.childCount > visible.size) row.removeViewAt(row.childCount - 1)

        visible.forEachIndexed { i, c ->
            val card = row.getChildAt(i)
            card.tag = c.id
            val name = card.findViewById<TextView>(R.id.liveName)
            name.text = c.name
            card.contentDescription = c.name
            logo(card.findViewById(R.id.liveLogo), c.logo, name)
            card.setOnClickListener { play(c.id) }
            focusZoom(card, 1.05f) { showRail(false); showHero(c); reveal(card) }
        }
        if (focusedId != null) visible.indexOfFirst { it.id == focusedId }.let { if (it >= 0) row.getChildAt(it).requestFocus() }
        wireFocus()
        (row.focusedChild?.let { f -> visible.find { it.id == f.tag } } ?: visible.firstOrNull())?.let(::showHero)
    }

    /** Arah D-pad ditetapkan eksplisit; di tepi grid fokus diam di tempat. */
    private fun wireFocus() {
        val top = R.id.liveTvButton
        val chip = selectedChip() ?: return
        val last = row.childCount - 1
        for (i in 0..last) row.getChildAt(i).apply {
            nextFocusLeftId = if (i % columns == 0) chip.id else row.getChildAt(i - 1).id
            nextFocusRightId = if (i % columns == columns - 1 || i == last) id else row.getChildAt(i + 1).id
            nextFocusUpId = if (i < columns) top else row.getChildAt(i - columns).id
            nextFocusDownId = when {
                i + columns <= last -> row.getChildAt(i + columns).id
                i / columns < last / columns -> row.getChildAt(last).id
                else -> id
            }
        }
        for (i in 0..last) row.getChildAt(i).setOnKeyListener { _, key, event ->
            if (event.action != KeyEvent.ACTION_DOWN) false
            else if (key == KeyEvent.KEYCODE_DPAD_LEFT && i % columns == 0) {
                showRail(true)
                chip.requestFocus()
                true
            } else {
                if (key == KeyEvent.KEYCODE_DPAD_UP && i < columns) showRail(true)
                false
            }
        }
        val end = chips.childCount - 1
        for (i in 0..end) chips.getChildAt(i).apply {
            nextFocusLeftId = id
            nextFocusRightId = row.getChildAt(0)?.id ?: id
            nextFocusUpId = if (i == 0) top else chips.getChildAt(i - 1).id
            nextFocusDownId = if (i == end) id else chips.getChildAt(i + 1).id
        }
        linkTopBar(chip.id)
    }

    private var active = false
    private var entryId = View.NO_ID

    private fun linkTopBar(id: Int) {
        entryId = id
        activity.findViewById<View>(R.id.liveTvButton).nextFocusDownId = if (active) id else View.NO_ID
    }

    /** Tombol bawah di top bar hanya diarahkan ke Live TV saat tab ini tampil. */
    fun onTab(isLiveTv: Boolean) {
        active = isLiveTv
        showRail(true)
        linkTopBar(entryId)
        if (isLiveTv) refresh()
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()

    private fun showHero(c: Item) {
        heroId = c.id
        val time = SimpleDateFormat("HH:mm", Locale.getDefault())
        text(R.id.liveTvHeroChannel, c.name)
        text(R.id.liveTvHeroTitle, c.now.ifBlank { c.name })
        text(R.id.liveTvHeroMeta, listOfNotNull(
            if (c.end > 0) "${time.format(Date(c.start))} - ${time.format(Date(c.end))}" else null,
            if (c.next.isNotBlank()) "Berikutnya: ${c.next}" else null,
            c.group.ifBlank { null }).joinToString("  •  "))
        progress(activity.findViewById(R.id.liveTvHeroProgress), c)
        logo(activity.findViewById(R.id.liveTvHeroLogo), c.logo)
    }

    private fun message(msg: String) {
        heroId = null
        showRail(true)
        items = emptyList()
        hero.visibility = View.VISIBLE
        activity.findViewById<View>(R.id.liveTvEmpty).visibility = View.GONE
        val hadFocus = chips.hasFocus() || row.hasFocus()
        hero.isFocusable = true
        hero.isClickable = true
        val top = activity.findViewById<View>(R.id.liveTvButton)
        linkTopBar(hero.id)
        hero.nextFocusUpId = top.id
        if (hadFocus) top.requestFocus()
        chips.removeAllViews(); row.removeAllViews()
        text(R.id.liveTvHeroChannel, "Live TV")
        text(R.id.liveTvHeroTitle, "Digi TV")
        text(R.id.liveTvHeroMeta, msg)
        activity.findViewById<View>(R.id.liveTvHeroProgress).visibility = View.INVISIBLE
        activity.findViewById<ImageView>(R.id.liveTvHeroLogo).apply { tag = null; setImageDrawable(null) }
    }

    private fun play(id: String?) {
        if (id == null) return openDigiTv()
        val uri = Uri.Builder().scheme("digitv").authority("play").appendQueryParameter("id", id).build()
        val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        try { activity.startActivity(intent) } catch (_: Exception) { openDigiTv() }
    }

    private fun text(id: Int, value: String) { activity.findViewById<TextView>(id).text = value }

    private fun progress(bar: ProgressBar, c: Item) {
        bar.visibility = if (c.end > c.start) View.VISIBLE else View.INVISIBLE
        if (c.end > c.start) bar.progress = ((System.currentTimeMillis() - c.start) * 100 / (c.end - c.start)).toInt()
    }

    private fun logo(view: ImageView, url: String, fallback: View? = null) {
        view.tag = url
        view.setImageBitmap(logos.get(url))
        paint(view, if (logos.get(url) != null) url else "")
        fallback?.visibility = if (logos.get(url) == null) View.VISIBLE else View.INVISIBLE
        if (url.isBlank() || logos.get(url) != null || io.isShutdown) return
        io.execute {
            val bmp = try {
                val c = URL(url).openConnection().apply { connectTimeout = 5000; readTimeout = 5000 }
                c.getInputStream().use { BitmapFactory.decodeStream(it) }
            } catch (_: Exception) { null } ?: return@execute
            logos.put(url, bmp)
            activity.runOnUiThread { if (view.tag == url) { view.setImageBitmap(bmp); paint(view, url); fallback?.visibility = View.INVISIBLE } }
        }
    }

    /** Warna latar logo dari DigiTV-Lab, dikirim sebagai fragment URL (…webp#RRGGBB). */
    private fun paint(view: ImageView, url: String) {
        val color = runCatching { Color.parseColor("#" + url.substringAfterLast('#', "")) }.getOrNull()
        view.background = color?.let { GradientDrawable().apply { setColor(it); cornerRadius = dp(8).toFloat() } }
    }

    private fun focusZoom(v: View, scale: Float, onFocus: () -> Unit) {
        v.setOnFocusChangeListener { view, has ->
            val s = if (has) scale else 1f
            view.animate().scaleX(s).scaleY(s).setDuration(120).start()
            view.elevation = if (has) 20f else 0f
            if (has) onFocus()
        }
    }

    private companion object { const val ALL = "Semua"; const val FAVORITE = "Favorit"; const val COLUMNS = 6 }
}
