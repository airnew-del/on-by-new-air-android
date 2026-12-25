package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.example.notifications.OnNotificationHelper
import com.example.notifications.OnPushPayload
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val chatId = intent.getStringExtra(OnNotificationHelper.EXTRA_CHAT_ID).orEmpty()
        val kind = intent.getStringExtra(OnNotificationHelper.EXTRA_KIND).orEmpty().ifBlank { "dm" }
        val messageId = intent.getStringExtra(OnNotificationHelper.EXTRA_MESSAGE_ID).orEmpty()
        val senderUid = intent.getStringExtra(OnNotificationHelper.EXTRA_SENDER_UID).orEmpty()
        val senderName = intent.getStringExtra(OnNotificationHelper.EXTRA_SENDER_NAME).orEmpty()
        val channelId = intent.getStringExtra(OnNotificationHelper.EXTRA_CHANNEL_ID).orEmpty()
        val statusId = intent.getStringExtra(OnNotificationHelper.EXTRA_STATUS_ID).orEmpty()
        val moodId = intent.getStringExtra(OnNotificationHelper.EXTRA_MOOD_ID).orEmpty()
        val pollId = intent.getStringExtra(OnNotificationHelper.EXTRA_POLL_ID).orEmpty()
        val suggestion = intent.getStringExtra(OnNotificationHelper.EXTRA_SUGGESTION).orEmpty().ifBlank { "Bien reçu !" }
        val relayUrl = intent.getStringExtra(OnNotificationHelper.EXTRA_RELAY_URL).orEmpty()
            .ifBlank { OnNotificationHelper.getBridgeString(context, "relay_url") }
            .ifBlank { OnNotificationHelper.SUPABASE_PUSH_URL }
        val notifId = intent.getIntExtra(OnNotificationHelper.EXTRA_NOTIF_ID, chatId.hashCode())
        val title = intent.getStringExtra(OnNotificationHelper.EXTRA_CONVERSATION_TITLE).orEmpty()

        when (action) {
            OnNotificationHelper.ACTION_MARK_READ -> {
                if (chatId.isNotBlank()) OnNotificationHelper.clearHistory(context, chatId)
                NotificationManagerCompat.from(context).cancel(notifId)
                val readPayload = JSONObject().apply {
                    put("action", "mark_read")
                    put("chatId", chatId)
                    put("kind", kind)
                    put("messageId", messageId)
                    put("channelId", channelId)
                    put("statusId", statusId)
                    put("moodId", moodId)
                    put("pollId", pollId)
                    put("timestamp", System.currentTimeMillis())
                }
                MainActivity.dispatchNotificationAction(readPayload.toString())
                return
            }
            OnNotificationHelper.ACTION_DISMISSED -> {
                if (chatId.isNotBlank()) OnNotificationHelper.clearHistory(context, chatId)
                NotificationManagerCompat.from(context).cancel(notifId)
                return
            }
        }

        val replyText = when (action) {
            OnNotificationHelper.ACTION_REPLY -> RemoteInput.getResultsFromIntent(intent)
                ?.getCharSequence(OnNotificationHelper.KEY_TEXT_REPLY)
                ?.toString()
                ?.trim()
                .orEmpty()
            OnNotificationHelper.ACTION_QUICK_SUGGESTION -> suggestion
            else -> ""
        }
        val reactionEmoji = if (action == OnNotificationHelper.ACTION_REACT_LIKE) "👍" else ""

        if (replyText.isEmpty() && reactionEmoji.isEmpty()) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext

        val targetCollection = if (
            kind in listOf("channel", "status", "poll", "comment") ||
            (kind == "reaction" && (channelId.isNotBlank() || statusId.isNotBlank() || pollId.isNotBlank()))
        ) {
            "postComments"
        } else {
            "messages"
        }

        val eventPayload = JSONObject().apply {
            put("action", if (reactionEmoji.isNotEmpty()) "react" else "reply")
            put("collection", targetCollection)
            put("chatId", chatId)
            put("kind", kind)
            put("messageId", messageId)
            put("channelId", channelId)
            put("statusId", statusId)
            put("moodId", moodId)
            put("pollId", pollId)
            put("targetUid", senderUid)
            put("fromUid", OnNotificationHelper.getBridgeString(appContext, "uid"))
            if (replyText.isNotEmpty()) put("text", replyText)
            if (reactionEmoji.isNotEmpty()) put("emoji", reactionEmoji)
            put("timestamp", System.currentTimeMillis())
        }

        executor.execute {
            try {
                // 1. Update notification inline so user gets immediate feedback
                val displayPayload = OnPushPayload(
                    kind = kind,
                    chatId = chatId,
                    messageId = messageId,
                    senderUid = senderUid,
                    senderName = senderName.ifBlank { title },
                    senderAvatar = "",
                    groupName = if (kind == "group") title else "",
                    groupAvatar = "",
                    channelName = if (kind == "channel") title else "",
                    channelAvatar = "",
                    channelId = channelId,
                    isVerified = false,
                    statusId = statusId,
                    mediaType = "text",
                    fileName = "",
                    duration = "",
                    rawText = "",
                    suggestion = suggestion,
                    relayUrl = relayUrl,
                    timestamp = System.currentTimeMillis(),
                    moodId = moodId,
                    pollId = pollId,
                )
                OnNotificationHelper.showWhatsAppStyleNotification(
                    context = appContext,
                    payload = displayPayload,
                    appendUserReply = if (reactionEmoji.isNotEmpty()) "Réaction envoyée : $reactionEmoji" else replyText,
                )

                // 2. Notify active WebView bridge if app is open in memory
                MainActivity.dispatchNotificationAction(eventPayload.toString())

                // 3. Deliver directly to configured server relay (if HTTPS endpoint provided)
                if (relayUrl.startsWith("https://")) {
                    postJson(relayUrl, eventPayload.toString())
                }

                // 4. Write directly to Firestore REST API when projectId + authenticated idToken were synced
                val projectId = OnNotificationHelper.getBridgeString(appContext, "project_id")
                val idToken = OnNotificationHelper.getBridgeString(appContext, "id_token")
                val fromUid = OnNotificationHelper.getBridgeString(appContext, "uid")
                if (projectId.isNotBlank() && idToken.isNotBlank() && fromUid.isNotBlank()) {
                    writeToFirestoreRest(
                        projectId = projectId,
                        idToken = idToken,
                        collection = targetCollection,
                        fromUid = fromUid,
                        chatId = chatId,
                        messageId = messageId,
                        text = replyText,
                        emoji = reactionEmoji,
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun writeToFirestoreRest(
        projectId: String,
        idToken: String,
        collection: String,
        fromUid: String,
        chatId: String,
        messageId: String,
        text: String,
        emoji: String,
    ) {
        val url = "https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/$collection"
        val fields = JSONObject().apply {
            put("chatId", JSONObject().put("stringValue", chatId))
            put("fromUid", JSONObject().put("stringValue", fromUid))
            put("postId", JSONObject().put("stringValue", messageId))
            put("text", JSONObject().put("stringValue", if (text.isNotEmpty()) text else emoji))
            if (emoji.isNotEmpty()) {
                put("reactionEmoji", JSONObject().put("stringValue", emoji))
            }
            put("t", JSONObject().put("integerValue", System.currentTimeMillis().toString()))
        }
        val body = JSONObject().put("fields", fields).toString()
        postJson(url, body, bearerToken = idToken)
    }

    private fun postJson(urlStr: String, body: String, bearerToken: String? = null) {
        try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 5000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                if (!bearerToken.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $bearerToken")
                }
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body)
                writer.flush()
            }
            conn.responseCode
            conn.disconnect()
        } catch (_: Exception) {
            // Network errors fail silently without crashing the receiver
        }
    }

    companion object {
        private val executor = Executors.newSingleThreadExecutor()
    }
}
