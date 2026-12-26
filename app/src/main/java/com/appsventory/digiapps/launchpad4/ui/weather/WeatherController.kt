package com.appsventory.digiapps.launchpad4.ui.weather

import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.appsventory.digiapps.launchpad4.MainActivity
import com.appsventory.digiapps.launchpad4.R
import com.appsventory.digiapps.launchpad4.data.WeatherRepository
import com.appsventory.digiapps.launchpad4.data.PrefsKeys
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Weather UI. Thread murni (bukan shared executor).
 * Status + Toast selalu tampilkan error supaya debug mudah.
 * Semua teks layar ini bahasa Inggris (universal) — pakai varian *En() dari WeatherRepository.
 */
class WeatherController(private val activity: MainActivity) {

    private val repo = WeatherRepository(activity)
    private val loading = AtomicBoolean(false)
    private var loadedOnce = false

    private var boundKey: String? = null
    private var backgroundRes = 0
    private var lastCode = 0

    private val loadWhenSettled = Runnable { load() }

    /**
     * Ditunda sampai animasi pindah tab selesai. Kalau fokus cuma lewat
     * (menuju tab lain), tidak ada parsing / decode / bind sama sekali.
     */
    fun onWeatherTabVisible() {
        val scroll = activity.findViewById<View>(R.id.weatherContent) ?: return
        scroll.removeCallbacks(loadWhenSettled)
        scroll.postDelayed(loadWhenSettled, SETTLE_MS)
    }

    private fun isPageVisible(): Boolean =
        activity.findViewById<View>(R.id.weatherContent)?.visibility == View.VISIBLE

    private fun load() {
        if (!isPageVisible()) return
        activity.findViewById<View>(R.id.weatherContent)?.scrollTo(0, 0)
        applyBackground()

        // Parsing JSON cache di luar UI thread.
        Thread({
            val cached = try {
                repo.readCached()
            } catch (e: Exception) {
                Log.e(TAG, "cache", e)
                null
            }
            activity.runOnUiThread {
                if (cached != null) {
                    bind(cached)
                    loadedOnce = true
                } else {
                    setStatus("Fetching…")
                }

                val needRelocate = cached != null &&
                        kotlin.math.abs(cached.latitude - WeatherRepository.DEFAULT_LAT) < 0.5 &&
                        kotlin.math.abs(cached.longitude - WeatherRepository.DEFAULT_LON) < 0.5

                if (loadedOnce && repo.isCacheFresh() && !needRelocate) return@runOnUiThread
                refresh(force = needRelocate || cached == null)
            }
        }, "weather-cache").start()
    }

    fun isBackgroundEnabled(): Boolean =
        activity.prefs.getBoolean(PrefsKeys.WEATHER_BG_ENABLED, true)

    /** Foto cuaca hanya di tab Weather dan hanya kalau diaktifkan; selain itu wallpaper global. */
    fun applyBackground() {
        val image = activity.findViewById<ImageView>(R.id.weatherBgImage) ?: return
        val show = isPageVisible() && isBackgroundEnabled()
        image.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        val res = WeatherBackground.resFor(lastCode)
        if (res != backgroundRes) {
            image.setImageResource(res)
            backgroundRes = res
        }
    }

    fun refresh(force: Boolean) {
        if (!loading.compareAndSet(false, true)) {
            return
        }

        setStatus("Updating…")

        // Thread murni — tidak antri di ioExecutor app
        Thread({
            try {
                val snap = repo.getWeather(forceRefresh = force)

                activity.runOnUiThread {
                    bind(snap)
                    loadedOnce = true
                    loading.set(false)
                }
            } catch (e: Exception) {
                Log.e(TAG, "weather fail", e)
                val msg = (e.message ?: e.javaClass.simpleName).take(80)
                activity.runOnUiThread {
                    loading.set(false)
                    setStatus("Update failed")
                    Toast.makeText(activity, "Weather: $msg", Toast.LENGTH_LONG).show()
                }
            }
        }, "weather-fetch").start()
    }

    private fun setStatus(text: String) {
        activity.findViewById<TextView>(R.id.weatherStatusText)?.text = text
        Log.i(TAG, text)
    }

    private fun text(id: Int, value: String) {
        activity.findViewById<TextView>(id)?.text = value
    }

    private fun bind(snap: WeatherRepository.Snapshot) {
        setStatus("Updated " + SimpleDateFormat("EEE HH:mm", Locale.ENGLISH).format(Date(snap.fetchedAtMs)))
        val key = "${snap.fetchedAtMs}|${snap.cityLabel}|${snap.locationSource}"
        if (key == boundKey) return
        boundKey = key

        val cur = snap.current
        lastCode = cur.weatherCode
        applyBackground()

        text(R.id.weatherCityText, "${snap.cityLabel}, ${WeatherRepository.sourceLabelEn(snap.locationSource)}")
        text(R.id.weatherTempText, "${cur.tempC.toInt()}°")
        text(R.id.weatherConditionText, WeatherRepository.weatherLabelEn(cur.weatherCode))
        text(R.id.weatherFeelsText, "Feels like ${cur.feelsC.toInt()}°C")
        text(R.id.weatherHumidityText, "${cur.humidity}%")
        text(R.id.weatherWindText, "${cur.windKmh.toInt()} km/h")
        activity.findViewById<ImageView>(R.id.weatherDetailNowIcon)
            ?.setImageResource(WeatherRepository.weatherIconRes(cur.weatherCode, cur.isDay))

        val today = snap.daily.firstOrNull()
        text(R.id.weatherSunriseText, today?.sunrise?.takeLast(5) ?: "--:--")
        text(R.id.weatherSunsetText, today?.sunset?.takeLast(5) ?: "--:--")
        text(R.id.weatherTodayRainText, today?.let {
            if (it.precipSum > 0.05) String.format(Locale.US, "%.1f mm", it.precipSum) else "0 mm"
        } ?: "--")
        text(R.id.weatherWindDirText, WeatherRepository.windDirLabelEn(cur.windDir))
        activity.findViewById<ImageView>(R.id.weatherWindDirIcon)?.rotation = cur.windDir.toFloat()

        val hourly = bindHourly(snap.hourly, cur.isDay)
        val daily = bindDaily(snap.daily)
        wireVerticalFocus(hourly, daily)
    }

