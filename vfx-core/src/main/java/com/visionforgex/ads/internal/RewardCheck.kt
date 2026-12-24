package com.visionforgex.ads.internal

import android.util.Base64

/**
 * Rewarded ad verification (PROTOCOL.md, "ssv"). Google's custom data carries "vfx1|<tag>|<placement>|<the app's own
 * data, base64url>", so the platform knows which app and placement a verified reward came from; the user ID is the
 * app's own name for the player, as Google sends it back.
 */
internal object RewardCheck {
    const val MAX_USER = 128
    const val MAX_DATA = 256

    /** Null when the platform has it off for this app (no tag). */
    fun options(tag: String, placement: String, userId: String, data: String): Pair<String, String>? {
        if (tag.isEmpty()) return null
        val enc = if (data.isEmpty()) "" else Base64.encodeToString(data.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        return userId to "vfx1|$tag|$placement|$enc"
    }

    /** What the app gave, kept to Google's limits: trimmed, cut to length; null becomes empty. */
    fun clean(userId: String?, data: String?): Pair<String, String> =
        (userId ?: "").trim().take(MAX_USER) to (data ?: "").take(MAX_DATA)
}
