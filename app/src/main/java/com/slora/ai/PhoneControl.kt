package com.slora.ai

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.net.Uri
import java.util.concurrent.atomic.AtomicInteger

/** Allowlisted global navigation only. Never reads screen contents or opens arbitrary URLs. */
object PhoneControl {
    private val count = AtomicInteger(0)
    fun reset() { count.set(0) }
    fun execute(action: String, target: String = ""): String {
        val service = SloraAccessibility.instance ?: return "Accessibility is disabled. Enable it in Settings."
        if (count.incrementAndGet() > 10) return "Action limit reached; stop and restart the session."
        if (action == "click" || action == "type" || action == "scroll_down" || action == "scroll_up") {
            val ok = when(action) {
                "click" -> service.clickLabel(target)
                "type" -> { val fields = target.split("\n", limit=2); fields.size == 2 && service.typeText(fields[0], fields[1]) }
                "scroll_down" -> service.scroll(true)
                else -> service.scroll(false)
            }
            return if(ok) "Completed $action" else "Action unavailable or blocked"
        }
        val code = when(action) {
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            else -> return "Unsupported action"
        }
        return if(service.safeAction(code)) "Completed $action" else "Action failed"
    }
    fun dial(number: String): String {
        if (!Regex("[+0-9]{3,20}").matches(number)) return "Invalid phone number"
        val service = SloraAccessibility.instance ?: return "Accessibility disabled"
        return try {
            service.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Dialer opened; tap Call yourself"
        } catch (_: Exception) { "No dialer available" }
    }
    fun draftSms(value: String): String {
        val fields = value.split("\n", limit=2)
        if (fields.size != 2 || !Regex("[+0-9]{3,20}").matches(fields[0]) || fields[1].isBlank() || fields[1].length > 500) return "Invalid SMS"
        val service = SloraAccessibility.instance ?: return "Accessibility disabled"
        return try {
            service.startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", fields[0], null)).putExtra("sms_body", fields[1]).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "SMS draft opened; tap Send yourself"
        } catch (_: Exception) { "No SMS app available" }
    }
    fun openApp(name: String): String {
        val service = SloraAccessibility.instance ?: return "Accessibility is disabled."
        if (count.incrementAndGet() > 10) return "Action limit reached"
        val pm = service.packageManager
        val matches = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0).filter { it.loadLabel(pm).toString().equals(name,true) }
        if(matches.size != 1) return "No unique exact app match"
        val pkg = matches.first().activityInfo.packageName.lowercase()
        if(listOf("bank", "wallet", "keyguard", "permissioncontroller", "packageinstaller").any { pkg.contains(it) }) return "Sensitive app blocked"
        return try { service.startActivity(pm.getLaunchIntentForPackage(matches.first().activityInfo.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return "Cannot open app"); "Opened $name" } catch(e: Exception) { "Could not open app" }
    }
}
