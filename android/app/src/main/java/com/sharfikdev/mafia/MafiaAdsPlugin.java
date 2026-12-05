package com.sharfikdev.mafia;

import android.app.Activity;
import android.content.Context;
import android.telephony.TelephonyManager;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.appodeal.ads.sdk.ApdInitializationCallback;
import com.appodeal.ads.sdk.ApdInitializationError;
import com.appodeal.ads.sdk.Appodeal;
import com.appodeal.ads.sdk.InterstitialCallbacks;
import com.appodeal.ads.sdk.RewardedVideoCallbacks;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.yandex.mobile.ads.common.AdError;
import com.yandex.mobile.ads.common.AdRequest;
import com.yandex.mobile.ads.common.AdRequestError;
import com.yandex.mobile.ads.common.ImpressionData;
import com.yandex.mobile.ads.common.InitializationListener;
import com.yandex.mobile.ads.common.MobileAds;
import com.yandex.mobile.ads.interstitial.InterstitialAd;
import com.yandex.mobile.ads.interstitial.InterstitialAdEventListener;
import com.yandex.mobile.ads.interstitial.InterstitialAdLoadListener;
import com.yandex.mobile.ads.interstitial.InterstitialAdLoader;
import com.yandex.mobile.ads.rewarded.Reward;
import com.yandex.mobile.ads.rewarded.RewardedAd;
import com.yandex.mobile.ads.rewarded.RewardedAdEventListener;
import com.yandex.mobile.ads.rewarded.RewardedAdLoadListener;
import com.yandex.mobile.ads.rewarded.RewardedAdLoader;

import java.util.List;
import java.util.Locale;

/**
 * Bridges the web UI (see openAdModal/playInterstitial in www/index.html) to two
 * real native ad SDKs:
 *  - Appodeal (mediation: BidMachine + AppLovin MAX + Unity Ads) for every
 *    region except Russia/Belarus.
 *  - Yandex Mobile Ads (direct) for Russia/Belarus.
 *
 * Routing decision ("provider") is computed in JS (resolveAdProvider) and
 * passed in with every call so the JS dev menu can force a provider/region
 * for QA without touching native code.
 *
 * KNOWN UNVERIFIED RISK: this file was written without a working Android/JDK
 * toolchain available in the preparation sandbox, so it could not be
 * compiled. The single most likely failure point on the first real CI build
 * is the exact Java package of the Appodeal 4.x classes imported above
 * (com.appodeal.ads.sdk.*) - Appodeal's own docs show only the short class
 * names (Appodeal, InterstitialCallbacks, RewardedVideoCallbacks,
 * ApdInitializationCallback, ApdInitializationError) without the fully
 * qualified import. If the build fails with "cannot find symbol" on these
 * imports, check the current Appodeal Android demo app / Javadoc for the
 * right package and fix just these import lines.
 */
@CapacitorPlugin(name = "MafiaAds")
public class MafiaAdsPlugin extends Plugin {

    // Production identifiers agreed with the app owner - do not change
    // without explicit confirmation.
    private static final String APPODEAL_APP_KEY = "94d0dd1d804263966a035ddd53e4ce819c66679f64b21a33";
    private static final String YANDEX_INTERSTITIAL_UNIT_ID = "R-M-20596597-2";
    private static final String YANDEX_REWARDED_UNIT_ID = "R-M-20596597-1";
    private static final String YANDEX_DEMO_INTERSTITIAL_UNIT_ID = "demo-interstitial-yandex";
    private static final String YANDEX_DEMO_REWARDED_UNIT_ID = "demo-rewarded-yandex";

    private boolean appodealInitStarted = false;
    private boolean yandexInitStarted = false;

    private InterstitialAdLoader yandexInterstitialLoader;
    private InterstitialAd yandexInterstitialAd;
    private String yandexInterstitialAdUnitLoaded;

    private RewardedAdLoader yandexRewardedLoader;
    private RewardedAd yandexRewardedAd;
    private String yandexRewardedAdUnitLoaded;

    private PluginCall pendingInterstitialCall;
    private PluginCall pendingRewardedCall;
    private boolean pendingRewardGranted;

