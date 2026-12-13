package app.shilex.android.store

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.StateFlow

/**
 * Play build: ads ([Ads]) and the ₹99 ad-free pass ([PlayPass]). Ads, consent and billing
 * failures never block anything: no ad simply shows.
 */
object Store {
    @Volatile private var pass: PlayPass? = null

    val state: StateFlow<PassState> get() = passFor(null).state

    private fun passFor(context: Context?): PlayPass =
        pass ?: synchronized(this) { pass ?: PlayPass(context!!.applicationContext).also { pass = it } }

    /** App start: billing connects, a saved receipt applies offline, consent info refreshes. */
    fun start(context: Context) {
        passFor(context).connect()
    }

    /** Back on screen: re-check purchases (pending ones completing, refunds, expiry). */
    fun refresh(context: Context) = passFor(context).refresh()

    fun buy(activity: Activity): String? = passFor(activity).buy(activity)

    fun updateConsent(activity: Activity) = Ads.updateConsent(activity)

    fun privacyOptionsRequired(context: Context): Boolean = Ads.privacyOptionsRequired(context)

    fun showPrivacyOptions(activity: Activity) = Ads.showPrivacyOptions(activity)

    const val ADS = true

    /** A banner on JARVIS's Activity page (see [Ads.Banner]); none for pass holders. */
    @Composable
    fun AdBanner(quiet: Boolean, modifier: Modifier = Modifier) {
        val adFree = state.collectAsState().value.adFree
        Ads.Banner(quiet, adFree, modifier)
    }
}
