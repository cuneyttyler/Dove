# Keep JNI native AudioEngine methods called across Kotlin/C++
-keep class com.example.androidpiano.AudioEngine {
    *;
}

# Keep Google Play Billing AIDL/BillingClient classes
-keep class com.android.vending.billing.** { *; }
-keep class com.android.billingclient.** { *; }
-dontwarn com.google.android.apps.common.proguard.UsedBy*
