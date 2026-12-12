package io.github.valix.vybe

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.text.Normalizer

/** Every film, show, artist and album title kept on the stick, so search answers as fast as you can type. */
object Index {
    private class Entry(val item: Item, val norm: String)
    @Volatile private var entries: List<Entry> = emptyList()
    private val file get() = File(App.ctx.filesDir, "index2.bin").also { File(App.ctx.filesDir, "index.bin").delete() }
    val size get() = entries.size
    @Volatile private var started = false

    private val marks = Regex("\\p{Mn}+")
    private val junk = Regex("[^a-z0-9 ]")
    fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(marks, "").replace(junk, "")

    fun start(sections: List<Item>) {
        if (started) return
        started = true
        App.io.execute {
            read()
            App.slow.execute { refresh(sections) }
        }
    }

    /**
     * Rebuilt only when a library's contents changed since the last build (one small request to ask), so on most days
     * nothing is fetched at all. A week-old list is rebuilt anyway, in case a change went unseen.
     */
    private fun refresh(sections: List<Item>) {
        try {
            if (entries.isNotEmpty()) {
                Thread.sleep(15000)
                val old = System.currentTimeMillis() - App.prefs.getLong("indexAt", 0) > 7 * 86400_000L
                if (!old && sig(sections) == App.prefs.getString("indexSig", "")) return
            } else Thread.sleep(3000)
            build(sections)
        } catch (e: Exception) { started = false; Logs.note("search list: $e") }
    }

    /** Each searched library's change counter, fresh from the server. */
    private fun sig(sections: List<Item>): String {
        val keys = sections.filter { it.type == "movie" || it.type == "show" || it.type == "artist" }.map { it.key }.toSet()
        return Plex.page("/library/sections").items.filter { it.key in keys }.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.changed}" }
    }

    fun rebuild(sections: List<Item>) = App.slow.execute { try { build(sections) } catch (_: Exception) {} }

    private fun build(sections: List<Item>) {
        val mark = try { sig(sections) } catch (_: Exception) { "" }
        val out = ArrayList<Entry>()
        for (s in sections) for (t in when (s.type) { "show" -> listOf(2); "movie" -> listOf(1); "artist" -> listOf(8, 9); else -> emptyList() }) {
            var at = 0
            while (true) {
                val p = Plex.page("/library/sections/${s.key}/all?type=$t&sort=titleSort&${Plex.LITER}&X-Plex-Container-Start=$at&X-Plex-Container-Size=300")
                for (i in p.items) { val k = Item(); k.id = i.id; k.type = i.type; k.title = i.title; k.year = i.year; k.thumb = i.thumb; k.childCount = i.childCount; k.parentTitle = i.parentTitle; out.add(Entry(k, norm(i.title))) }
                at += 300
                if (at >= p.total || p.items.isEmpty()) break
                Thread.sleep(40)
            }
        }
        entries = out
        Logs.note("search list built: ${out.size}")
        val tmp = File(file.path + ".t")
        DataOutputStream(tmp.outputStream().buffered()).use { o ->
            o.writeInt(out.size)
            for (e in out) { o.writeUTF(e.item.id); o.writeUTF(e.item.type); o.writeUTF(e.item.title); o.writeInt(e.item.year); o.writeUTF(e.item.thumb); o.writeInt(e.item.childCount); o.writeUTF(e.item.parentTitle); o.writeUTF(e.norm) }
        }
        tmp.renameTo(file)
        P.edit().putLong("indexAt", System.currentTimeMillis()).apply()
        App.prefs.edit().putLong("indexAt", System.currentTimeMillis()).putString("indexSig", mark).apply()
    }

    private fun read() {
        if (!file.exists()) return
        try {
            DataInputStream(file.inputStream().buffered(65536)).use { d ->
                val n = d.readInt(); val out = ArrayList<Entry>(n)
                repeat(n) { val k = Item(); k.id = d.readUTF(); k.type = d.readUTF(); k.title = d.readUTF(); k.year = d.readInt(); k.thumb = d.readUTF(); k.childCount = d.readInt(); k.parentTitle = d.readUTF(); out.add(Entry(k, d.readUTF())) }
                entries = out
            }
        } catch (_: Exception) { file.delete() }
    }

    fun search(q: String): List<Item> {
        val n = norm(q).trim()
        if (n.isEmpty()) return emptyList()
        val first = ArrayList<Item>(); val word = ArrayList<Item>(); val any = ArrayList<Item>()
        val spaced = " $n"
        for (e in entries) {
            val i = e.norm.indexOf(n)
            if (i < 0) continue
            if (i == 0) first.add(e.item) else if (e.norm.contains(spaced)) word.add(e.item) else any.add(e.item)
        }
        first.sortBy { it.title.length }
        return (first + word + any).take(60)
    }
}
