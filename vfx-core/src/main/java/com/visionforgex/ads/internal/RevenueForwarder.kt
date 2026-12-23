package com.visionforgex.ads.internal

import android.content.Context
import android.os.Bundle
import com.visionforgex.ads.VfxFormat

/**
 * Where each impression's revenue also goes (PROTOCOL.md, "mmp"); all off unless the platform says so. AppsFlyer and
 * Adjust are attribution tools; Firebase (for Google Ads), Meta and TikTok are the ad networks themselves, through
 * their own SDKs in the app (1.4.0). [tiktok] is the event name, empty when off.
 */
internal data class Mmp(val appsflyer: Boolean = false, val adjust: Boolean = false, val firebase: Boolean = false, val meta: Boolean = false, val tiktok: String = "") {
    val any: Boolean get() = appsflyer || adjust || firebase || meta || tiktok.isNotEmpty()
}

/**
 * Sends Google's paid event (what one impression earned) to the attribution tool the app already runs: AppsFlyer
 * (6.15 or newer: `logAdRevenue`) and/or Adjust (`trackAdRevenue`, source `admob_sdk`). Whether to is the platform's
 * setting; this only carries it out.
 *
 * By reflection: VisionForgeX depends on neither, and an app without one is unchanged. The app starts the tool itself,
 * as its own guide says; VisionForgeX never starts or configures it. A tool switched on but not in the app is said
 * once in the log, never thrown.
 */
internal class RevenueForwarder(private val find: (String) -> Class<*>? = ::findClass, private val context: () -> Context? = { null }) {
    private val said = HashSet<String>()

    /** The tools the revenue reached (empty when none was on, or none is in the app). */
    fun forward(mmp: Mmp, placement: String, format: VfxFormat, unit: String, micros: Long, currency: String, source: String?): List<String> {
        if (!mmp.any || micros <= 0 || !CURRENCY.matches(currency)) return emptyList()
        val value = micros / 1_000_000.0
        val out = ArrayList<String>(2)
        if (mmp.appsflyer) attempt("AppsFlyer", "AppsFlyer 6.15 or newer") { appsFlyer(placement, format, unit, value, currency, source) }?.let(out::add)
        if (mmp.adjust) attempt("Adjust", "Adjust") { adjust(placement, unit, value, currency) }?.let(out::add)
        if (mmp.firebase) attempt("Firebase", "Google Analytics for Firebase") { firebase(placement, format, unit, value, currency, source) }?.let(out::add)
        if (mmp.meta) attempt("Meta", "the Facebook SDK") { meta(format, value, currency) }?.let(out::add)
        if (mmp.tiktok.isNotEmpty()) attempt("TikTok", "the TikTok Business SDK") { tiktok(mmp.tiktok, format, value, currency) }?.let(out::add)
        return out
    }

    /** Runs one tool's call; its name when it went, null when the tool is missing or refused (said once). */
    private fun attempt(name: String, what: String, call: () -> Boolean): String? {
        val ok = try { call() } catch (t: Throwable) {
            if (said.add("$name-error")) VLog.w("Ad revenue could not be sent to $name: ${t.javaClass.simpleName}${t.message?.let { ": $it" } ?: ""}")
            return null
        }
        if (!ok) { if (said.add("$name-missing")) VLog.w("The platform sends ad revenue to $name, but $what is not in the app: nothing is sent to it."); return null }
        if (said.add("$name-ok")) VLog.i("Ad revenue goes to $name too")
        return name
    }

    private fun appsFlyer(placement: String, format: VfxFormat, unit: String, value: Double, currency: String, source: String?): Boolean {
        val dataClass = find("com.appsflyer.AFAdRevenueData") ?: return false
        val netClass = find("com.appsflyer.MediationNetwork") ?: return false
        val lib = find("com.appsflyer.AppsFlyerLib") ?: return false
        val admob = netClass.enumConstants?.firstOrNull { (it as Enum<*>).name == "GOOGLE_ADMOB" } ?: return false
        val data = dataClass.getConstructor(String::class.java, netClass, String::class.java, Double::class.javaPrimitiveType)
            .newInstance(monetizationNetwork(source), admob, currency, value)
        val scheme = find("com.appsflyer.AdRevenueScheme")
        fun key(field: String, fallback: String): String = (try { scheme?.getField(field)?.get(null) as? String } catch (e: Exception) { null }) ?: fallback
        val extra: Map<String, Any> = linkedMapOf(key("AD_UNIT", "ad_unit") to unit, key("AD_TYPE", "ad_type") to format.wire, key("PLACEMENT", "placement") to placement)
        val instance = lib.getMethod("getInstance").invoke(null)
        lib.getMethod("logAdRevenue", dataClass, Map::class.java).invoke(instance, data, extra)
        return true
    }

