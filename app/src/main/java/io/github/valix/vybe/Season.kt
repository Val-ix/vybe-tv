package io.github.valix.vybe

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.random.Random

/**
 * Films for the time of year on Home (Settings → Seasonal films on Home): Christmas 1–26 December, Halloween in October,
 * Valentine's 1–14 February. Nothing has to be tagged on the server: a collection named after the holiday is used if
 * there is one (Kometa makes them, or your own), plus films with the holiday in their title. Kept light on purpose:
 * Plex filters by title on the server, so it's a few small requests a day while a holiday is on, never a library scan.
 */
object Season {
    class Holiday(
        val id: String, val row: String, val month: Int, val from: Int, val to: Int,
        /** Collections whose name matches are taken whole. */
        val col: Regex,
        /** Asked of Plex as title filters; each answer is checked against [words]. */
        val ask: List<String>, val words: Regex,
        /** Every film of this genre counts too (the best rated first). */
        val genre: String = "")

    private val I = setOf(RegexOption.IGNORE_CASE)
    val ALL = listOf(
        Holiday("xmas", "Christmas films", Calendar.DECEMBER, 1, 26, Regex("christmas|xmas", I), listOf("christmas", "xmas", "santa"),
            Regex("\\b(christmas|xmas)\\b|\\bsanta\\b(?! (monica|fe|barbara|cruz|clara|ana|rosa|maria|marta|teresa|lucia)\\b)", I)),
        Holiday("halloween", "Halloween films", Calendar.OCTOBER, 1, 31, Regex("halloween", I), listOf("halloween", "trick or treat"),
            Regex("\\b(halloween|trick[ -]or[ -]treat\\w*)\\b", I)),
        Holiday("valentine", "Valentine's films", Calendar.FEBRUARY, 1, 14, Regex("valentine", I), listOf("valentine"),
            Regex("\\bvalentine", I), genre = "Romance"))

    fun now(): Holiday? {
        val c = Calendar.getInstance(); val m = c.get(Calendar.MONTH); val d = c.get(Calendar.DAY_OF_MONTH)
        return ALL.firstOrNull { it.month == m && d in it.from..it.to }
    }

    /** The Home row's path; "" keeps it out of sight (switched off, or no holiday today). */
    fun path(): String = if (!Opt.seasonal) "" else now()?.let { "sea:${it.id}" } ?: ""

    private const val MAX = 60
    /** Genres kept (to leave out Adult); no stories. */
    private const val LEAN = "excludeElements=Media,Image,Guid,Rating,Director,Writer,Role,Producer,Country,Collection,Field,Label,Mood,Style&excludeFields=summary,tagline,file"
    private val key get() = "season" + Profile.suffix

    /** Today's films, as ids in today's order (shuffled once a day). The saved answer arrives first, then a new one if it was due. UI thread. */
    fun ids(h: Holiday, libs: List<Item>, ok: (List<String>) -> Unit) {
        val saved = try { JSONObject(App.prefs.getString(key, "{}")!!) } catch (_: Exception) { JSONObject() }
        val lk = libs.joinToString(",") { it.key }
        val same = saved.optInt("v") == 3 && saved.optString("h") == h.id && saved.optString("libs") == lk
        if (same) ok(today(saved))
        if (same && System.currentTimeMillis() - saved.optLong("at") < 86400_000L) return
        App.slow.execute {
            try {
                val (l, strong) = find(h, libs)
                val j = JSONObject().put("v", 3).put("h", h.id).put("libs", lk).put("at", System.currentTimeMillis()).put("ids", JSONArray(l)).put("strong", strong)
                App.prefs.edit().putString(key, j.toString()).apply()
                App.ui.post { ok(today(j)) }
            } catch (e: Exception) { Logs.note("seasonal films: $e") }
        }
    }

    /** Mostly collection and title finds, topped up with the genre's films (Valentine's), mixed in a new order every day. */
    private fun today(j: JSONObject): List<String> {
        val a = j.optJSONArray("ids") ?: return emptyList()
        val l = (0 until a.length()).map { a.getString(it) }
        val n = j.optInt("strong", 0).coerceIn(0, l.size)
        val c = Calendar.getInstance(); val r = Random(c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR))
        val sure = l.subList(0, n).shuffled(r).take(MAX * 3 / 4)
        return (sure + l.subList(n, l.size).shuffled(r).take(MAX - sure.size)).shuffled(r)
    }

    /** Blocking. Film ids (collection and title finds first) and how many those are; the same film in two libraries counts once. */
    private fun find(h: Holiday, libs: List<Item>): Pair<List<String>, Int> {
        val strong = ArrayList<String>(); val weak = ArrayList<String>(); val seen = HashSet<String>()
        fun name(i: Item) = Index.norm(i.title) + "|" + i.year
        fun ok(i: Item) = i.type == "movie" && "Adult" !in i.genres
        for (x in libs) {
            val all = "/library/sections/${x.key}/all?type=1&$LEAN"
            for (w in h.ask) {
                val t = "title=" + java.net.URLEncoder.encode(w, "UTF-8")
                // Plex filters collections by name too, so a server with hundreds of them still sends only a few.
                for (c in Plex.page("/library/sections/${x.key}/collections?$t&${Plex.LITER}").items) if (h.col.containsMatchIn(c.title) && seen.add("col|" + c.id))
                    for (i in Plex.page("/library/collections/${c.id}/children?$LEAN").items) if (ok(i) && seen.add(name(i))) strong.add(i.id)
                for (i in Plex.page("$all&$t").items) if (ok(i) && h.words.containsMatchIn(i.title) && seen.add(name(i))) strong.add(i.id)
            }
            if (h.genre.isNotEmpty()) Plex.page("/library/sections/${x.key}/genre").items.firstOrNull { it.title.equals(h.genre, true) }?.let { g ->
                for (i in Plex.page("$all&genre=${g.key}&sort=audienceRating:desc&X-Plex-Container-Start=0&X-Plex-Container-Size=200").items)
                    if (ok(i) && "Horror" !in i.genres && seen.add(name(i))) weak.add(i.id)
            }
        }
        return (strong + weak) to strong.size
    }
}
