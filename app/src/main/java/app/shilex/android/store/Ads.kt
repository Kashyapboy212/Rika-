package app.shilex.android.store

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.shilex.android.BuildConfig
import app.shilex.android.Diag
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AdMob for both builds: a small banner on JARVIS's Activity page and, rarely, a full-screen ad
 * at a natural break (a conversation just ended while JARVIS's own screen is open). Never in
 * hands-free mode (a full-screen ad needs a tap to close), never over other apps, never for
 * pass holders. Ads, consent and load failures never block anything: no ad simply shows.
 */
object Ads {
    private val started = AtomicBoolean(false)
    private val canRequest = MutableStateFlow(false)
    @Volatile private var interstitial: InterstitialAd? = null
    @Volatile private var loading = false

    /**
     * Google's consent check (UMP), at app start. Where the law needs an answer (EEA/UK) the
     * form is only offered in Settings, never forced on screen, so a user who can't touch the
     * phone is never stuck behind it; no ads load until it is answered.
     */
    fun updateConsent(activity: Activity) {
        val info = UserMessagingPlatform.getConsentInformation(activity)
        canRequest.value = info.canRequestAds()
        info.requestConsentInfoUpdate(
            activity,
            ConsentRequestParameters.Builder().build(),
            {
                Diag.i("ads: consent status ${info.consentStatus}")
                canRequest.value = info.canRequestAds()
                if (canRequest.value) preload(activity)
            },
            { Diag.w("ads: consent check failed (${it.errorCode})") },
        )
    }

    fun privacyOptionsRequired(context: Context): Boolean =
        UserMessagingPlatform.getConsentInformation(context).privacyOptionsRequirementStatus ==
            ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    /** Settings → "Ad privacy choices" (or the first consent form where the law requires one). */
    fun showPrivacyOptions(activity: Activity) {
        val info = UserMessagingPlatform.getConsentInformation(activity)
        val done = { _: com.google.android.ump.FormError? -> canRequest.value = info.canRequestAds() }
        if (info.consentStatus == ConsentInformation.ConsentStatus.REQUIRED) {
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { done(it) }
        } else {
            UserMessagingPlatform.showPrivacyOptionsForm(activity) { done(it) }
        }
    }

    private fun start(context: Context) {
        if (started.compareAndSet(false, true)) Thread { runCatching { MobileAds.initialize(context.applicationContext) } }.start()
    }

    /**
     * A conversation or command just finished while JARVIS's own screen is in front. Counts as
     * a user action; shows a full-screen ad only when [PassRules.interstitialAllowed] says so.
     */
    fun naturalBreak(activity: Activity, handsFree: Boolean, adFree: Boolean) {
        val prefs = activity.getSharedPreferences("ads", Context.MODE_PRIVATE)
        val today = java.time.LocalDate.now().toEpochDay()
        if (prefs.getLong("full_day", 0) != today) prefs.edit().putLong("full_day", today).putInt("full_count", 0).apply()
        val actions = prefs.getInt("actions", 0) + 1
        prefs.edit().putInt("actions", actions).apply()
        val now = System.currentTimeMillis()
        val allowed = canRequest.value && PassRules.interstitialAllowed(
            handsFree, adFree, actions, prefs.getLong("full_last", 0), prefs.getInt("full_count", 0), now,
        )
        val ad = interstitial
        if (!allowed) return
        if (ad == null) return preload(activity)
        interstitial = null
        prefs.edit().putLong("full_last", now).putInt("full_count", prefs.getInt("full_count", 0) + 1).putInt("actions", 0).apply()
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() = preload(activity)
            override fun onAdFailedToShowFullScreenContent(error: com.google.android.gms.ads.AdError) {
                Diag.i("ads: full-screen ad didn't show (${error.code})")
            }
        }
        Diag.i("ads: full-screen ad at a natural break")
        ad.show(activity)
    }

    /** Loads the next full-screen ad ahead of time, so it never appears late. */
    private fun preload(context: Context) {
        if (!canRequest.value || interstitial != null || loading) return
        start(context)
        loading = true
        InterstitialAd.load(
            context.applicationContext,
            BuildConfig.ADMOB_INTERSTITIAL_ID,
            AdRequest.Builder().build(),
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) {
                    loading = false
                    interstitial = ad
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    loading = false
                    Diag.i("ads: no full-screen ad (${error.code})")
                }
            },
        )
    }

    /**
     * A banner at a natural break inside JARVIS (the Activity history), only when [quiet]:
     * no listening, command, confirmation or numbers. Nothing needs closing.
     */
    @Composable
    fun Banner(quiet: Boolean, adFree: Boolean, modifier: Modifier = Modifier) {
        val context = LocalContext.current
        val allowedByConsent by canRequest.collectAsState()
        val prefs = remember { context.getSharedPreferences("ads", Context.MODE_PRIVATE) }
        var show by remember { mutableStateOf(false) }
        LaunchedEffect(quiet, adFree, allowedByConsent) {
            val today = java.time.LocalDate.now().toEpochDay()
            if (prefs.getLong("day", 0) != today) prefs.edit().putLong("day", today).putInt("count", 0).apply()
            val now = System.currentTimeMillis()
            show = allowedByConsent &&
                PassRules.adAllowed(quiet, adFree, prefs.getLong("last", 0), prefs.getInt("count", 0), now)
            if (show) {
                prefs.edit().putLong("last", now).putInt("count", prefs.getInt("count", 0) + 1).apply()
                start(context)
            }
        }
        if (!show || !quiet || adFree) return
        val width = LocalConfiguration.current.screenWidthDp
        val ad = remember {
            AdView(context).apply {
                adUnitId = BuildConfig.ADMOB_BANNER_ID
                setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, width))
                adListener = object : AdListener() {
                    override fun onAdFailedToLoad(error: LoadAdError) = Diag.i("ads: no ad (${error.code})")
                }
                loadAd(AdRequest.Builder().build())
            }
        }
        Column(modifier.fillMaxWidth().padding(top = 24.dp)) {
            Text("Ad", style = MaterialTheme.typography.labelSmall)
            AndroidView(modifier = Modifier.fillMaxWidth(), factory = { ad })
        }
        DisposableEffect(ad) { onDispose { ad.destroy() } }
    }
}
