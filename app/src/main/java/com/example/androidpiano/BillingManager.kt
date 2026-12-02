package com.example.androidpiano

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * Manages the one-time Google Play In-App Purchase ("dove_pro_unlock")
 * that removes the 3-track Free tier limit.
 */
class BillingManager(
    private val context: Context,
    private val onProStateChanged: (Boolean) -> Unit
) : PurchasesUpdatedListener {

    companion object {
        const val PRO_PRODUCT_ID = "dove_pro_unlock"
        const val FREE_MAX_TRACKS = 3
        private const val PREFS_NAME = "dove_billing"
        private const val KEY_PRO_UNLOCKED = "pro_unlocked"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isDebugBuild: Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    var isProUnlocked: Boolean = isDebugBuild || prefs.getBoolean(KEY_PRO_UNLOCKED, false)
        private set

    var proPriceLabel: String = "$9.99"
        private set

    private var productDetails: ProductDetails? = null
    private var isConnected = false

    private val billingClient: BillingClient = BillingClient.newBuilder(context)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
        )
        .build()

    fun startConnection() {
        if (billingClient.isReady) {
            queryProductAndPurchases()
            return
        }
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    isConnected = true
                    queryProductAndPurchases()
                } else {
                    isConnected = false
                }
            }

            override fun onBillingServiceDisconnected() {
                isConnected = false
            }
        })
    }

    fun destroy() {
        billingClient.endConnection()
    }

    private fun queryProductAndPurchases() {
        val productList = listOf(
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(PRO_PRODUCT_ID)
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        )
        val params = QueryProductDetailsParams.newBuilder().setProductList(productList).build()
        billingClient.queryProductDetailsAsync(params) { result, list ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK && list.isNotEmpty()) {
                productDetails = list.first()
                productDetails?.oneTimePurchaseOfferDetails?.formattedPrice?.let { price ->
                    proPriceLabel = price
                }
            }
        }
        restorePurchases(silent = true)
    }

    fun restorePurchases(silent: Boolean = false) {
        if (!billingClient.isReady) {
            if (!silent) {
                Toast.makeText(context, "Connecting to Google Play...", Toast.LENGTH_SHORT).show()
            }
            startConnection()
            return
        }
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        billingClient.queryPurchasesAsync(params) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                var owned = false
                for (p in purchases) {
                    if (handlePurchase(p)) owned = true
                }
                val effectiveOwned = isDebugBuild || owned
                if (effectiveOwned != isProUnlocked) {
                    setProUnlocked(effectiveOwned)
                }
                if (!silent) {
                    mainHandler.post {
                        Toast.makeText(
                            context,
                            if (owned) "Dove Pro purchase restored!" else "No previous Dove Pro purchase found.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    fun launchUpgradeFlow(activity: Activity) {
        if (!billingClient.isReady) {
            Toast.makeText(activity, "Google Play Billing unavailable right now. Trying to reconnect...", Toast.LENGTH_SHORT).show()
            startConnection()
            return
        }
        val details = productDetails
        if (details == null) {
            Toast.makeText(
                activity,
                "In-app product '$PRO_PRODUCT_ID' is not active yet in Google Play Console.",
                Toast.LENGTH_LONG
            ).show()
            queryProductAndPurchases()
            return
        }
        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .build()
                )
            )
            .build()
        billingClient.launchBillingFlow(activity, flowParams)
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        if (result.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
            var unlocked = isProUnlocked
            for (p in purchases) {
                if (handlePurchase(p)) unlocked = true
            }
            setProUnlocked(unlocked)
            if (unlocked) {
                mainHandler.post {
                    Toast.makeText(context, "Dove Pro unlocked! Unlimited tracks enabled.", Toast.LENGTH_LONG).show()
                }
            }
        } else if (result.responseCode == BillingClient.BillingResponseCode.USER_CANCELED) {
            mainHandler.post {
                Toast.makeText(context, "Purchase cancelled", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun handlePurchase(purchase: Purchase): Boolean {
        if (PRO_PRODUCT_ID !in purchase.products) return false
        if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED) {
            if (!purchase.isAcknowledged) {
                val ack = AcknowledgePurchaseParams.newBuilder()
                    .setPurchaseToken(purchase.purchaseToken)
                    .build()
                billingClient.acknowledgePurchase(ack) { }
            }
            return true
        }
        return false
    }

    private fun setProUnlocked(unlocked: Boolean) {
        val effectiveUnlocked = isDebugBuild || unlocked
        if (isProUnlocked == effectiveUnlocked) return
        isProUnlocked = effectiveUnlocked
        if (!isDebugBuild || unlocked) {
            prefs.edit().putBoolean(KEY_PRO_UNLOCKED, unlocked).apply()
        }
        mainHandler.post { onProStateChanged(effectiveUnlocked) }
    }
}
