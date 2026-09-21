package com.smartstudy.app.di

import android.content.Context
import com.smartstudy.app.BuildConfig
import com.smartstudy.core.ads.AdUnitIds
import com.smartstudy.core.ads.AdsConfig
import com.smartstudy.core.ads.ConsentManager
import com.smartstudy.core.ads.MobileAdsInitializer
import com.smartstudy.core.ads.UmpConsentManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Ads wiring.
 *
 * Ad unit ids come from `BuildConfig` (fed by `secrets.properties`) and are overridden at runtime
 * by `RemoteConfig` from `/v1/config`, so you can switch an id, kill all ads, or change the
 * rewarded caps without shipping an app update.
 *
 * `useTestAds` is true whenever the configured unit id is one of Google's test ids — that
 * includes every debug build, and any release build where someone forgot to fill in
 * `secrets.properties` (the release build logs a warning in that case; see `app/build.gradle.kts`).
 */
@Module
@InstallIn(SingletonComponent::class)
object AdsModule {

    @Provides
    @Singleton
    fun adsConfig(): AdsConfig = AdsConfig(
        adsEnabled = true, // runtime override arrives with RemoteConfig
        useTestAds = BuildConfig.ADMOB_BANNER_UNIT_ID.startsWith("ca-app-pub-3940256099942544"),
        bannerUnitId = BuildConfig.ADMOB_BANNER_UNIT_ID.ifBlank { AdUnitIds.TEST_BANNER },
        rewardedUnitId = BuildConfig.ADMOB_REWARDED_UNIT_ID.ifBlank { AdUnitIds.TEST_REWARDED },
    )

    @Provides
    @Singleton
    fun consentManager(@ApplicationContext context: Context): ConsentManager =
        UmpConsentManager(context = context, isDebug = BuildConfig.DEBUG)

    @Provides
    @Singleton
    fun mobileAdsInitializer(
        @ApplicationContext context: Context,
        consentManager: ConsentManager,
        config: AdsConfig,
    ): MobileAdsInitializer = MobileAdsInitializer(context, consentManager, config)
}
