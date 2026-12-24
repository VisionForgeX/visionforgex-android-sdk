package com.visionforgex.ads.internal

import android.content.Context
import java.lang.reflect.Proxy
import java.net.URLDecoder

/**
 * Lifetime value (PROTOCOL.md, "ltv"): where an install came from. The app's own answer wins
 * (VisionForgeX.setTrafficSource, e.g. from its AppsFlyer or Adjust attribution); otherwise Google Play's install
 * referrer, read once, when the app has Google's Install Referrer library (AppsFlyer, Adjust and Firebase bring it; the
 * SDK adds nothing to an app). Only the source and campaign names are sent, never a click ID.
 */
internal object TrafficSource {
    const val APP_SRC = "vfx_ts_src"
    const val APP_CMP = "vfx_ts_cmp"
    const val REFERRER = "vfx_ts_ref"
    const val TRIES = "vfx_ts_tries"
    const val MAX_TRIES = 3L

    /** Letters, digits and a few signs, trimmed and cut to length. */
    fun clean(s: String?, max: Int): String = (s ?: "").trim().filter { it.isLetterOrDigit() || it in " _.-()/|:+" }.take(max).trim()

    /** [source, campaign] from Google Play's referrer ("utm_source=…&utm_campaign=…"); a Google Ads click is "google". */
    fun parse(referrer: String): Pair<String, String> {
        val q = HashMap<String, String>()
        for (part in referrer.split('&')) {
            val i = part.indexOf('=')
            if (i <= 0) continue
            q[part.substring(0, i).trim().lowercase()] = try { URLDecoder.decode(part.substring(i + 1), "UTF-8") } catch (e: Exception) { part.substring(i + 1) }
        }
        var src = q["utm_source"].orEmpty()
        if (q.containsKey("gclid") || q.containsKey("gbraid") || q.containsKey("wbraid")) src = "google"
        if (src.isEmpty() && q["utm_medium"] == "organic") src = "organic"
        return clean(src, 40) to clean(q["utm_campaign"], 40)
    }

    /** What to send: the app's own source (and campaign) when it gave one, else the referrer's; ["", ""] when unknown. */
    fun current(store: KeyValueStore): Pair<String, String> {
        val s = store.getString(APP_SRC).orEmpty()
        if (s.isNotEmpty()) return s to store.getString(APP_CMP).orEmpty()
        val r = store.getString(REFERRER) ?: return "" to ""
        return parse(r)
    }

    fun setApp(store: KeyValueStore, source: String?, campaign: String?) {
        val s = clean(source, 40)
        store.putString(APP_SRC, s.ifEmpty { null })
        store.putString(APP_CMP, if (s.isEmpty()) null else clean(campaign, 40).ifEmpty { null })
    }

    /** Reads Google Play's referrer once (at most MAX_TRIES times while Play does not answer) and keeps it. */
    fun readReferrerOnce(context: Context, store: KeyValueStore) {
        if (store.getString(REFERRER) != null) return
        val tries = store.getLong(TRIES, 0)
        if (tries >= MAX_TRIES) return
        store.putLong(TRIES, tries + 1)
        PlayReferrer.read(context) { ref -> if (ref != null) store.putString(REFERRER, ref) }
    }
}

/**
 * Google's Install Referrer library, found by name: nothing happens when the app does not have it. `done` gets the
 * referrer, "" when Play has none to give (not supported), or null to try again on a later start.
 */
internal object PlayReferrer {
    fun read(context: Context, done: (String?) -> Unit) {
        try {
            val clientCls = Class.forName("com.android.installreferrer.api.InstallReferrerClient")
            val listenerCls = Class.forName("com.android.installreferrer.api.InstallReferrerStateListener")
            val builder = clientCls.getMethod("newBuilder", Context::class.java).invoke(null, context.applicationContext)
            val client = builder.javaClass.getMethod("build").invoke(builder)
            var answered = false
            val listener = Proxy.newProxyInstance(listenerCls.classLoader, arrayOf(listenerCls)) { proxy, m, args ->
                when (m.name) {
                    "onInstallReferrerSetupFinished" -> {
                        var ref: String? = null
                        try {
                            when (args?.getOrNull(0) as? Int) {
                                0 -> { val d = clientCls.getMethod("getInstallReferrer").invoke(client); ref = d.javaClass.getMethod("getInstallReferrer").invoke(d) as? String ?: "" }   // OK
                                2 -> ref = ""   // FEATURE_NOT_SUPPORTED: there never will be one
                            }
                        } catch (_: Throwable) {}
                        try { clientCls.getMethod("endConnection").invoke(client) } catch (_: Throwable) {}
                        if (!answered) { answered = true; done(ref) }
                        null
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "VisionForgeX PlayReferrer"
                    else -> null
                }
            }
            clientCls.getMethod("startConnection", listenerCls).invoke(client, listener)
        } catch (_: ClassNotFoundException) {
            done("")   // the app does not have the library: nothing to read, never asked again
        } catch (_: Throwable) {
            done(null)
        }
    }
}
