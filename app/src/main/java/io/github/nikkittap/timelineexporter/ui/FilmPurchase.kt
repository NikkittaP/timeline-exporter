package io.github.nikkittap.timelineexporter.ui

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.core.content.edit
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

/**
 * The one thing sold for good: the Passport style and films without the app's
 * name. Unlike the tips next door (see [TipJarViewModel]) it is acknowledged,
 * never consumed, so Play gives it back on a new phone. What Play last said is
 * remembered, for someone without a connection.
 */
internal class FilmPurchase(context: Context) {
    /** [price] is null while Play has not said it, or sells nothing here. */
    data class State(val owned: Boolean, val price: String? = null)

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("film", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(State(owned = prefs.getBoolean(KEY_OWNED, false)))
    val state: StateFlow<State> = _state.asStateFlow()

    private var details: ProductDetails? = null

    private val client = BillingClient.newBuilder(app)
        .setListener { result, purchases ->
            when (result.responseCode) {
                BillingClient.BillingResponseCode.OK -> purchases?.forEach(::take)
                BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> refresh()
                else -> Log.i(TAG, "No purchase: ${result.responseCode} ${result.debugMessage}")
            }
        }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    fun connect() {
        if (client.isReady) return refresh()
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) return refresh()
                Log.w(TAG, "No billing: ${result.responseCode} ${result.debugMessage}")
            }

            // The library reconnects by itself, see TipJarViewModel.
            override fun onBillingServiceDisconnected() = Unit
        })
    }

    private fun refresh() {
        client.queryPurchasesAsync(
            QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build(),
        ) { result, purchases ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK) return@queryPurchasesAsync
            val mine = purchases.filter { PRODUCT in it.products }
            // A refund takes it back; a payment still pending does not count yet.
            if (mine.none { it.purchaseState == Purchase.PurchaseState.PURCHASED }) own(false)
            mine.forEach(::take)
        }
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PRODUCT)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        client.queryProductDetailsAsync(
            QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build(),
        ) { result, found ->
            // The price known so far outlives a lost connection.
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                Log.w(TAG, "No price: ${result.responseCode} ${result.debugMessage}")
                return@queryProductDetailsAsync
            }
            // 3 is "not found", which for some hours is also what a new product gets.
            found.unfetchedProductList.forEach { Log.w(TAG, "Not on sale: ${it.productId}, status ${it.statusCode}") }
            details = found.productDetailsList.firstOrNull()
            _state.value = _state.value.copy(price = details?.oneTimePurchaseOfferDetails?.formattedPrice)
        }
    }

    fun buy(activity: Activity) {
        val product = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details ?: return).build()
        client.launchBillingFlow(
            activity, BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(product)).build(),
        )
    }

    private fun take(purchase: Purchase) {
        if (PRODUCT !in purchase.products || purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return
        own(true)
        // Play refunds what is not acknowledged within three days.
        if (!purchase.isAcknowledged) {
            val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()
            client.acknowledgePurchase(params) { if (it.responseCode != 0) Log.w(TAG, "Not acknowledged: ${it.debugMessage}") }
        }
    }

    private fun own(owned: Boolean) {
        prefs.edit { putBoolean(KEY_OWNED, owned) }
        _state.value = _state.value.copy(owned = owned)
    }

    fun close() = client.endConnection()

    companion object {
        /** Must match the product in Play Console: one-time, not consumable. */
        const val PRODUCT = "trip_video"
        private const val KEY_OWNED = "owned"
        private const val TAG = "FilmPurchase"
    }
}
