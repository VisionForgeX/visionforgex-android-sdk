package com.visionforgex.ads.internal

import org.json.JSONArray
import org.json.JSONObject

/**
 * A Prebid native bid (OpenRTB Native 1.2 response), read into what the SDK draws (1.8.0, PROTOCOL.md "prebid").
 *
 * The platform's native request asks for these asset ids, and the SDK draws by the same ids:
 *   1 title (required) · 2 main image (required) · 3 icon · 4 description · 5 sponsored by · 6 call to action.
 * A bid without a title and a main image over https is not drawn (the auction still ran; Ad Manager then shows nothing
 * from it and the view stays empty). Everything the bidder asks to be told: its impression trackers (imptrackers, and the
 * image-pixel event trackers for impressions) and its click trackers.
 */
internal class NativeBid(
    val title: String,
    val image: String,
    val icon: String,
    val body: String,
    val sponsor: String,
    val cta: String,
    val click: String,
    val clickTrackers: List<String>,
    val impTrackers: List<String>,
    val privacy: String,
) {
    companion object {
        private const val MAX = 20

        fun parse(adm: String): NativeBid? {
            if (adm.isBlank()) return null
            val root = try { JSONObject(adm) } catch (e: Exception) { return null }
            val n = root.optJSONObject("native") ?: root   // 1.0 and 1.1 wrap the response in "native"; 1.2 may not
            val assets = n.optJSONArray("assets") ?: return null
            var title = ""; var image = ""; var icon = ""; var body = ""; var sponsor = ""; var cta = ""
            for (i in 0 until minOf(assets.length(), MAX)) {
                val a = assets.optJSONObject(i) ?: continue
                when (a.optInt("id", -1)) {
                    1 -> title = a.optJSONObject("title")?.optString("text").orEmpty()
                    2 -> image = a.optJSONObject("img")?.optString("url").orEmpty()
                    3 -> icon = a.optJSONObject("img")?.optString("url").orEmpty()
                    4 -> body = a.optJSONObject("data")?.optString("value").orEmpty()
                    5 -> sponsor = a.optJSONObject("data")?.optString("value").orEmpty()
                    6 -> cta = a.optJSONObject("data")?.optString("value").orEmpty()
                }
            }
            title = title.trim().take(90)
            if (title.isEmpty() || !https(image)) return null
            val link = n.optJSONObject("link") ?: JSONObject()
            val imp = ArrayList<String>()
            urls(n.optJSONArray("imptrackers"), imp)
            n.optJSONArray("eventtrackers")?.let { et ->
                for (i in 0 until minOf(et.length(), MAX)) {
                    val e = et.optJSONObject(i) ?: continue
                    if (e.optInt("event") == 1 && e.optInt("method") == 1) e.optString("url").takeIf(::web)?.let(imp::add)   // impression, image pixel
                }
            }
            val clicks = ArrayList<String>()
            urls(link.optJSONArray("clicktrackers"), clicks)
            return NativeBid(title, image, icon.takeIf(::https).orEmpty(), body.trim().take(200), sponsor.trim().take(40), cta.trim().take(25),
                link.optString("url").takeIf(::openable).orEmpty(), clicks.distinct(), imp.distinct(), n.optString("privacy").takeIf(::web).orEmpty())
        }

        private fun urls(a: JSONArray?, out: MutableList<String>) { a ?: return; for (i in 0 until minOf(a.length(), MAX)) a.optString(i).takeIf(::web)?.let(out::add) }
        private fun https(u: String) = u.startsWith("https://") && u.length <= 2000
        private fun web(u: String) = (u.startsWith("https://") || u.startsWith("http://")) && u.length <= 2000
        /** Where a click may go: the web, or a store listing. Nothing else is opened (no intent: or file: links from a bid). */
        fun openable(u: String) = web(u) || u.startsWith("market://")
    }
}
