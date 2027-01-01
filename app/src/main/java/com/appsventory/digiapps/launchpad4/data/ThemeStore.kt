package com.appsventory.digiapps.launchpad4.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/** Tema .dht (zip + metadata.json). Diekstrak sekali ke filesDir/themes/<id>. */
object ThemeStore {
    /** Naik tiap tema aktif berubah, dipakai MainActivity untuk refresh. */
    var version = 0
        private set

    private fun root(c: Context) = File(c.filesDir, "themes").apply { mkdirs() }
    private fun prefs(c: Context) = c.getSharedPreferences("themes", Context.MODE_PRIVATE)
    fun activeId(c: Context): String? = prefs(c).getString("active", null)

    fun setActive(c: Context, id: String?) {
        prefs(c).edit().putString("active", id).apply()
        version++
    }

    fun installed(c: Context): List<Pair<String, JSONObject>> =
        root(c).listFiles().orEmpty().sortedBy { it.name }.mapNotNull { dir ->
            runCatching { dir.name to JSONObject(File(dir, "theme.json").readText()) }.getOrNull()
        }

    /** Bandingkan "1.2" vs "1.10" per angka. */
    private fun compareVersion(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    private var cache: Pair<Int, Active>? = null

    /** Ikon tema untuk package; null berarti pakai ikon asli. Dipakai semua halaman. */
    fun icon(c: Context, pkg: String): Drawable? {
        val active = cache?.takeIf { it.first == version }?.second
            ?: Active(c.applicationContext).also { cache = version to it }
        return active.drawable(pkg, "icon")
    }

    fun delete(c: Context, id: String) {
        if (activeId(c) == id) setActive(c, null)
        File(root(c), id).deleteRecursively()
    }

    /** Panggil di background thread. Melempar exception kalau file tidak valid. */
    fun install(c: Context, uri: Uri): String {
        val tmpZip = File(c.cacheDir, "import.dht")
        val tmpDir = File(c.cacheDir, "import_theme").apply { deleteRecursively(); mkdirs() }
        try {
            c.contentResolver.openInputStream(uri)!!.use { input ->
                tmpZip.outputStream().use { input.copyTo(it) }
            }
            require(tmpZip.length() <= 50L * 1024 * 1024) { "File terlalu besar" }
            ZipFile(tmpZip).use { zip ->
                val meta = zip.entries().asSequence().firstOrNull {
                    !it.name.startsWith("__MACOSX") && it.name.substringAfterLast('/') == "metadata.json"
                } ?: error("metadata.json tidak ada")
                val base = meta.name.removeSuffix("metadata.json")
                val json = JSONObject(zip.getInputStream(meta).bufferedReader().readText())
                val icons = json.getJSONArray("icons")
                require(icons.length() in 1..500) { "Daftar icon tidak valid" }
                val map = JSONObject()

                // Nama file output dibuat sendiri, jadi aman dari path traversal.
                fun extract(name: String, out: String, maxWidth: Int): String? {
                    val entry = zip.getEntry(base + name) ?: return null
                    val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, opt) }
                    opt.inSampleSize = 1
                    while (opt.outWidth / (opt.inSampleSize * 2) >= maxWidth) opt.inSampleSize *= 2
                    opt.inJustDecodeBounds = false
                    val bmp = zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, opt) }
                        ?: return null
                    File(tmpDir, out).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bmp.recycle()
                    return out
                }

                for (i in 0 until icons.length()) {
                    val o = icons.getJSONObject(i)
                    val item = JSONObject()
                    extract(o.optString("icon"), "${i}_i.png", 256)?.let { item.put("icon", it) }
                    extract(o.optString("ic_banner"), "${i}_b.png", 640)?.let { item.put("banner", it) }
                    map.put(o.getString("package"), item)
                }
                extract(json.optString("preview"), "preview.png", 640)
                json.put("icons", map)
                File(tmpDir, "theme.json").writeText(json.toString())

                // Identitas tema = "id" di metadata. Tema lama tanpa id memakai nama.
                val id = json.optString("id").ifBlank { json.getString("name") }
                    .replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.').take(80)
                require(id.isNotEmpty()) { "id tema tidak valid" }
                val version = json.optString("version", "0")
                installed(c).firstOrNull { it.first == id }?.let { (_, old) ->
                    val oldVersion = old.optString("version", "0")
                    require(compareVersion(version, oldVersion) >= 0) {
                        "versi $version lebih lama dari yang terpasang ($oldVersion)"
                    }
                }
                val dest = File(root(c), id).apply { deleteRecursively() }
                check(tmpDir.renameTo(dest)) { "Gagal menyimpan tema" }
                return id
            }
        } finally {
            tmpZip.delete()
            tmpDir.deleteRecursively()
        }
    }

    /** Peta package -> (banner, icon) tema aktif. Decode saat diminta. */
    class Active(private val c: Context) {
        private val dir = activeId(c)?.let { File(root(c), it) }
        private val icons = runCatching {
            JSONObject(File(dir, "theme.json").readText()).getJSONObject("icons")
        }.getOrNull()

        fun drawable(pkg: String, kind: String): Drawable? {
            val name = icons?.optJSONObject(pkg)?.optString(kind).orEmpty()
            if (name.isEmpty()) return null
            val bmp = BitmapFactory.decodeFile(File(dir, name).path) ?: return null
            return BitmapDrawable(c.resources, bmp)
        }
    }
}
