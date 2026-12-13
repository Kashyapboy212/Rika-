package app.shilex.android.store

import android.app.Activity
import android.content.Context
import app.shilex.android.BuildConfig
import app.shilex.android.Diag
import app.shilex.android.data.UsageStats
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The ₹99 ad-free pass: a Play subscription product with one **prepaid** base plan of 12 months.
 * Prepaid plans never renew or charge by themselves; buying again tops the time up.
 *
 * Access counts only after the publisher's backend ([BuildConfig.VERIFY_URL]) checked the
 * purchase with the Play Developer API, acknowledged it, and returned a receipt it signed
 * ([PassRules.receiptValid]). That receipt is kept so the pass works offline until it expires;
 * it is re-checked daily online, which catches refunds and revocations. No backend configured:
 * nothing is sold. The purchase token goes only to that backend, never to logs or statistics.
 */
class PlayPass(private val context: Context) {
    private val prefs = context.getSharedPreferences("pass", Context.MODE_PRIVATE)
    private val io = Executors.newSingleThreadExecutor { Thread(it, "pass") }
    private val http = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
    private val canVerify = BuildConfig.VERIFY_URL.startsWith("https://") && BuildConfig.VERIFY_PUBLIC_KEY.isNotBlank()
    private var details: ProductDetails? = null

    private val _state = MutableStateFlow(PassState(canBuy = false))
    val state: StateFlow<PassState> = _state.asStateFlow()

    private val client = BillingClient.newBuilder(context)
        .setListener { result, purchases -> if (result.responseCode == BillingClient.BillingResponseCode.OK) handle(purchases.orEmpty(), fromQuery = false) }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().enablePrepaidPlans().build())
        .enableAutoServiceReconnection()
        .build()

    init {
        applySavedReceipt()
    }

    fun connect() {
        if (client.isReady) return refresh()
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                    Diag.w("pass: Play Billing unavailable (${result.responseCode})")
                    return
                }
                loadPrice()
                refresh()
            }

            override fun onBillingServiceDisconnected() = Diag.i("pass: Play Billing disconnected")
        })
    }

    fun refresh() {
        if (!client.isReady) return
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) handle(purchases, fromQuery = true)
        }
    }

    /** Opens Play's own purchase sheet. Returns a message when it can't. */
    fun buy(activity: Activity): String? {
        if (!canVerify) return "The ad-free pass isn't available yet."
        val product = details ?: return "Google Play isn't reachable right now. Try again later."
        val offer = product.subscriptionOfferDetails?.firstOrNull { it.basePlanId == BASE_PLAN } ?: return "The pass isn't on sale right now."
        val params = BillingFlowParams.newBuilder().setProductDetailsParamsList(
            listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product).setOfferToken(offer.offerToken).build()),
        ).build()
        val result = client.launchBillingFlow(activity, params)
        return if (result.responseCode == BillingClient.BillingResponseCode.OK) null else "Google Play couldn't start the purchase."
    }

    private fun loadPrice() {
        val query = QueryProductDetailsParams.newBuilder().setProductList(
            listOf(QueryProductDetailsParams.Product.newBuilder().setProductId(PRODUCT).setProductType(BillingClient.ProductType.SUBS).build()),
        ).build()
        client.queryProductDetailsAsync(query) { result, found ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
            details = found.productDetailsList.firstOrNull()
            val price = details?.subscriptionOfferDetails?.firstOrNull { it.basePlanId == BASE_PLAN }
                ?.pricingPhases?.pricingPhaseList?.firstOrNull()?.formattedPrice
            _state.update { it.copy(price = price, canBuy = canVerify && price != null && !it.adFree) }
        }
    }

    private fun handle(purchases: List<Purchase>, fromQuery: Boolean) {
        val ours = purchases.filter { PRODUCT in it.products }
        val pending = ours.any { it.purchaseState == Purchase.PurchaseState.PENDING }
        _state.update { it.copy(pending = pending, status = if (pending) "Payment pending. The pass starts once Google Play confirms it." else it.status) }
        val bought = ours.firstOrNull { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        if (bought == null) {
            // Play lists active prepaid plans only: none means expired, refunded or never bought.
            if (fromQuery && !pending) clearReceipt()
            return
        }
        val hash = PassRules.tokenHash(bought.purchaseToken)
        val fresh = prefs.getString("hash", null) == hash && System.currentTimeMillis() - prefs.getLong("checked", 0) < PassRules.RECHECK_MS
        if (fresh && state.value.adFree) return
        io.execute { verify(bought, hash) }
    }

    /** Asks the backend; a valid signed receipt is the only thing that turns ads off. */
    private fun verify(purchase: Purchase, hash: String) {
        if (!canVerify) return
        val body = JSONObject()
            .put("packageName", context.packageName)
            .put("productId", PRODUCT)
            .put("purchaseToken", purchase.purchaseToken)
            .toString().toRequestBody("application/json".toMediaType())
        val reply = runCatching {
            http.newCall(Request.Builder().url(BuildConfig.VERIFY_URL).post(body).build()).execute().use { response ->
                if (!response.isSuccessful) null else JSONObject(response.body?.string().orEmpty())
            }
        }.getOrElse {
            // Offline or backend down: keep any saved receipt until it expires; try again later.
            Diag.w("pass: verification unreachable (${it.javaClass.simpleName})")
            return
        }
        if (reply == null || !reply.optBoolean("active")) {
            Diag.i("pass: backend says not active")
            clearReceipt()
            return
        }
        val expires = reply.optLong("expiresAt")
        val signature = reply.optString("signature")
        if (reply.optString("tokenHash") != hash ||
            !PassRules.receiptValid(BuildConfig.VERIFY_PUBLIC_KEY, context.packageName, hash, expires, signature, System.currentTimeMillis())
        ) {
            Diag.w("pass: receipt failed verification")
            return
        }
        prefs.edit().putString("hash", hash).putLong("expires", expires).putString("sig", signature)
            .putLong("checked", System.currentTimeMillis()).apply()
        if (!purchase.isAcknowledged) {
            // The backend acknowledges; this is a harmless second try so Play never refunds a valid pass.
            client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()) { }
        }
        val wasAdFree = state.value.adFree
        applySavedReceipt()
        if (!wasAdFree && state.value.adFree) UsageStats.adFreeVerified(context)
    }

    private fun applySavedReceipt() {
        val hash = prefs.getString("hash", null)
        val expires = prefs.getLong("expires", 0)
        val valid = hash != null && PassRules.receiptValid(
            BuildConfig.VERIFY_PUBLIC_KEY, context.packageName, hash, expires, prefs.getString("sig", "").orEmpty(), System.currentTimeMillis(),
        )
        _state.update {
            it.copy(
                adFree = valid,
                expiresAt = if (valid) expires else null,
                status = if (valid) "Ad-free until ${DateFormat.getDateInstance().format(Date(expires))}. Buy again any time to add 12 months." else it.status,
                canBuy = canVerify && it.price != null,
            )
        }
    }

    private fun clearReceipt() {
        prefs.edit().clear().apply()
        _state.update { it.copy(adFree = false, expiresAt = null, status = "") }
    }

    companion object {
        /** Play Console: subscription product id, and its prepaid 12-month base plan (₹99). */
        const val PRODUCT = "ad_free_pass"
        const val BASE_PLAN = "prepaid-12-months"
    }
}
