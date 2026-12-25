package com.birmessenger.protocol.sms

import android.app.Activity
import android.app.Service
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Telephony
import android.telephony.SmsMessage
import com.google.android.mms.pdu_alt.PduParser
import com.klinker.android.send_message.MmsTextExtractor
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed interface IncomingSmsEvent {
    data class Text(
        val sender: String,
        val body: String,
        val timestampMs: Long,
    ) : IncomingSmsEvent

    data class Binary(
        val sender: String,
        val data: ByteArray,
        val timestampMs: Long,
    ) : IncomingSmsEvent

    data class Mms(
        val sender: String,
        val body: String,
        val timestampMs: Long,
    ) : IncomingSmsEvent

    data class DeliveryStatus(
        val messageId: String,
        val delivered: Boolean,
        val ok: Boolean,
    ) : IncomingSmsEvent
}

object SmsIncomingBus {
    private val _events = MutableSharedFlow<IncomingSmsEvent>(extraBufferCapacity = BUFFER_CAPACITY)
    val events: SharedFlow<IncomingSmsEvent> = _events.asSharedFlow()

    fun emitText(
        sender: String,
        body: String,
        timestampMs: Long,
    ) {
        _events.tryEmit(IncomingSmsEvent.Text(sender, body, timestampMs))
    }

    fun emitBinary(
        sender: String,
        data: ByteArray,
        timestampMs: Long,
    ) {
        _events.tryEmit(IncomingSmsEvent.Binary(sender, data, timestampMs))
    }

    fun emitMms(
        sender: String,
        body: String,
        timestampMs: Long,
    ) {
        _events.tryEmit(IncomingSmsEvent.Mms(sender, body, timestampMs))
    }

    fun emitStatus(
        messageId: String,
        delivered: Boolean,
        ok: Boolean,
    ) {
        _events.tryEmit(IncomingSmsEvent.DeliveryStatus(messageId, delivered, ok))
    }

    private const val BUFFER_CAPACITY = 64
}

/**
 * Helper for checking and requesting Android's Default SMS App Role (`ROLE_SMS`).
 */
object DefaultSmsRoleHelper {
    fun isDefaultSmsApp(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(RoleManager::class.java)
            rm?.isRoleHeld(RoleManager.ROLE_SMS) == true
        } else {
            Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
        }

    fun buildRequestIntent(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(RoleManager::class.java)
            rm?.createRequestRoleIntent(RoleManager.ROLE_SMS)
        } else {
            Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, context.packageName)
        }
}

class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        val grouped = messages.groupBy { it.originatingAddress.orEmpty() }
        grouped.forEach { (sender, parts) ->
            val body = parts.joinToString("") { it.messageBody.orEmpty() }
            val ts = parts.firstOrNull()?.timestampMillis ?: System.currentTimeMillis()
            SmsIncomingBus.emitText(sender, body, ts)
        }
    }
}

class DataSmsReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Telephony.Sms.Intents.DATA_SMS_RECEIVED_ACTION) return
        val messages: Array<SmsMessage> = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        messages.forEach { msg ->
            val data = msg.userData ?: return@forEach
            val sender = msg.originatingAddress.orEmpty()
            SmsIncomingBus.emitBinary(sender, data, msg.timestampMillis)
        }
    }
}

class WapPushDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val pdu = intent.getByteArrayExtra("data") ?: return
        val parsed = runCatching { PduParser(pdu, false).parse() }.getOrNull()
        val sender =
            parsed
                ?.from
                ?.string
                ?.takeIf { it.isNotBlank() } ?: "mms"
        val text =
            parsed?.let { runCatching { MmsTextExtractor.extractTextFromPdu(it) }.getOrNull() }
                ?.takeIf { it.isNotBlank() }
                ?: "[MMS message received]"
        SmsIncomingBus.emitMms(sender, text, System.currentTimeMillis())
    }
}

class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val msgId = intent.getStringExtra(EXTRA_MESSAGE_ID) ?: return
        val delivered = intent.action == ACTION_SMS_DELIVERED
        val ok = resultCode == Activity.RESULT_OK
        SmsIncomingBus.emitStatus(msgId, delivered, ok)
    }

    companion object {
        const val ACTION_SMS_SENT = "com.birmessenger.protocol.sms.SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.birmessenger.protocol.sms.SMS_DELIVERED"
        const val EXTRA_MESSAGE_ID = "extra_message_id"
    }
}

class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        stopSelf(startId)
        return START_NOT_STICKY
    }
}

class SmsComposeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(launch)
        }
        finish()
    }
}
