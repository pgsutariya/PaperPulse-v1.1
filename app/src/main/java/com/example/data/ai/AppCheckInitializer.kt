package com.example.data.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.edit
import com.example.BuildConfig
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val TOKEN_STORE_PREFIX = "com.google.firebase.appcheck.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"

/**
 * Ensures the default [FirebaseApp] is initialized from bundled `google-services.json` resources.
 * Returns `false` if Firebase configuration resources were not bundled in this APK build.
 */
fun ensureFirebaseInitialized(context: Context): Boolean {
    val appContext = context.applicationContext ?: context
    if (FirebaseApp.getApps(appContext).isNotEmpty()) {
        return true
    }
    return runCatching {
        FirebaseApp.initializeApp(appContext) != null
    }.onFailure { e ->
        Log.e(TAG, "FirebaseApp.initializeApp failed", e)
    }.getOrDefault(false)
}

/**
 * Returns true if a debug App Check secret is already available either from the launch [intent]
 * or persisted in Firebase's debug preference store for the active [FirebaseApp].
 */
fun hasAppCheckDebugToken(context: Context, intent: Intent?): Boolean {
    if (!BuildConfig.DEBUG) return true
    if (!intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim().isNullOrEmpty()) return true
    val appContext = context.applicationContext ?: context
    return runCatching {
        if (!ensureFirebaseInitialized(appContext)) return@runCatching false
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val debugPrefs = appContext.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        !debugPrefs.getString(DEBUG_SECRET_KEY, null).isNullOrBlank()
    }.getOrDefault(false)
}

/**
 * Configures Firebase App Check before Compose UI or ViewModels initialize.
 * Must be invoked from MainActivity.onCreate() with the launch intent.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        val appContext = context.applicationContext ?: context
        if (!ensureFirebaseInitialized(appContext)) {
            Log.w(
                TAG,
                "Default FirebaseApp could not be initialized. Ensure app/google-services.json is bundled at build time."
            )
            return
        }

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim()
            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val debugPrefs = appContext.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // Synchronous commit ensures the secret is persisted before DebugAppCheckProviderFactory initializes.
                debugPrefs.edit(commit = true) {
                    putString(DEBUG_SECRET_KEY, debugToken)
                }
                // Clear any previously cached App Check JWT so Firebase exchanges a fresh token for this secret.
                appContext.getSharedPreferences(
                    "$TOKEN_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                ).edit(commit = true) {
                    clear()
                }
                Log.d(TAG, "App Check debug secret configured successfully.")
            } else {
                Log.w(TAG, "No debug token found in Intent extra.")
            }

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            Log.d(TAG, "DebugAppCheckProviderFactory installed.")
        } else {
            val siteKey = context.getString(R.string.recaptcha_site_key)
            if (siteKey.isNotBlank()) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
            } else {
                Log.e(TAG, "recaptcha_site_key resource string is blank.")
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}
