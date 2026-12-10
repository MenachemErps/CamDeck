package app.camdeck.kiosk

import android.Manifest
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import app.camdeck.AppState
import app.camdeck.data.Prefs
import app.camdeck.ui.MainActivity
import app.camdeck.util.EventLog

/** Checks and shortcuts for everything Android / One UI needs to keep a kiosk app alive. */
object KioskHelper {
    fun admin(context: Context) = ComponentName(context, AdminReceiver::class.java)

    private fun dpm(context: Context) = context.getSystemService(DevicePolicyManager::class.java)

    fun isSamsung() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    fun isDeviceOwner(context: Context): Boolean =
        try { dpm(context)?.isDeviceOwnerApp(context.packageName) == true } catch (_: Exception) { false }

    fun isDefaultHome(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val res = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return res?.activityInfo?.packageName == context.packageName
    }

    fun canDrawOverlays(context: Context) = Settings.canDrawOverlays(context)

    /** Why CamDeck can't open itself again after another app (Tapo) was in front, or null when it can. See [KioskPolicy.returnProblem]. */
    fun returnProblem(context: Context): String? = try {
        KioskPolicy.returnProblem(Prefs.current.autoReturn, canDrawOverlays(context), isDeviceOwner(context), isDefaultHome(context))
    } catch (_: Exception) {
        null
    }

    fun ignoresBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /** "Pause app activity if unused" (Android 11+). True means CamDeck is exempt. */
    fun exemptFromHibernation(context: Context): Boolean? =
        if (Build.VERSION.SDK_INT >= 30) {
            try { context.packageManager.isAutoRevokeWhitelisted } catch (_: Exception) { null }
        } else null

    fun notificationsAllowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Android's app-standby bucket: what the system currently thinks of how "used" this app is. */
    fun standbyBucket(context: Context): String {
        if (Build.VERSION.SDK_INT < 28) return "n/a"
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return "n/a"
        return when (val b = usm.appStandbyBucket) {
            5 -> "Exempted"
            10 -> "Active (best)"
            20 -> "Working set"
            30 -> "Frequent"
            40 -> "Rare"
            45 -> "Restricted (worst)"
            else -> "Bucket $b"
        }
    }

    // ---- Settings shortcuts ----

    fun homeSettingsIntent() = Intent(Settings.ACTION_HOME_SETTINGS)

    fun overlayIntent(context: Context) =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))

    @android.annotation.SuppressLint("BatteryLife")
    fun batteryIntent(context: Context) =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))

    fun hibernationIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= 30) {
            Intent(Intent.ACTION_AUTO_REVOKE_PERMISSIONS, Uri.parse("package:${context.packageName}"))
        } else appDetailsIntent(context)

    fun appDetailsIntent(context: Context) =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    /** Samsung's documented deep link to Battery > Background usage limits > Never sleeping apps. */
    fun samsungNeverSleepIntent() = Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY")
        .setPackage("com.samsung.android.lool")
        .putExtra("activity_type", 2)

    /** Opens a system screen without the auto-return watchdog yanking the user back mid-way. */
    fun openExternal(context: Context, intent: Intent, fallback: Intent? = null): Boolean {
        AppState.suppressAutoReturn(3 * 60_000L)
        if (context is android.app.Activity) {
            try { context.stopLockTask() } catch (_: Exception) {}
        }
        val candidates = listOfNotNull(intent, fallback, appDetailsIntent(context))
        for (i in candidates) {
            try {
                context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (_: Exception) {
            }
        }
        return false
    }

    /** Find another launcher (e.g. One UI Home) so the user can reach other apps. */
    fun otherLauncherIntent(context: Context): Intent? {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val list = context.packageManager.queryIntentActivities(intent, 0)
        val other = list.firstOrNull { it.activityInfo.packageName != context.packageName } ?: return null
        return Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .setClassName(other.activityInfo.packageName, other.activityInfo.name)
    }

    // ---- Device owner (optional, set up with adb) ----

    fun applyOwnerPolicies(context: Context) {
        if (!isDeviceOwner(context)) return
        val dpm = dpm(context) ?: return
        val admin = admin(context)
        // CamDeck and Tapo: with only CamDeck allowed, Tapo could not be started while the kiosk was on.
        try { dpm.setLockTaskPackages(admin, KioskPolicy.lockTaskPackages(context.packageName).toTypedArray()) } catch (_: Exception) {}
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                dpm.setLockTaskFeatures(
                    admin,
                    DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO
                )
            } catch (_: Exception) {}
        }
        try {
            val filter = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addPersistentPreferredActivity(admin, filter, ComponentName(context, MainActivity::class.java))
        } catch (_: Exception) {}
        try { dpm.setGlobalSetting(admin, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, "7") } catch (_: Exception) {}
        try { dpm.setKeyguardDisabled(admin, true) } catch (_: Exception) {}
    }

    fun releaseLockTask(context: Context) {
        if (!isDeviceOwner(context)) return
        try { dpm(context)?.setLockTaskPackages(admin(context), emptyArray<String>()) } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    fun removeDeviceOwner(context: Context) {
        if (!isDeviceOwner(context)) return
        val dpm = dpm(context) ?: return
        val admin = admin(context)
        try { dpm.setLockTaskPackages(admin, emptyArray<String>()) } catch (_: Exception) {}
        try { dpm.clearPackagePersistentPreferredActivities(admin, context.packageName) } catch (_: Exception) {}
        try { dpm.setKeyguardDisabled(admin, false) } catch (_: Exception) {}
        try {
            dpm.clearDeviceOwnerApp(context.packageName)
            EventLog.log("Kiosk", "Device owner removed")
        } catch (e: Exception) {
            EventLog.log("Kiosk", "Could not remove device owner: ${e.message}")
        }
    }

    fun isInLockTask(context: Context): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        return am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
    }
}
