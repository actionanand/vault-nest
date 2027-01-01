package com.actionanand.vaultnest.wear

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.WindowManager

/**
 * The screenshot build has a separate package, storage and Keystore namespace.
 * Its manifest removes the Wearable listener so it cannot receive phone credentials.
 */
class ScreenshotApplication : Application(), Application.ActivityLifecycleCallbacks {
    private var prepared: Activity? = null

    override fun onCreate() {
        super.onCreate()
        check(BuildConfig.DEBUG && packageName.endsWith(".wearscreenshots"))
        registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (activity !is MainActivity) return
        val scenario = activity.intent.getStringExtra("vaultnest.screenshot.scenario") ?: return
        if (scenario !in setOf("onboarding", "empty", "local", "mixed", "synced", "updated", "limits")) return

        val repository = WatchVaultRepository.getInstance(this)
        repository.resetAll()
        if (scenario != "onboarding") {
            repository.setupPin("2468")
            val localLabels = when (scenario) {
                "local", "limits" -> listOf("Email", "Wi-Fi", "Banking", "Work", "Watch password")
                "mixed" -> listOf("Email", "Wi-Fi")
                else -> emptyList()
            }
            val phoneLabels = when (scenario) {
                "limits" -> listOf(
                    "Trail Club", "Book Nook", "Garden Notes", "Studio Portal", "Travel Desk",
                    "Bike Locker", "Film Archive", "Music Room", "Art Board", "Coffee Club",
                    "Town Library", "Workshop", "Recipe Box", "Photo Journal", "Travel Planner",
                ).take(BuildConfig.WATCH_VAULT_MAX_ENTRIES)
                "mixed", "synced" -> listOf("Trail Club", "Book Nook")
                "updated" -> listOf("Trail Club Travel Account", "Book Nook")
                else -> emptyList()
            }
            localLabels.forEachIndexed { index, label ->
                repository.addWatchEntry(entry("watch-qa-$index", label, WatchEntryOrigin.WATCH))
            }
            repository.applyPhoneSnapshot(phoneLabels.mapIndexed { index, label ->
                entry("phone-qa-$index", label, WatchEntryOrigin.PHONE)
            }, pinRequired = true)
        }
        prepared = activity
    }

    override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (activity === prepared) {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (activity === prepared) prepared = null
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    private fun entry(id: String, label: String, origin: WatchEntryOrigin) = WatchEntry(
        id = id,
        title = label,
        username = "",
        password = "Screenshot-only fixture",
        updatedAt = "2026-12-01T00:00:00Z",
        origin = origin,
    )
}
