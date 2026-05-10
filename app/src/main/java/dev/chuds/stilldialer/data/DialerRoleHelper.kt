package dev.chuds.stilldialer.data

/*
 * DialerRoleHelper — the only thing that knows how to ask the system to make us the
 * default phone app.
 *
 * Two paths historically (still both valid):
 *   API 29+ : RoleManager.createRequestRoleIntent(ROLE_DIALER) → user-facing system
 *             dialog. ROLE_DIALER only appears as a request target if our manifest
 *             declares ALL FOUR required entries (ACTION_DIAL+tel: activity, plain
 *             ACTION_DIAL activity, InCallService, CallScreeningService). Missing any
 *             one and RoleManager refuses with no error message — this is the same trap
 *             still-sms hit with ROLE_SMS, so the manifest is exhaustive on purpose.
 *   pre-29  : TelecomManager.ACTION_CHANGE_DEFAULT_DIALER intent extra path.
 *
 * minSdk is 26, so we keep both paths.
 */

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telecom.TelecomManager

object DialerRoleHelper {

    fun isDefault(context: Context): Boolean {
        // RoleManager.isRoleHeld is the modern source of truth; the legacy
        // TelecomManager.getDefaultDialerPackage() can lag on emulator and graphene
        // builds when the role was set via `cmd role` rather than the user-facing dialog.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleHeld(RoleManager.ROLE_DIALER)) return true
        }
        val tm = context.getSystemService(TelecomManager::class.java) ?: return false
        val pkg = tm.defaultDialerPackage ?: return false
        return pkg == context.packageName
    }

    fun isRoleAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        val rm = context.getSystemService(RoleManager::class.java) ?: return false
        return rm.isRoleAvailable(RoleManager.ROLE_DIALER)
    }

    /** Returns the intent to fire (via startActivityForResult) to ask for the role.
     *  Caller is responsible for refreshing UI on result. */
    fun requestRoleIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(RoleManager::class.java) ?: return null
            if (!rm.isRoleAvailable(RoleManager.ROLE_DIALER)) return null
            return rm.createRequestRoleIntent(RoleManager.ROLE_DIALER)
        }
        @Suppress("DEPRECATION")
        return Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
            putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, context.packageName)
        }
    }
}