    @PluginMethod
    public void initialize(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null) {
            call.resolve();
            return;
        }
        initAppodeal(activity);
        initYandex(activity);
        call.resolve();
    }

    @PluginMethod
    public void getDeviceRegion(PluginCall call) {
        JSObject result = new JSObject();
        result.put("country", detectCountry());
        call.resolve(result);
    }

    @PluginMethod
    public void showInterstitial(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null) {
            JSObject result = new JSObject();
            result.put("shown", false);
            call.resolve(result);
            return;
        }
        String provider = call.getString("provider", "appodeal");
        boolean forceTest = Boolean.TRUE.equals(call.getBoolean("forceTest", false));
        initAppodeal(activity);
        initYandex(activity);
        if ("yandex".equals(provider)) {
            showYandexInterstitial(activity, call, forceTest);
        } else {
            showAppodealInterstitial(activity, call);
        }
    }

    @PluginMethod
    public void showRewarded(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null) {
            JSObject result = new JSObject();
            result.put("rewarded", false);
            call.resolve(result);
            return;
        }
        String provider = call.getString("provider", "appodeal");
        boolean forceTest = Boolean.TRUE.equals(call.getBoolean("forceTest", false));
        initAppodeal(activity);
        initYandex(activity);
        if ("yandex".equals(provider)) {
            showYandexRewarded(activity, call, forceTest);
        } else {
            showAppodealRewarded(activity, call);
        }
    }

    // ------------------------------------------------------------------
    // Appodeal
    // ------------------------------------------------------------------

    private void initAppodeal(Activity activity) {
        if (appodealInitStarted) {
            return;
        }
        appodealInitStarted = true;
        Appodeal.setTesting(BuildConfig.DEFAULT_TEST_ADS);
        Appodeal.setInterstitialCallbacks(new InterstitialCallbacks() {
            @Override
            public void onInterstitialLoaded(boolean isPrecache) {}

            @Override
            public void onInterstitialFailedToLoad() {}

            @Override
            public void onInterstitialShown() {}

            @Override
            public void onInterstitialShowFailed() {
                resolveInterstitial(false);
            }

            @Override
            public void onInterstitialClicked() {}

            @Override
            public void onInterstitialClosed() {
                resolveInterstitial(true);
            }

            @Override
            public void onInterstitialExpired() {}
        });
        Appodeal.setRewardedVideoCallbacks(new RewardedVideoCallbacks() {
            @Override
            public void onRewardedVideoLoaded(boolean isPrecache) {}

            @Override
            public void onRewardedVideoFailedToLoad() {}

            @Override
            public void onRewardedVideoShown() {}

            @Override
            public void onRewardedVideoShowFailed() {
                resolveRewarded(false);
            }

            @Override
            public void onRewardedVideoClicked() {}

            @Override
            public void onRewardedVideoFinished(double amount, String name) {
                pendingRewardGranted = true;
            }

            @Override
            public void onRewardedVideoClosed(boolean finished) {
                resolveRewarded(pendingRewardGranted);
            }

            @Override
            public void onRewardedVideoExpired() {}
        });
        Appodeal.initialize(activity, APPODEAL_APP_KEY, Appodeal.INTERSTITIAL | Appodeal.REWARDED_VIDEO,
            new ApdInitializationCallback() {
                @Override
                public void onInitializationFinished(@Nullable List<ApdInitializationError> errors) {
                    // No-op: load/show failures are surfaced through the ad
                    // callbacks above instead.
                }
            });
    }

    private void showAppodealInterstitial(Activity activity, PluginCall call) {
        pendingInterstitialCall = call;
        boolean passed = Appodeal.show(activity, Appodeal.INTERSTITIAL);
        if (!passed) {
            resolveInterstitial(false);
        }
    }

    private void showAppodealRewarded(Activity activity, PluginCall call) {
        pendingRewardedCall = call;
        pendingRewardGranted = false;
        boolean passed = Appodeal.show(activity, Appodeal.REWARDED_VIDEO);
        if (!passed) {
            resolveRewarded(false);
        }
    }

    private void resolveInterstitial(boolean shown) {
        PluginCall call = pendingInterstitialCall;
        pendingInterstitialCall = null;
        if (call == null) {
            return;
        }
        JSObject result = new JSObject();
        result.put("shown", shown);
        call.resolve(result);
    }

    private void resolveRewarded(boolean rewarded) {
        PluginCall call = pendingRewardedCall;
        pendingRewardedCall = null;
        if (call == null) {
            return;
        }
        JSObject result = new JSObject();
        result.put("rewarded", rewarded);
        call.resolve(result);
    }

    // ------------------------------------------------------------------
    // Yandex Mobile Ads (RU/BY)
    // ------------------------------------------------------------------

    private void initYandex(Activity activity) {
        if (yandexInitStarted) {
            return;
        }
        yandexInitStarted = true;
        yandexInterstitialLoader = new InterstitialAdLoader(activity);
        yandexRewardedLoader = new RewardedAdLoader(activity);
        MobileAds.initialize(activity, new InitializationListener() {
            @Override
            public void onInitializationCompleted() {
                // SDK ready; ads are loaded on-demand in showYandexInterstitial/Rewarded.
            }
        });
    }

    private String effectiveYandexInterstitialUnit(boolean forceTest) {
        return (forceTest || BuildConfig.DEFAULT_TEST_ADS) ? YANDEX_DEMO_INTERSTITIAL_UNIT_ID : YANDEX_INTERSTITIAL_UNIT_ID;
    }

    private String effectiveYandexRewardedUnit(boolean forceTest) {
        return (forceTest || BuildConfig.DEFAULT_TEST_ADS) ? YANDEX_DEMO_REWARDED_UNIT_ID : YANDEX_REWARDED_UNIT_ID;
    }

    private void showYandexInterstitial(final Activity activity, final PluginCall call, boolean forceTest) {
        final String adUnitId = effectiveYandexInterstitialUnit(forceTest);
        if (yandexInterstitialAd != null && adUnitId.equals(yandexInterstitialAdUnitLoaded)) {
            displayYandexInterstitial(activity, call);
            return;
        }
        AdRequest adRequest = new AdRequest.Builder(adUnitId).build();
        yandexInterstitialLoader.setAdLoadListener(new InterstitialAdLoadListener() {
            @Override
            public void onAdLoaded(@NonNull InterstitialAd interstitialAd) {
                yandexInterstitialAd = interstitialAd;
                yandexInterstitialAdUnitLoaded = adUnitId;
                displayYandexInterstitial(activity, call);
            }

            @Override
            public void onAdFailedToLoad(@NonNull AdRequestError adRequestError) {
                JSObject result = new JSObject();
                result.put("shown", false);
                call.resolve(result);
            }
        });
        yandexInterstitialLoader.loadAd(adRequest);
    }

    private void displayYandexInterstitial(Activity activity, final PluginCall call) {
        if (yandexInterstitialAd == null) {
            JSObject result = new JSObject();
            result.put("shown", false);
            call.resolve(result);
            return;
        }
        yandexInterstitialAd.setAdEventListener(new InterstitialAdEventListener() {
            @Override
            public void onAdShown() {}

            @Override
            public void onAdFailedToShow(@NonNull AdError adError) {
                cleanupYandexInterstitial();
                JSObject result = new JSObject();
                result.put("shown", false);
                call.resolve(result);
            }

            @Override
            public void onAdClicked() {}

            @Override
            public void onAdImpression(@Nullable ImpressionData impressionData) {}

            @Override
            public void onAdDismissed() {
                cleanupYandexInterstitial();
                JSObject result = new JSObject();
                result.put("shown", true);
                call.resolve(result);
            }
        });
        yandexInterstitialAd.show(activity);
    }

    private void cleanupYandexInterstitial() {
        if (yandexInterstitialAd != null) {
            yandexInterstitialAd.setAdEventListener(null);
        }
        yandexInterstitialAd = null;
        yandexInterstitialAdUnitLoaded = null;
    }

    private void showYandexRewarded(final Activity activity, final PluginCall call, boolean forceTest) {
        final String adUnitId = effectiveYandexRewardedUnit(forceTest);
        if (yandexRewardedAd != null && adUnitId.equals(yandexRewardedAdUnitLoaded)) {
            displayYandexRewarded(activity, call);
            return;
        }
        AdRequest adRequest = new AdRequest.Builder(adUnitId).build();
        yandexRewardedLoader.setAdLoadListener(new RewardedAdLoadListener() {
            @Override
            public void onAdLoaded(@NonNull RewardedAd rewardedAd) {
                yandexRewardedAd = rewardedAd;
                yandexRewardedAdUnitLoaded = adUnitId;
                displayYandexRewarded(activity, call);
            }

            @Override
            public void onAdFailedToLoad(@NonNull AdRequestError adRequestError) {
                JSObject result = new JSObject();
                result.put("rewarded", false);
                call.resolve(result);
            }
        });
        yandexRewardedLoader.loadAd(adRequest);
    }

    private void displayYandexRewarded(Activity activity, final PluginCall call) {
        if (yandexRewardedAd == null) {
            JSObject result = new JSObject();
            result.put("rewarded", false);
            call.resolve(result);
            return;
        }
        final boolean[] earned = { false };
        yandexRewardedAd.setAdEventListener(new RewardedAdEventListener() {
            @Override
            public void onAdShown() {}

            @Override
            public void onAdFailedToShow(@NonNull AdError adError) {
                cleanupYandexRewarded();
                JSObject result = new JSObject();
                result.put("rewarded", false);
                call.resolve(result);
            }

            @Override
            public void onAdClicked() {}

            @Override
            public void onAdImpression(@Nullable ImpressionData impressionData) {}

            @Override
            public void onAdDismissed() {
                cleanupYandexRewarded();
                JSObject result = new JSObject();
                // Only the real onRewarded callback (below) grants the reward,
                // not merely finishing/dismissing the ad.
                result.put("rewarded", earned[0]);
                call.resolve(result);
            }

            @Override
            public void onRewarded(@NonNull Reward reward) {
                earned[0] = true;
            }
        });
        yandexRewardedAd.show(activity);
    }

    private void cleanupYandexRewarded() {
        if (yandexRewardedAd != null) {
            yandexRewardedAd.setAdEventListener(null);
        }
        yandexRewardedAd = null;
        yandexRewardedAdUnitLoaded = null;
    }

    // ------------------------------------------------------------------
    // Region detection (best-effort, used by JS for Appodeal/Yandex routing)
    // ------------------------------------------------------------------

    private String detectCountry() {
        try {
            Context context = getContext();
            TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null) {
                String network = tm.getNetworkCountryIso();
                if (network != null && network.length() == 2) {
                    return network.toUpperCase(Locale.ROOT);
                }
                String sim = tm.getSimCountryIso();
                if (sim != null && sim.length() == 2) {
                    return sim.toUpperCase(Locale.ROOT);
                }
            }
        } catch (Exception ignored) {
            // Fall through to Locale-based detection below.
        }
        String locale = Locale.getDefault().getCountry();
        return locale == null ? "" : locale.toUpperCase(Locale.ROOT);
    }
}
