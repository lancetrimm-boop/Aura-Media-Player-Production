package com.example.data.billing

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.android.billingclient.api.*
import com.example.data.entitlement.EntitlementRepository
import com.example.data.entitlement.SubscriptionType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Production-ready Google Play Subscription Billing Manager for Aura Pro.
 * Supports Monthly ($5.99/mo) and Annual ($49.99/yr) subscriptions, 7-day trials,
 * purchase acknowledgment, reconnection, and restoration.
 */
sealed class BillingLaunchResult {
    data class Success(val billingResult: BillingResult) : BillingLaunchResult()
    data class BillingNotReady(val message: String = "Billing service is not ready. Please check connection.") : BillingLaunchResult()
    data class ProductDetailsLoading(val message: String = "Subscription details are still loading. Please retry in a moment.") : BillingLaunchResult()
    data class OfferTokenUnavailable(val message: String = "Subscription offer is currently unavailable.") : BillingLaunchResult()
    data class LaunchFailed(val billingResult: BillingResult) : BillingLaunchResult()
}

enum class SubscriptionQueryState {
    LOADING,
    READY,
    UNAVAILABLE
}

class BillingManager(
    private val context: Context,
    private val entitlementRepository: EntitlementRepository,
    private val scope: CoroutineScope,
    private val provider: BillingProvider? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : PurchasesUpdatedListener {

    private val MONTHLY_PRODUCT_ID = "aura_pro_monthly"
    private val ANNUAL_PRODUCT_ID = "aura_pro_annual"
    private val TAG = "BillingManager"

    private var billingProvider: BillingProvider

    private val _monthlyProductDetails = MutableStateFlow<ProductDetails?>(null)
    val monthlyProductDetails: StateFlow<ProductDetails?> = _monthlyProductDetails.asStateFlow()

    private val _annualProductDetails = MutableStateFlow<ProductDetails?>(null)
    val annualProductDetails: StateFlow<ProductDetails?> = _annualProductDetails.asStateFlow()

    private val _monthlyQueryState = MutableStateFlow<SubscriptionQueryState>(SubscriptionQueryState.LOADING)
    val monthlyQueryState: StateFlow<SubscriptionQueryState> = _monthlyQueryState.asStateFlow()

    private val _annualQueryState = MutableStateFlow<SubscriptionQueryState>(SubscriptionQueryState.LOADING)
    val annualQueryState: StateFlow<SubscriptionQueryState> = _annualQueryState.asStateFlow()

    private var timeoutJob: kotlinx.coroutines.Job? = null

    init {
        billingProvider = provider ?: AndroidBillingProvider(context, this)
        startConnection()
    }

    fun startConnection() {
        billingProvider.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    queryProductDetails()
                    queryActivePurchases()
                } else {
                    Log.w(TAG, "Billing setup failed with response code: ${result.responseCode}")
                    _monthlyQueryState.value = SubscriptionQueryState.UNAVAILABLE
                    _annualQueryState.value = SubscriptionQueryState.UNAVAILABLE
                }
            }
            override fun onBillingServiceDisconnected() {
                Log.w(TAG, "Billing service disconnected. Attempting reconnect.")
                _monthlyQueryState.value = SubscriptionQueryState.UNAVAILABLE
                _annualQueryState.value = SubscriptionQueryState.UNAVAILABLE
            }
        })
    }

    fun queryProductDetails() {
        _monthlyQueryState.value = SubscriptionQueryState.LOADING
        _annualQueryState.value = SubscriptionQueryState.LOADING

        timeoutJob?.cancel()
        timeoutJob = scope.launch(ioDispatcher) {
            kotlinx.coroutines.delay(10000L)
            withContext(Dispatchers.Main) {
                if (_monthlyProductDetails.value == null) {
                    _monthlyQueryState.value = SubscriptionQueryState.UNAVAILABLE
                }
                if (_annualProductDetails.value == null) {
                    _annualQueryState.value = SubscriptionQueryState.UNAVAILABLE
                }
            }
        }

        if (!billingProvider.isReady()) {
            Log.w(TAG, "Billing provider not ready during queryProductDetails.")
            return
        }

        val productList = listOf(
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(MONTHLY_PRODUCT_ID)
                .setProductType(BillingClient.ProductType.SUBS)
                .build(),
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(ANNUAL_PRODUCT_ID)
                .setProductType(BillingClient.ProductType.SUBS)
                .build()
        )

        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()

        billingProvider.queryProductDetailsAsync(params) { result, queryResult ->
            timeoutJob?.cancel()
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val list = queryResult.productDetailsList
                var foundMonthly = false
                var foundAnnual = false
                if (list != null) {
                    for (details in list) {
                        when (details.productId) {
                            MONTHLY_PRODUCT_ID -> {
                                _monthlyProductDetails.value = details
                                _monthlyQueryState.value = SubscriptionQueryState.READY
                                foundMonthly = true
                                Log.i(TAG, "Monthly product details loaded successfully.")
                            }
                            ANNUAL_PRODUCT_ID -> {
                                _annualProductDetails.value = details
                                _annualQueryState.value = SubscriptionQueryState.READY
                                foundAnnual = true
                                Log.i(TAG, "Annual product details loaded successfully.")
                            }
                        }
                    }
                }
                if (!foundMonthly) {
                    _monthlyQueryState.value = SubscriptionQueryState.UNAVAILABLE
                }
                if (!foundAnnual) {
                    _annualQueryState.value = SubscriptionQueryState.UNAVAILABLE
                }
            } else {
                Log.w(TAG, "Failed to query subscription product details: ${result.responseCode}")
                _monthlyQueryState.value = SubscriptionQueryState.UNAVAILABLE
                _annualQueryState.value = SubscriptionQueryState.UNAVAILABLE
            }
        }
    }

    fun retryQueryProductDetails() {
        Log.i(TAG, "Retrying subscription product details query.")
        if (!billingProvider.isReady()) {
            startConnection()
        } else {
            queryProductDetails()
        }
    }

    fun queryActivePurchases() {
        if (!billingProvider.isReady()) return

        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .build()

        billingProvider.queryPurchasesAsync(params) { result, list ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                processPurchases(list ?: emptyList())
            } else {
                Log.w(TAG, "Failed to query active purchases: ${result.responseCode}")
            }
        }
    }

    fun restorePurchases() {
        queryActivePurchases()
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>?) {
        if (result.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
            processPurchases(purchases)
        } else if (result.responseCode == BillingClient.BillingResponseCode.USER_CANCELED) {
            Log.i(TAG, "User canceled the purchase flow.")
        } else {
            Log.w(TAG, "Purchases update failed with response code: ${result.responseCode}")
        }
    }

    private fun processPurchases(purchases: List<Purchase>) {
        var activeSubscription: Purchase? = null
        var matchedType = SubscriptionType.MONTHLY

        for (p in purchases) {
            if (p.purchaseState == Purchase.PurchaseState.PURCHASED) {
                if (p.products.contains(MONTHLY_PRODUCT_ID)) {
                    activeSubscription = p
                    matchedType = SubscriptionType.MONTHLY
                    break
                } else if (p.products.contains(ANNUAL_PRODUCT_ID)) {
                    activeSubscription = p
                    matchedType = SubscriptionType.ANNUAL
                    break
                }
            }
        }

        scope.launch {
            if (activeSubscription != null) {
                acknowledgeIfNecessary(activeSubscription, matchedType)
            } else {
                entitlementRepository.updateEntitlement(false)
            }
        }
    }

    private suspend fun acknowledgeIfNecessary(purchase: Purchase, subscriptionType: SubscriptionType) {
        if (!purchase.isAcknowledged) {
            val params = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(purchase.purchaseToken)
                .build()
            withContext(ioDispatcher) {
                billingProvider.acknowledgePurchase(params) { result ->
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        scope.launch {
                            entitlementRepository.updateEntitlement(
                                isPro = true,
                                purchaseToken = purchase.purchaseToken,
                                subscriptionType = subscriptionType
                            )
                        }
                    } else {
                        Log.w(TAG, "Failed to acknowledge purchase: ${result.responseCode}")
                    }
                }
            }
        } else {
            entitlementRepository.updateEntitlement(
                isPro = true,
                purchaseToken = purchase.purchaseToken,
                subscriptionType = subscriptionType
            )
        }
    }

    fun launchSubscriptionPurchaseFlow(
        activity: Activity,
        productDetails: ProductDetails,
        offerToken: String
    ): BillingResult {
        val productDetailsParamsList = listOf(
            BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(productDetails)
                .setOfferToken(offerToken)
                .build()
        )

        val billingFlowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(productDetailsParamsList)
            .build()

        return billingProvider.launchBillingFlow(activity, billingFlowParams)
    }

    fun isReady(): Boolean = billingProvider.isReady()

    fun findBestOfferDetails(details: ProductDetails?): ProductDetails.SubscriptionOfferDetails? {
        if (details == null) return null
        val offerList = details.subscriptionOfferDetails ?: return null
        val trialOffer = offerList.find { offer ->
            offer.pricingPhases.pricingPhaseList.any { phase ->
                phase.priceAmountMicros == 0L && (phase.billingPeriod == "P1W" || phase.billingPeriod == "P7D")
            }
        }
        if (trialOffer != null) return trialOffer
        val zeroPriceOffer = offerList.find { offer ->
            offer.pricingPhases.pricingPhaseList.any { phase -> phase.priceAmountMicros == 0L }
        }
        if (zeroPriceOffer != null) return zeroPriceOffer
        return offerList.firstOrNull()
    }

    fun hasEligibleSevenDayTrial(details: ProductDetails?): Boolean {
        val offer = findBestOfferDetails(details) ?: return false
        return offer.pricingPhases.pricingPhaseList.any { phase ->
            phase.priceAmountMicros == 0L && (phase.billingPeriod == "P1W" || phase.billingPeriod == "P7D")
        }
    }

    fun launchSubscriptionPurchaseFlowForType(
        activity: Activity,
        type: SubscriptionType
    ): BillingLaunchResult {
        if (!billingProvider.isReady()) {
            Log.w(TAG, "Billing provider is not ready when attempting purchase flow for type: $type")
            return BillingLaunchResult.BillingNotReady()
        }

        val details = when (type) {
            SubscriptionType.MONTHLY -> _monthlyProductDetails.value
            SubscriptionType.ANNUAL -> _annualProductDetails.value
            else -> _monthlyProductDetails.value ?: _annualProductDetails.value
        }
        if (details == null) {
            Log.w(TAG, "ProductDetails not available yet for subscription type: $type")
            return BillingLaunchResult.ProductDetailsLoading()
        }

        val offerDetails = findBestOfferDetails(details)
        val offerToken = offerDetails?.offerToken ?: details.subscriptionOfferDetails?.getOrNull(0)?.offerToken
        if (offerToken == null) {
            Log.w(TAG, "No valid offer token found for subscription product: ${details.productId}")
            return BillingLaunchResult.OfferTokenUnavailable()
        }

        val result = launchSubscriptionPurchaseFlow(activity, details, offerToken)
        return if (result.responseCode == BillingClient.BillingResponseCode.OK) {
            BillingLaunchResult.Success(result)
        } else {
            Log.w(TAG, "Failed to launch billing flow with response code: ${result.responseCode}")
            BillingLaunchResult.LaunchFailed(result)
        }
    }

    fun launchPurchaseFlow(activity: Activity) {
        val monthly = _monthlyProductDetails.value
        if (monthly != null) {
            launchSubscriptionPurchaseFlowForType(activity, SubscriptionType.MONTHLY)
            return
        }
        val annual = _annualProductDetails.value
        if (annual != null) {
            launchSubscriptionPurchaseFlowForType(activity, SubscriptionType.ANNUAL)
            return
        }
        Log.w(TAG, "No subscription product details available to launch purchase flow.")
    }

    fun getSubscriptionManagementIntent(): Intent {
        val url = "https://play.google.com/store/account/subscriptions?package=${context.packageName}"
        return Intent(Intent.ACTION_VIEW, Uri.parse(url))
    }
}
