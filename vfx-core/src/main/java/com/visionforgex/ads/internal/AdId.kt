package com.visionforgex.ads.internal

import android.content.Context

/**
 * The device's advertising ID for ad revenue sent from VisionForgeX to Meta and TikTok (PROTOCOL.md, "adid"; 1.4.0).
 * Only when the platform asks for it, and only where the user allows it: never in an app directed at children or for
 * an under-age user, never when the device limits ad tracking (or answers the all-zero ID), and where the GDPR applies
 * only with TCF purpose 1 consent (storing and reading device information).
 */
internal object AdIdRules {
    private val UUID_RE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    /** The ID to send, or "" (none). */
    fun allowed(send: Boolean, child: Boolean, underAge: Boolean, gdprApplies: Boolean?, purposeConsents: String, limited: Boolean, id: String?): String {
        if (!send || child || underAge || limited) return ""
        if (gdprApplies == true && purposeConsents.firstOrNull() != '1') return ""
        val v = id?.trim().orEmpty()
        if (!UUID_RE.matches(v) || v.all { it == '0' || it == '-' }) return ""
        return v.lowercase()
    }
}

/** Reads Google's advertising ID through Google Play services, by reflection (vfx-core links no Google library). Off the main thread only. */
internal object AdIdReader {
    /** [id, limited] or null when Google Play services is not there. */
    fun read(ctx: Context): Pair<String, Boolean>? = try {
        val cls = Class.forName("com.google.android.gms.ads.identifier.AdvertisingIdClient")
        val info = cls.getMethod("getAdvertisingIdInfo", Context::class.java).invoke(null, ctx)
        if (info == null) null else {
            val id = info.javaClass.getMethod("getId").invoke(info) as? String
            val lat = info.javaClass.getMethod("isLimitAdTrackingEnabled").invoke(info) as? Boolean ?: true
            Pair(id ?: "", lat)
        }
    } catch (t: Throwable) { null }
}
