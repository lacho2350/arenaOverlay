package com.arenaoverlay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** One card's HearthArena score. [drops] = score falls after the first copy (the "↓" marker). */
data class CardScore(val name: String, val score: Int, val drops: Boolean)

/**
 * Downloads https://www.heartharena.com/tierlist, parses it and caches the result.
 * The parser does not rely on CSS class names: it walks the page in order, switches
 * the "current class" whenever it meets an element whose id is a class anchor
 * (#druid, #any, ...) and collects every name/score pair it finds below it.
 */
object TierList {
    const val PAGE = "https://www.heartharena.com/tierlist"
    private const val NEUTRAL = "any"
    private const val END = "change-log"
    private const val FILE = "tierlist.json"
    private const val BUNDLED = "tierlist.html"
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** Anchor id on the page -> display name. */
    val CLASSES: Map<String, String> = linkedMapOf(
        "death-knight" to "Death Knight",
        "demon-hunter" to "Demon Hunter",
        "druid" to "Druid",
        "hunter" to "Hunter",
        "mage" to "Mage",
        "paladin" to "Paladin",
        "priest" to "Priest",
        "rogue" to "Rogue",
        "shaman" to "Shaman",
        "warlock" to "Warlock",
        "warrior" to "Warrior",
    )

    @Volatile
    private var data: Map<String, Map<String, CardScore>> = emptyMap()

    @Volatile
    var updatedAt: Long = 0L
        private set

    fun count(): Int = data.values.sumOf { it.size }

    fun countFor(slug: String): Int = forClass(slug).size

    fun isStale(): Boolean = count() == 0 || System.currentTimeMillis() - updatedAt > DAY_MS

    /** Scores to use when drafting [slug]: neutral list, overridden by the class's own section. */
    fun forClass(slug: String): Map<String, CardScore> {
        val out = LinkedHashMap<String, CardScore>()
        data[NEUTRAL]?.let { out.putAll(it) }
        data[slug]?.let { out.putAll(it) }
        return out
    }

    /** Every card name in the tier list, all classes. */
    fun allNames(): Set<String> = data.values.flatMapTo(HashSet()) { it.keys }

    /** Class id -> card names listed in that class's own section. */
    fun classSections(): Map<String, Set<String>> =
        data.filterKeys { it != NEUTRAL }.mapValues { it.value.keys }

    /** Load the cached copy. Returns true when something was loaded. */
    fun load(ctx: Context): Boolean {
        val f = File(ctx.filesDir, FILE)
        if (!f.exists()) return loadBundled(ctx)
        return try {
            val root = JSONObject(f.readText())
            val classes = root.getJSONObject("classes")
            val out = LinkedHashMap<String, Map<String, CardScore>>()
            for (slug in classes.keys()) {
                val arr = classes.getJSONArray(slug)
                val m = LinkedHashMap<String, CardScore>()
                for (i in 0 until arr.length()) {
                    val c = arr.getJSONArray(i)
                    val name = c.getString(0)
                    m[name] = CardScore(name, c.getInt(1), c.getBoolean(2))
                }
                out[slug] = m
            }
            data = out
            updatedAt = root.optLong("updatedAt", 0L)
            count() > 0 || loadBundled(ctx)
        } catch (e: Exception) {
            loadBundled(ctx)
        }
    }

    /**
     * Tier list page that the CI build downloaded into the APK (assets/tierlist.html).
     * Used until the app has downloaded a newer copy itself. updatedAt stays 0.
     */
    private fun loadBundled(ctx: Context): Boolean {
        return try {
            val html = ctx.assets.open(BUNDLED).bufferedReader().use { it.readText() }
            val parsed = parse(html)
            if (parsed.values.sumOf { it.size } == 0) return false
            data = parsed
            updatedAt = 0L
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Download + parse + cache. Call from a background thread. Throws on failure. */
    fun refresh(ctx: Context) {
        val conn = URL(PAGE).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/126.0 Mobile Safari/537.36"
        )
        conn.setRequestProperty("Accept", "text/html")
        val html = try {
            val code = conn.responseCode
            if (code != 200) throw IllegalStateException("HearthArena answered HTTP $code")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }

        val parsed = parse(html)
        val total = parsed.values.sumOf { it.size }
        if (total < 100) {
            throw IllegalStateException(
                "Only $total cards found - the page layout probably changed (see TierList.parse)"
            )
        }
        data = parsed
        updatedAt = System.currentTimeMillis()

        val classes = JSONObject()
        for ((slug, cards) in parsed) {
            val arr = JSONArray()
            for (c in cards.values) arr.put(JSONArray().put(c.name).put(c.score).put(c.drops))
            classes.put(slug, arr)
        }
        val root = JSONObject().put("updatedAt", updatedAt).put("classes", classes)
        File(ctx.filesDir, FILE).writeText(root.toString())
    }

    // ---------------------------------------------------------------- parsing

    fun parse(html: String): Map<String, Map<String, CardScore>> {
        val doc = Jsoup.parse(html)
        val sections = CLASSES.keys + NEUTRAL

        fun walk(entry: (Element) -> CardScore?): Map<String, Map<String, CardScore>> {
            val out = LinkedHashMap<String, MutableMap<String, CardScore>>()
            var current: String? = null
            for (el in doc.body().allElements) { // document order
                val id = el.id()
                if (id.isNotEmpty()) {
                    if (id in sections) current = id else if (id == END) current = null
                }
                val cur = current ?: continue
                val card = entry(el) ?: continue
                val m = out.getOrPut(cur) { LinkedHashMap() }
                if (!m.containsKey(card.name)) m[card.name] = card
            }
            return out
        }

        // Layout A: <dl><dt>Card name</dt><dd>score</dd></dl>
        val a = walk(::fromDl)
        if (a.values.sumOf { it.size } >= 100) return a
        // Layout B (fallback): innermost <li> whose text is "Card name [New] 111 [↓]"
        val b = walk(::fromLi)
        return if (b.values.sumOf { it.size } > a.values.sumOf { it.size }) b else a
    }

    private val NUMBER = Regex("-?\\d{1,3}")
    private val LI_TEXT = Regex("^(.+?)\\s*(-?\\d{1,3})\\s*↓?\\s*$")
    private val NEW_SUFFIX = Regex("\\s+New$", RegexOption.IGNORE_CASE)

    private fun fromDl(el: Element): CardScore? {
        if (el.tagName() != "dl") return null
        val dt = el.selectFirst("dt") ?: return null
        val dd = el.selectFirst("dd") ?: return null
        val score = NUMBER.find(dd.text())?.value?.toIntOrNull() ?: return null
        val name = cleanName(dt)
        if (name.isEmpty()) return null
        return CardScore(name, score, el.text().contains('↓'))
    }

    private fun fromLi(el: Element): CardScore? {
        if (el.tagName() != "li" || el.select("li").size != 1) return null
        val text = el.text().trim()
        val m = LI_TEXT.find(text) ?: return null
        val name = m.groupValues[1].replace(NEW_SUFFIX, "").trim()
        val score = m.groupValues[2].toIntOrNull() ?: return null
        if (name.isEmpty()) return null
        return CardScore(name, score, text.contains('↓'))
    }

    /** Card name without the "New" badge. */
    private fun cleanName(dt: Element): String {
        val c = dt.clone()
        c.children().toList().filter { it.text().trim().equals("new", ignoreCase = true) }
            .forEach { it.remove() }
        return c.text().replace(NEW_SUFFIX, "").trim()
    }
}
