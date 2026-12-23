package com.visionforgex.ads.internal

import com.visionforgex.ads.VfxFormat
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/** The ad-free pass offer (PROTOCOL.md, "pass"); absent unless the platform switched it on for this app. */
internal data class PassSettings(
    val id: String,
    val removes: Set<VfxFormat>,
    val watch: PassWatch?,
    val buy: PassBuy?,
    val prompt: PassPrompt,
)
internal data class PassWatch(val placement: String, val ads: Int, val hours: Int)
internal data class PassBuy(val product: String, val hours: Int)
internal data class PassPrompt(
    val afterFull: Int, val graceSessions: Int, val everyHours: Int, val maxPerDay: Int,
    val title: String, val body: String, val watchLabel: String, val buyLabel: String, val laterLabel: String,
)

internal object PassParser {
    private val ID = Regex("^p\\d{1,6}$")
    private val NAME = Regex("^[a-z0-9_]{1,40}$")
    private val PRODUCT = Regex("^[A-Za-z0-9][A-Za-z0-9._]{0,99}$")
    private val REMOVABLE = setOf(VfxFormat.INTERSTITIAL, VfxFormat.APP_OPEN, VfxFormat.BANNER, VfxFormat.NATIVE)

    /** The block, or null when it is absent or not usable (no way to get a pass, nothing to remove). */
    fun parse(o: JSONObject?): PassSettings? {
        o ?: return null
        val id = o.optString("id").takeIf { ID.matches(it) } ?: return null
        val removes = LinkedHashSet<VfxFormat>()
        o.optJSONArray("removes")?.let { a -> for (i in 0 until a.length()) VfxFormat.fromWire(a.optString(i))?.takeIf { it in REMOVABLE }?.let(removes::add) }
        if (removes.isEmpty()) return null
        val watch = o.optJSONObject("watch")?.let { w ->
            val pl = w.optString("placement")
            if (!NAME.matches(pl)) null else PassWatch(pl, w.optInt("ads", 1).coerceIn(1, 5), w.optInt("hours", 24).coerceIn(1, 720))
        }
        val buy = o.optJSONObject("buy")?.let { b ->
            val pr = b.optString("product")
            if (!PRODUCT.matches(pr)) null else PassBuy(pr, b.optInt("hours", 0).coerceIn(0, 8760))
        }
        if (watch == null && buy == null) return null
        val p = o.optJSONObject("prompt") ?: JSONObject()
        fun t(k: String, def: String, max: Int) = p.optString(k).trim().take(max).ifBlank { def }
        return PassSettings(id, removes, watch, buy, PassPrompt(
            afterFull = p.optInt("afterFull", 3).coerceIn(0, 20),
            graceSessions = p.optInt("graceSessions", 1).coerceIn(0, 20),
            everyHours = p.optInt("everyHours", 24).coerceIn(1, 168),
            maxPerDay = p.optInt("maxPerDay", 1).coerceIn(1, 5),
            title = t("title", "Enjoy the app without ads", 60), body = t("body", "Watch a short video and use the app with no ads for a while.", 160),
            watchLabel = t("watchLabel", "Watch a video", 28), buyLabel = t("buyLabel", "Remove ads", 28), laterLabel = t("laterLabel", "Not now", 20),
        ))
    }
}

/**
 * The pass on this device: until when it lasts (kept across restarts), which formats it removes (those the settings named
 * when it began, so a pass outlives the platform switching the offer off), the videos watched towards one, and when the
 * offer was last shown. It decides nothing about money: the platform's settings say when to offer and what a pass is.
 */
internal class PassState(private val store: KeyValueStore, private val clock: () -> Long, private val tz: () -> TimeZone = { TimeZone.getDefault() }) {
    /** When the pass ends (ms); [FOREVER] for good; 0 or past: none. */
    fun until(): Long = store.getLong(UNTIL, 0L)
    fun active(): Boolean = until() > clock()

    /** Whether the pass, now, keeps this format from showing. Rewarded formats never. */
    fun removes(f: VfxFormat, settings: PassSettings?): Boolean {
        if (f.isRewarded || !active()) return false
        val kept = store.getString(REMOVES)?.split(',')?.mapNotNull { VfxFormat.fromWire(it) }?.toSet()
        return f in (kept ?: settings?.removes ?: DEFAULT_REMOVES)
    }

