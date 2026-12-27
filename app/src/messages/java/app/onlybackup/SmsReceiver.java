package app.onlybackup;

import android.content.*;
import android.provider.Telephony;
import android.telephony.SmsMessage;

/** While OnlyBackup is the default SMS app for a restore, a message that arrives is saved as usual. */
public final class SmsReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(intent.getAction())) return;
        SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (parts == null || parts.length == 0) return;
        StringBuilder body = new StringBuilder();
        for (SmsMessage part : parts) body.append(part.getMessageBody());
        ContentValues message = new ContentValues();
        message.put("address", parts[0].getOriginatingAddress());
        message.put("body", body.toString());
        message.put("date", System.currentTimeMillis());
        message.put("date_sent", parts[0].getTimestampMillis());
        try { context.getContentResolver().insert(Telephony.Sms.Inbox.CONTENT_URI, message); }
        catch (RuntimeException error) { EventLog.w("OnlyBackup", "A new message was not saved", error); }
    }
}
