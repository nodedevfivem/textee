package com.nodedev.textee

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person as NPerson
import androidx.core.app.RemoteInput

object Notify {
    /** The chat on screen right now, which needs no notification. */
    @Volatile var openThread = -1L

    fun channels(c: Context) {
        c.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel("messages", "Messages", NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel("codes", "OTP codes", NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel("promos", "Promos", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel("problems", "Sending problems", NotificationManager.IMPORTANCE_HIGH)
        ))
    }

    fun cancel(c: Context, thread: Long) = NotificationManagerCompat.from(c).cancel(id(thread))
    private fun id(thread: Long) = (thread % 1_000_000).toInt() + 100

    private fun open(c: Context, thread: Long, address: String) = PendingIntent.getActivity(
        c, id(thread), Intent(c, MainActivity::class.java).setAction("open").setData(Uri.parse("textee-thread:$thread")).putExtra("thread", thread).putExtra("address", address),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun act(c: Context, what: String, thread: Long, address: String, code: String? = null, mutable: Boolean = false) = PendingIntent.getBroadcast(
        c, id(thread), Intent(c, NotificationActionReceiver::class.java).setAction(what).setData(Uri.parse("textee-thread:$thread")).putExtra("thread", thread).putExtra("address", address).putExtra("code", code),
        PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0) else PendingIntent.FLAG_IMMUTABLE)

    @SuppressLint("MissingPermission")
    private fun show(c: Context, id: Int, n: Notification) {
        try { NotificationManagerCompat.from(c).notify(id, n) } catch (e: SecurityException) { }
    }

    fun message(c: Context, thread: Long, from: String, body: String) {
        if (openThread == thread) { Sms.markRead(c, thread); return }
        val tab = Sms.tabFor(c, from, body)
        if (tab == Tab.SPAM) return // Kept in the Spam tab, without a sound.
        val name = Sms.person(c, from)?.name ?: from
        val code = if (tab == Tab.OTP) Classify.code(body) else null
        val channel = when (tab) { Tab.OTP -> "codes"; Tab.PROMOS -> "promos"; else -> "messages" }
        val who = NPerson.Builder().setName(name).build()
        val old = c.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull { it.id == id(thread) }?.notification
        val style = old?.let { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it) }
            ?: NotificationCompat.MessagingStyle(NPerson.Builder().setName("You").build())
        style.addMessage(body, System.currentTimeMillis(), who)
        val b = NotificationCompat.Builder(c, channel)
            .setSmallIcon(R.drawable.ic_notify).setColor(0xFF00B8C8.toInt()).setStyle(style)
            .setContentIntent(open(c, thread, from)).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        if (code != null) b.addAction(0, "Copy $code", act(c, NotificationActionReceiver.COPY, thread, from, code))
        else if (Classify.isPerson(from)) b.addAction(
            NotificationCompat.Action.Builder(0, "Reply", act(c, NotificationActionReceiver.REPLY, thread, from, mutable = true))
                .addRemoteInput(RemoteInput.Builder("text").setLabel("Text message").build()).setAllowGeneratedReplies(true).build())
        b.addAction(0, "Mark as read", act(c, NotificationActionReceiver.READ, thread, from))
        show(c, id(thread), b.build())
    }

    fun sendFailed(c: Context, thread: Long, to: String) = show(c, id(thread) + 2_000_000,
        NotificationCompat.Builder(c, "problems").setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Text to ${Sms.person(c, to)?.name ?: to} was not sent").setContentText("Check your load and signal, then open the chat to try again.")
            .setContentIntent(open(c, thread, to)).setAutoCancel(true).build())

    fun mmsFailed(c: Context, from: String, id: String) = show(c, id.hashCode(),
        NotificationCompat.Builder(c, "problems").setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Picture message is waiting").setContentText("Turn on mobile data, then tap Try again.")
            .setSubText(Sms.person(c, from)?.name ?: from).setAutoCancel(true)
            .addAction(0, "Try again", PendingIntent.getBroadcast(c, 1, Intent(c, MmsDownloadedReceiver::class.java).setAction("retry").setData(Uri.parse("textee-mms:$id")),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
}
