package cn.unn.timetable

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/**
 * 新短信到达时自动提取取件码。
 * 只处理快递/取件类短信（parsePickupCodesFromSms 已过滤验证码等普通短信），
 * 提取结果只保存在本机，短信内容不上传、不转发。
 * 需要用户先在取件页授权短信权限，未授权时系统不会投递此广播。
 */
class SmsPickupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        try {
            val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
            if (messages.isNullOrEmpty()) return
            val body = messages.joinToString("") { it.messageBody ?: "" }
            val extracted = parsePickupCodesFromSms(body)
            if (extracted.isEmpty()) return
            val store = Store(context)
            val existing = store.pickupCodes.lines().filter { it.isNotBlank() }
            val merged = (extracted + existing).distinct()
            if (merged.size != existing.size) {
                store.pickupCodes = merged.joinToString("\n")
            }
        } catch (e: Exception) {
            // 解析失败不影响正常收短信
        }
    }
}