    private fun adjust(placement: String, unit: String, value: Double, currency: String): Boolean {
        val revClass = find("com.adjust.sdk.AdjustAdRevenue") ?: return false
        val adjust = find("com.adjust.sdk.Adjust") ?: return false
        val rev = revClass.getConstructor(String::class.java).newInstance("admob_sdk")
        val set = try { revClass.getMethod("setRevenue", Double::class.javaObjectType, String::class.java) } catch (e: NoSuchMethodException) { revClass.getMethod("setRevenue", Double::class.javaPrimitiveType, String::class.java) }
        set.invoke(rev, value, currency)
        for ((m, v) in listOf("setAdRevenueUnit" to unit, "setAdRevenuePlacement" to placement)) try { revClass.getMethod(m, String::class.java).invoke(rev, v) } catch (e: NoSuchMethodException) { }
        adjust.getMethod("trackAdRevenue", revClass).invoke(null, rev)
        return true
    }

    /** Google's ad_impression, logged to Firebase in the app (Firebase linked to Google Ads makes it a conversion value). */
    private fun firebase(placement: String, format: VfxFormat, unit: String, value: Double, currency: String, source: String?): Boolean {
        val cls = find("com.google.firebase.analytics.FirebaseAnalytics") ?: return false
        val ctx = context() ?: return false
        val fa = cls.getMethod("getInstance", Context::class.java).invoke(null, ctx) ?: return false
        val b = Bundle().apply {
            putString("ad_platform", "Google Ad Manager"); putString("ad_source", source?.takeIf { it.isNotBlank() } ?: "Google Ad Manager")
            putString("ad_format", format.wire); putString("ad_unit_name", unit); putString("currency", currency); putDouble("value", value)
            putString("vfx_placement", placement)
        }
        cls.getMethod("logEvent", String::class.java, Bundle::class.java).invoke(fa, "ad_impression", b)
        return true
    }

    private var metaLogger: Any? = null
    /** Meta's AdImpression with its value, through the Facebook SDK in the app. */
    private fun meta(format: VfxFormat, value: Double, currency: String): Boolean {
        val cls = find("com.facebook.appevents.AppEventsLogger") ?: return false
        val logger = metaLogger ?: (context()?.let { cls.getMethod("newLogger", Context::class.java).invoke(null, it) } ?: return false).also { metaLogger = it }
        val b = Bundle().apply { putString("fb_currency", currency); putString("ad_type", format.wire) }
        cls.getMethod("logEvent", String::class.java, Double::class.javaPrimitiveType, Bundle::class.java).invoke(logger, "AdImpression", value, b)
        return true
    }

    /** TikTok's in-app ad impression (or impression-level ad revenue) with its value, through the TikTok Business SDK. */
    private fun tiktok(event: String, format: VfxFormat, value: Double, currency: String): Boolean {
        val sdk = find("com.tiktok.TikTokBusinessSdk") ?: return false
        val props = org.json.JSONObject().put("value", value).put("currency", currency).put("content_type", format.wire)
        try { sdk.getMethod("trackEvent", String::class.java, org.json.JSONObject::class.java).invoke(null, event, props); return true } catch (e: NoSuchMethodException) { }
        // newer SDKs: TTBaseEvent.newBuilder(event).addProperty(k, v).build(), then trackTTEvent
        val base = find("com.tiktok.appevents.base.TTBaseEvent") ?: return false
        var builder = base.getMethod("newBuilder", String::class.java).invoke(null, event) ?: return false
        val add = builder.javaClass.getMethod("addProperty", String::class.java, Any::class.java)
        for (k in props.keys()) builder = add.invoke(builder, k, props.get(k)) ?: builder
        val ev = builder.javaClass.getMethod("build").invoke(builder)
        sdk.getMethod("trackTTEvent", base).invoke(null, ev)
        return true
    }

    companion object {
        private val CURRENCY = Regex("^[A-Z]{3}$")

        /** The network that served the ad, as AppsFlyer names networks: Google's own is "googleadmob"; a partner, its name in lower case. */
        fun monetizationNetwork(source: String?): String {
            val s = source?.trim().orEmpty()
            if (s.isEmpty() || Regex("google|admob|ad ?manager|ad ?exchange", RegexOption.IGNORE_CASE).containsMatchIn(s)) return "googleadmob"
            return s.lowercase().replace(Regex("[^a-z0-9]"), "").ifEmpty { "googleadmob" }.take(40)
        }

        private fun findClass(name: String): Class<*>? = try { Class.forName(name) } catch (e: ClassNotFoundException) { null } catch (e: LinkageError) { null }
    }
}