    /**
     * Starts the pass, or makes it longer (hours from its current end, or from now): 0 hours = for good. Returns its end.
     * A pass given while one lasts keeps the formats it removed, adding the ones named now.
     */
    fun grant(hours: Int, settings: PassSettings?): Long {
        val now = clock()
        val from = maxOf(now, until())
        val end = if (hours <= 0 || until() == FOREVER) FOREVER else from + hours * 3_600_000L
        val was = if (active()) store.getString(REMOVES)?.split(',')?.mapNotNull { VfxFormat.fromWire(it) }?.toSet() ?: emptySet() else emptySet()
        val set = was + (settings?.removes ?: DEFAULT_REMOVES)
        store.putString(REMOVES, set.joinToString(",") { it.wire })
        store.putLong(UNTIL, end)
        store.putString(ENDED_SENT, null)
        store.putLong(WATCHED, 0)
        return end
    }

    /** Ends it now (a refund, or the app's own choice). */
    fun clear() { store.putLong(UNTIL, 0L); store.putString(REMOVES, null) }

    /** True once, the first time it is seen over (so "ended" is sent once). */
    fun takeEnded(): Boolean {
        val u = until()
        if (u == 0L || u > clock() || store.getString(ENDED_SENT) == "1") return false
        store.putString(ENDED_SENT, "1")
        return true
    }

    /** The videos watched towards a pass (they start again with a new offer). */
    fun watched(): Int = store.getLong(WATCHED, 0L).toInt()
    fun addWatched(): Int { val n = watched() + 1; store.putLong(WATCHED, n.toLong()); return n }

    /** A new offer from the platform (its id changed): its counts start again. */
    fun follow(s: PassSettings?) {
        if (s == null || store.getString(OFFER_ID) == s.id) return
        store.putString(OFFER_ID, s.id); store.putString(OFFERS, null); store.putLong(LAST_OFFER, 0L); store.putLong(WATCHED, 0L)
    }

    /**
     * Whether to offer now, by itself, after a full-screen ad: an offer, no pass, enough full-screen ads in this session,
     * not in the first sessions, not before [PassPrompt.everyHours] since the last, not more than [PassPrompt.maxPerDay]
     * a day, once a session, and a way to get it ([canWatch]: a video ready; or buying).
     */
    fun shouldOffer(s: PassSettings?, sessionNumber: Int, fullShownThisSession: Int, offeredThisSession: Boolean, canWatch: Boolean): String? {
        s ?: return "none"
        val p = s.prompt
        if (active()) return "active"
        if (p.afterFull <= 0) return "app_only"
        if (offeredThisSession) return "session"
        if (fullShownThisSession < p.afterFull) return "count"
        if (sessionNumber <= p.graceSessions) return "grace"
        val now = clock()
        if (now - store.getLong(LAST_OFFER, 0L) < p.everyHours * 3_600_000L) return "every"
        val day = dayOf(now)
        if (offers().count { dayOf(it) == day } >= p.maxPerDay) return "day"
        if (!canWatch && s.buy == null) return "no_way"
        return null
    }
    fun recordOffer() {
        val now = clock()
        store.putLong(LAST_OFFER, now)
        store.putString(OFFERS, (offers().filter { it > now - 2 * 86_400_000L }.takeLast(20) + now).joinToString(","))
    }

    private fun offers(): List<Long> = store.getString(OFFERS)?.split(',')?.mapNotNull { it.toLongOrNull() } ?: emptyList()
    private fun dayOf(t: Long): Int { val c = Calendar.getInstance(tz()); c.timeInMillis = t; return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR) }

    companion object {
        const val FOREVER = Long.MAX_VALUE
        val DEFAULT_REMOVES = setOf(VfxFormat.INTERSTITIAL, VfxFormat.APP_OPEN, VfxFormat.BANNER, VfxFormat.NATIVE)
        const val UNTIL = "vfx.pass.until"
        const val REMOVES = "vfx.pass.removes"
        const val ENDED_SENT = "vfx.pass.endedSent"
        const val WATCHED = "vfx.pass.watched"
        const val OFFER_ID = "vfx.pass.offer"
        const val OFFERS = "vfx.pass.offers"
        const val LAST_OFFER = "vfx.pass.lastOffer"
    }
}