    private fun bindHourly(list: List<WeatherRepository.Hourly>, isDay: Boolean): List<View> {
        val row = activity.findViewById<LinearLayout>(R.id.weatherHourlyRow) ?: return emptyList()
        val parse = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
        val time = SimpleDateFormat("HH:mm", Locale.getDefault())
        val cards = slots(row, list.size, weighted = false)
        list.forEachIndexed { i, h ->
            val label = if (i == 0) "Now" else try {
                time.format(parse.parse(h.timeIso)!!)
            } catch (_: Exception) {
                h.timeIso.takeLast(5)
            }
            fill(cards[i], label, WeatherRepository.weatherIconRes(h.weatherCode, isDay),
                "${h.tempC.toInt()}°", if (h.precipProb > 0) "Rain ${h.precipProb}%" else "")
        }
        return cards
    }

    private fun bindDaily(list: List<WeatherRepository.Daily>): List<View> {
        val row = activity.findViewById<LinearLayout>(R.id.weatherDailyRow) ?: return emptyList()
        val parse = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val day = SimpleDateFormat("EEE", Locale.ENGLISH)
        val cards = slots(row, list.size, weighted = true)
        list.forEachIndexed { i, d ->
            val label = if (i == 0) "Today" else try {
                day.format(parse.parse(d.dateIso)!!)
            } catch (_: Exception) {
                d.dateIso
            }
            fill(cards[i], label, WeatherRepository.weatherIconRes(d.weatherCode, true),
                "${d.tempMax.toInt()}° / ${d.tempMin.toInt()}°",
                if (d.precipProbMax > 0) "Rain ${d.precipProbMax}%" else "")
        }
        return cards
    }

    /** Kartu dipakai ulang; hanya dibuat saat jumlahnya kurang. */
    private fun slots(row: LinearLayout, count: Int, weighted: Boolean): List<View> {
        while (row.childCount < count) {
            val card = activity.layoutInflater.inflate(R.layout.item_weather_slot, row, false)
            if (weighted) {
                (card.layoutParams as LinearLayout.LayoutParams).apply {
                    width = 0
                    weight = 1f
                }
            }
            card.id = View.generateViewId()
            card.setOnFocusChangeListener { v, hasFocus ->
                v.animate().cancel()
                v.animate()
                    .scaleX(if (hasFocus) CARD_FOCUS_SCALE else 1f)
                    .scaleY(if (hasFocus) CARD_FOCUS_SCALE else 1f)
                    .setDuration(CARD_FOCUS_DURATION)
                    .start()
            }
            row.addView(card)
        }
        for (i in 0 until row.childCount) {
            row.getChildAt(i).visibility = if (i < count) View.VISIBLE else View.GONE
        }
        return (0 until count).map { row.getChildAt(it) }
    }

    private fun fill(card: View, label: String, icon: Int, temp: String, extra: String) {
        card.findViewById<TextView>(R.id.slotLabel).text = label
        card.findViewById<ImageView>(R.id.slotIcon).setImageResource(icon)
        card.findViewById<TextView>(R.id.slotTemp).text = temp
        card.findViewById<TextView>(R.id.slotExtra).text = extra
    }

    /** Chain fokus D-pad: sekarang -> 24 jam -> 7 hari, dan ujung baris tidak bocor. */
    private fun wireVerticalFocus(hourly: List<View>, daily: List<View>) {
        val hero = activity.findViewById<View>(R.id.weatherHeroCard) ?: return
        trapHorizontalEdges(hourly)
        trapHorizontalEdges(daily)

        hero.nextFocusUpId = R.id.weatherButton
        hero.nextFocusLeftId = hero.id
        hero.nextFocusRightId = hero.id
        hero.nextFocusDownId = (hourly.firstOrNull() ?: daily.firstOrNull() ?: hero).id
        hero.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                activity.findViewById<ScrollView>(R.id.weatherContent)?.smoothScrollTo(0, 0)
            }
        }

        for (v in hourly) {
            v.nextFocusUpId = hero.id
            v.nextFocusDownId = (daily.firstOrNull() ?: v).id
        }
        for (v in daily) {
            v.nextFocusUpId = (hourly.firstOrNull() ?: hero).id
            v.nextFocusDownId = v.id
        }
    }

    private fun trapHorizontalEdges(views: List<View>) {
        if (views.isEmpty()) return
        views.first().nextFocusLeftId = views.first().id
        views.last().nextFocusRightId = views.last().id
    }

    companion object {
        private const val TAG = "WeatherController"
        private const val SETTLE_MS = 250L
        private const val CARD_FOCUS_SCALE = 1.08f
        private const val CARD_FOCUS_DURATION = 120L
    }
}
