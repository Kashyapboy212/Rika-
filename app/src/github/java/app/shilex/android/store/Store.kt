package app.shilex.android.store

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * GitHub APK: the same AdMob ads as the Play build ([Ads]), but no ad-free pass: Play Billing
 * only works for apps installed from Google Play, so no Buy button is shown that couldn't work.
 */
object Store {
    val state: StateFlow<PassState> = MutableStateFlow(PassState(adFree = false, canBuy = false))

    fun start(context: Context) = Unit

    fun refresh(context: Context) = Unit

    fun buy(activity: Activity): String? = "The ad-free pass is sold in the Google Play version."

    fun updateConsent(activity: Activity) = Ads.updateConsent(activity)

    fun privacyOptionsRequired(context: Context): Boolean = Ads.privacyOptionsRequired(context)

    fun showPrivacyOptions(activity: Activity) = Ads.showPrivacyOptions(activity)

    const val ADS = true

    @Composable
    fun AdBanner(quiet: Boolean, modifier: Modifier = Modifier) = Ads.Banner(quiet, adFree = false, modifier)
}
