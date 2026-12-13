package app.shilex.android.store

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** The ad-free pass as the screens see it. */
data class PassState(
    val adFree: Boolean = false,
    /** Short status line ("Ad-free until 3 Dec 2027", "Payment pending"). */
    val status: String = "",
    /** The localized price Play returned, e.g. "₹99.00"; null until known (or not sold here). */
    val price: String? = null,
    val pending: Boolean = false,
    val expiresAt: Long? = null,
    /** False on GitHub installs, or while purchase verification isn't set up: no Buy button then. */
    val canBuy: Boolean = false,
)

/**
 * Pure rules for the pass and the ads, unit-tested without Play:
 *  - a pass counts only with a verification receipt signed by the publisher's backend, which
 *    checked the purchase with Google; the phone can't make one up (no local toggle);
 *  - ads show rarely and only at a quiet moment.
 */
object PassRules {
    /** What the backend signs: package, a hash of the purchase token (the token itself never leaves Play/back end logs), expiry. */
    fun receiptText(packageName: String, tokenHash: String, expiresAt: Long) = "$packageName|$tokenHash|$expiresAt"

    fun tokenHash(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

    /**
     * True if [signature] (base64, ECDSA P-256 / SHA-256) over [receiptText] verifies with the
     * backend's [publicKey] (base64 X.509) and the pass hasn't expired at [now].
     */
    fun receiptValid(publicKey: String, packageName: String, tokenHash: String, expiresAt: Long, signature: String, now: Long): Boolean {
        if (publicKey.isBlank() || expiresAt <= now) return false
        return runCatching {
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKey)))
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(key)
                update(receiptText(packageName, tokenHash, expiresAt).toByteArray())
                verify(Base64.getDecoder().decode(signature))
            }
        }.getOrDefault(false)
    }

    /** Re-ask the backend this often while online (catches refunds and revocations). */
    const val RECHECK_MS = 24 * 60 * 60_000L

    /**
     * Ad frequency cap: at most [MAX_PER_DAY] banners a day, [MIN_GAP_MS] apart, and never
     * during listening, a command, a confirmation, numbers on screen, a locked phone or for
     * pass holders. [shownToday] / [lastShown] come from the caller's storage.
     */
    fun adAllowed(quiet: Boolean, adFree: Boolean, lastShown: Long, shownToday: Int, now: Long): Boolean =
        quiet && !adFree && shownToday < MAX_PER_DAY && now - lastShown >= MIN_GAP_MS

    const val MAX_PER_DAY = 3
    const val MIN_GAP_MS = 30 * 60_000L

    /**
     * Full-screen ad cap (AdMob: at natural breaks, never more than one per two user actions):
     * at least [MIN_ACTIONS] finished conversations since the last one, [MIN_GAP_MS] apart,
     * [MAX_FULL_PER_DAY] a day. Never in hands-free mode: closing it needs a tap.
     */
    fun interstitialAllowed(handsFree: Boolean, adFree: Boolean, actionsSince: Int, lastShown: Long, shownToday: Int, now: Long): Boolean =
        !handsFree && !adFree && actionsSince >= MIN_ACTIONS && shownToday < MAX_FULL_PER_DAY && now - lastShown >= MIN_GAP_MS

    const val MIN_ACTIONS = 2
    const val MAX_FULL_PER_DAY = 2
}
