package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.NotificationActionReceiver
import com.example.R
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class OnPushPayload(
    val kind: String, // "dm", "group", "channel", "status", "mood", "streak", "poll", "comment", "reaction"
    val chatId: String,
    val messageId: String,
    val senderUid: String,
    val senderName: String,
    val senderAvatar: String,
    val groupName: String,
    val groupAvatar: String,
    val channelName: String,
    val channelAvatar: String,
    val channelId: String,
    val isVerified: Boolean,
    val statusId: String,
    val mediaType: String, // "text", "voice", "audio", "image", "photo", "video", "document", "file", "quiz", "poll"
    val fileName: String,
    val duration: String,
    val rawText: String,
    val suggestion: String,
    val relayUrl: String,
    val timestamp: Long,
    val streakDays: Int = 0,
    val streakExpiring: Boolean = false,
    val moodId: String = "",
    val pollId: String = "",
    val musicTitle: String = "",
    val musicArtist: String = "",
    val previewUrl: String = "",
    val albumArt: String = "",
) {
    val notificationId: Int
        get() = chatId.hashCode()

    val isGroupOrChannel: Boolean
        get() = kind == "group" || kind == "channel" || (kind == "poll" && (groupName.isNotBlank() || channelName.isNotBlank()))

    fun formattedPreview(): String {
        val cleanText = rawText.trim()
        val media = mediaType.lowercase()
        return when (kind) {
            "status" -> when {
                media in listOf("image", "photo") && cleanText.isBlank() -> "📷 Photo en statut"
                media == "video" && cleanText.isBlank() -> "🎥 Vidéo en statut"
                media in listOf("voice", "audio") && cleanText.isBlank() -> formatVoice(duration)
                cleanText.isNotBlank() -> truncate(cleanText, 85)
                else -> "👀 Nouveau statut"
            }
            "mood" -> {
                val trackLabel = listOf(musicTitle.trim(), musicArtist.trim())
                    .filter { it.isNotEmpty() }
                    .joinToString(" – ")
                when {
                    trackLabel.isNotBlank() && cleanText.isNotBlank() ->
                        "🎵 ${truncate(trackLabel, 38)} · ${truncate(cleanText, 42)}"
                    trackLabel.isNotBlank() -> "🎵 ${truncate(trackLabel, 80)}"
                    cleanText.isNotBlank() -> truncate(cleanText, 85)
                    else -> "💭 Nouvelle humeur"
                }
            }
            "streak" -> when {
                cleanText.isNotBlank() -> truncate(cleanText, 85)
                streakExpiring && streakDays > 0 -> "⏳ Ta flamme de $streakDays jours va expirer ! Écris vite 🔥"
                streakExpiring -> "⏳ Ta flamme va expirer bientôt ! Écris vite 🔥"
                streakDays > 0 -> "🔥 Flamme de $streakDays jours maintenue !"
                else -> "🔥 Continue ta série de messages !"
            }
            "poll" -> when {
                cleanText.isBlank() -> "📊 Nouveau sondage"
                cleanText.contains("📊") || cleanText.startsWith("Sondage", ignoreCase = true) -> truncate(cleanText, 85)
                else -> "📊 Sondage · ${truncate(cleanText, 72)}"
            }
            "comment" -> when {
                cleanText.isBlank() -> "💬 Nouveau commentaire"
                cleanText.startsWith("💬") -> truncate(cleanText, 85)
                else -> "💬 ${truncate(cleanText, 80)}"
            }
            "reaction" -> if (cleanText.isNotBlank()) truncate(cleanText, 85) else "❤️ Nouvelle réaction"
            "channel" -> when {
                media == "document" || media == "file" -> {
                    val label = if (fileName.isNotBlank()) "📄 Document : $fileName" else "📄 Épreuve / Document"
                    if (cleanText.isNotBlank()) "$label · ${truncate(cleanText, 55)}" else label
                }
                media == "video" -> if (cleanText.isNotBlank()) "🎥 Cours vidéo · ${truncate(cleanText, 65)}" else "🎥 Cours vidéo"
                media == "quiz" -> if (cleanText.isNotBlank()) "❓ Quiz · ${truncate(cleanText, 70)}" else "❓ Nouveau quiz"
                media == "poll" -> if (cleanText.isNotBlank()) "📊 Sondage · ${truncate(cleanText, 70)}" else "📊 Nouveau sondage"
                media in listOf("image", "photo") -> if (cleanText.isNotBlank()) "📷 Photo · ${truncate(cleanText, 70)}" else "📷 Photo"
                media in listOf("voice", "audio") -> formatVoice(duration)
                else -> truncate(cleanText.ifBlank { "Nouvelle publication" }, 85)
            }
            else -> when {
                media in listOf("voice", "audio") -> formatVoice(duration)
                media in listOf("image", "photo") -> if (cleanText.isNotBlank()) "📷 Photo · ${truncate(cleanText, 70)}" else "📷 Photo"
                media == "video" -> if (cleanText.isNotBlank()) "🎥 Vidéo · ${truncate(cleanText, 70)}" else "🎥 Vidéo"
                media == "poll" -> if (cleanText.isNotBlank()) "📊 Sondage · ${truncate(cleanText, 70)}" else "📊 Nouveau sondage"
                media == "document" || media == "file" -> {
                    if (fileName.isNotBlank()) "📄 Document : $fileName" else "📄 Document"
                }
                else -> truncate(cleanText.ifBlank { "Nouveau message" }, 85)
            }
        }
    }

    private fun formatVoice(rawDur: String): String {
        val clean = rawDur.trim()
        return if (clean.isNotEmpty()) "🎤 Message vocal ($clean)" else "🎤 Message vocal"
    }

    companion object {
        fun truncate(text: String, maxChars: Int = 85): String {
            val singleLine = text.replace(Regex("\\s+"), " ").trim()
            return if (singleLine.length <= maxChars) singleLine
            else singleLine.take((maxChars - 3).coerceAtLeast(1)).trimEnd() + "..."
        }

        fun fromSources(
            title: String?,
            body: String?,
            data: JSONObject?,
        ): OnPushPayload {
            val obj = data ?: JSONObject()
            val kind = obj.optString("kind", obj.optString("type", "dm")).lowercase().let {
                when (it) {
                    "group", "grp", "groupe" -> "group"
                    "channel", "chan", "chaine", "chaîne", "community", "communaute", "communauté" -> "channel"
                    "status", "statut" -> "status"
                    "mood", "humeur", "note" -> "mood"
                    "streak", "flamme", "streaks" -> "streak"
                    "poll", "sondage", "vote" -> "poll"
                    "comment", "commentaire" -> "comment"
                    "reaction", "réaction", "like" -> "reaction"
                    else -> "dm"
                }
            }
            val senderName = obj.optString("senderName")
                .ifBlank { obj.optString("authorName") }
                .ifBlank { obj.optString("fromName") }
                .ifBlank { title.orEmpty() }
                .ifBlank { "ON by New Air" }
            val senderUid = obj.optString("senderUid").ifBlank { obj.optString("fromUid") }
            val groupName = obj.optString("groupName").ifBlank { if (kind == "group") title.orEmpty() else "" }
            val channelName = obj.optString("channelName").ifBlank { if (kind == "channel") title.orEmpty() else "" }
            val channelId = obj.optString("channelId")
            val statusId = obj.optString("statusId")
            val moodId = obj.optString("moodId")
            val pollId = obj.optString("pollId")
            val streakDays = obj.optInt("streakDays", obj.optInt("streakCount", 0)).coerceAtLeast(0)
            val streakExpiring = obj.optBoolean("streakExpiring", obj.optBoolean("expiringSoon", false))
            val chatId = obj.optString("chatId")
                .ifBlank { obj.optString("conversationId") }
                .ifBlank { if (kind == "channel" && channelId.isNotBlank()) "chan_$channelId" else "" }
                .ifBlank { if (kind == "status" && statusId.isNotBlank()) "status_$statusId" else "" }
                .ifBlank { if (kind == "mood" && moodId.isNotBlank()) "mood_$moodId" else "" }
                .ifBlank { if (kind == "poll" && pollId.isNotBlank()) "poll_$pollId" else "" }
                .ifBlank { "${kind}_${senderUid.ifBlank { senderName }}" }

            val rawText = obj.optString("text")
                .ifBlank { obj.optString("message") }
                .ifBlank { obj.optString("caption") }
                .ifBlank { body.orEmpty() }

            val defaultSuggestion = when (kind) {
                "channel" -> "Merci !"
                "status" -> "Super !"
                "mood" -> "Répondre"
                "streak" -> "Salut !"
                "poll" -> "Bien vu !"
                "comment" -> "Merci !"
                "reaction" -> "Super !"
                else -> "Bien reçu !"
            }
            val suggestion = obj.optString("suggestion")
                .ifBlank { obj.optString("quickReply") }
                .ifBlank { defaultSuggestion }

            val rawDuration = obj.optString("duration").ifBlank {
                val sec = obj.optInt("durationSec", -1)
                if (sec >= 0) "${sec / 60}:%02d".format(sec % 60) else ""
            }

            return OnPushPayload(
                kind = kind,
                chatId = chatId,
                messageId = obj.optString("messageId").ifBlank { obj.optString("msgId") },
                senderUid = senderUid,
                senderName = senderName,
                senderAvatar = obj.optString("senderAvatar")
                    .ifBlank { obj.optString("imageUrl") }
                    .ifBlank { obj.optString("avatarUrl") },
                groupName = groupName,
                groupAvatar = obj.optString("groupAvatar"),
                channelName = channelName,
                channelAvatar = obj.optString("channelAvatar"),
                channelId = channelId,
                isVerified = obj.optBoolean("verified", obj.optBoolean("certifie", false)),
                statusId = statusId,
                mediaType = obj.optString("mediaType").ifBlank { obj.optString("msgKind", "text") },
                fileName = obj.optString("fileName"),
                duration = rawDuration,
                rawText = rawText,
                suggestion = suggestion,
                relayUrl = obj.optString("relayUrl"),
                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                streakDays = streakDays,
                streakExpiring = streakExpiring,
                moodId = moodId,
                pollId = pollId,
                musicTitle = obj.optString("musicTitle").ifBlank { obj.optString("trackName") },
                musicArtist = obj.optString("musicArtist").ifBlank { obj.optString("artistName") },
                previewUrl = obj.optString("previewUrl").takeIf { it.startsWith("https://") }.orEmpty(),
                albumArt = obj.optString("albumArt")
                    .ifBlank { obj.optString("artworkUrl100") }
                    .takeIf { it.startsWith("https://") }
                    .orEmpty(),
            )
        }
    }
}

object OnNotificationHelper {

    const val WEB_APP_URL = "https://on-newair.web.app/"
    const val SUPABASE_PUSH_URL = "https://tfcbmgqcdjvbrpsehthk.supabase.co/functions/v1/send-push"
    const val DEFAULT_AVATAR_URL = "https://on-newair.web.app/icon-512.png"

    const val CHANNEL_ID = "on_messages_high_v2"
    private const val LEGACY_CHANNEL_ID = "on_messages_high"
    private const val CHANNEL_NAME = "Messages & Alertes ON"
    private const val CHANNEL_DESC = "Notifications prioritaires des discussions, groupes, chaînes et statuts."
    private const val PREFS_HISTORY = "on_notif_history_store"
    private const val PREFS_BRIDGE = "on_android_bridge_store"
    private const val MAX_STACKED_MESSAGES = 8

    const val KEY_TEXT_REPLY = "key_text_reply"
    const val ACTION_REPLY = "com.example.action.REPLY"
    const val ACTION_REACT_LIKE = "com.example.action.REACT_LIKE"
    const val ACTION_QUICK_SUGGESTION = "com.example.action.QUICK_SUGGESTION"
    const val ACTION_MARK_READ = "com.example.action.MARK_READ"
    const val ACTION_DISMISSED = "com.example.action.DISMISSED"

    const val EXTRA_CHAT_ID = "extra_chat_id"
    const val EXTRA_KIND = "extra_kind"
    const val EXTRA_MESSAGE_ID = "extra_message_id"
    const val EXTRA_SENDER_UID = "extra_sender_uid"
    const val EXTRA_SENDER_NAME = "extra_sender_name"
    const val EXTRA_CHANNEL_ID = "extra_channel_id"
    const val EXTRA_STATUS_ID = "extra_status_id"
    const val EXTRA_MOOD_ID = "extra_mood_id"
    const val EXTRA_POLL_ID = "extra_poll_id"
    const val EXTRA_MUSIC_TITLE = "extra_music_title"
    const val EXTRA_MUSIC_ARTIST = "extra_music_artist"
    const val EXTRA_PREVIEW_URL = "extra_preview_url"
    const val EXTRA_SUGGESTION = "extra_suggestion"
    const val EXTRA_RELAY_URL = "extra_relay_url"
    const val EXTRA_NOTIF_ID = "extra_notif_id"
    const val EXTRA_CONVERSATION_TITLE = "extra_conversation_title"

    private val VIBRATION_PATTERN = longArrayOf(0L, 250L, 100L, 250L)

    private fun getNotificationSoundUri(context: Context): android.net.Uri {
        return try {
            android.net.Uri.parse("android.resource://${context.packageName}/${R.raw.on_notif_chime}")
        } catch (_: Exception) {
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        }
    }

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            // Clean up legacy channel so users don't see duplicate channels in Android settings
            try {
                manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
            } catch (_: Throwable) {
                // Ignore
            }
            val soundUri = getNotificationSoundUri(context)
            val audioAttributes = AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .build()

            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = CHANNEL_DESC
                enableVibration(true)
                vibrationPattern = VIBRATION_PATTERN
                enableLights(true)
                lightColor = 0xFFFF5A6E.toInt()
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
                setShowBadge(true)
                setSound(soundUri, audioAttributes)
            }
            manager.createNotificationChannel(channel)
        } catch (e: Throwable) {
            e.printStackTrace()
        }
    }

    fun showWhatsAppStyleNotification(
        context: Context,
        payload: OnPushPayload,
        appendUserReply: String? = null,
    ) {
        ensureNotificationChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val conversationTitle = when (payload.kind) {
            "group" -> payload.groupName.ifBlank { "Groupe ON" }
            "channel" -> {
                val base = payload.channelName.ifBlank { payload.senderName.ifBlank { "Chaîne ON" } }
                if (payload.isVerified) "$base ✓" else base
            }
            "status" -> "${payload.senderName.ifBlank { "Membre" }} • Nouveau statut"
            "mood" -> {
                val base = payload.senderName.ifBlank { "Membre" }
                if (payload.musicTitle.isNotBlank() || payload.previewUrl.isNotBlank()) "$base • Humeur 🎵"
                else "$base • Humeur"
            }
            "streak" -> {
                val base = payload.senderName.ifBlank { "ON by New Air" }
                when {
                    payload.streakExpiring && payload.streakDays > 0 -> "$base · ⏳ 🔥 ${payload.streakDays}"
                    payload.streakDays > 0 -> "$base · 🔥 ${payload.streakDays}"
                    else -> "$base · 🔥"
                }
            }
            "poll" -> when {
                payload.channelName.isNotBlank() -> payload.channelName
                payload.groupName.isNotBlank() -> payload.groupName
                else -> "${payload.senderName.ifBlank { "Communauté" }} • Sondage"
            }
            "comment" -> when {
                payload.channelName.isNotBlank() -> payload.channelName
                payload.groupName.isNotBlank() -> payload.groupName
                else -> "${payload.senderName.ifBlank { "Membre" }} • Commentaire"
            }
            "reaction" -> when {
                payload.channelName.isNotBlank() -> payload.channelName
                payload.groupName.isNotBlank() -> payload.groupName
                else -> "${payload.senderName.ifBlank { "Membre" }} • Réaction"
            }
            else -> payload.senderName.ifBlank { "ON by New Air" }
        }

        val avatarUrl = when (payload.kind) {
            "group" -> payload.groupAvatar.ifBlank { payload.senderAvatar }
            "channel" -> payload.channelAvatar.ifBlank { payload.senderAvatar }
            "poll", "comment", "reaction" -> payload.channelAvatar
                .ifBlank { payload.groupAvatar }
                .ifBlank { payload.senderAvatar }
            "mood" -> payload.senderAvatar.ifBlank { payload.albumArt }
            else -> payload.senderAvatar
        }.ifBlank { DEFAULT_AVATAR_URL }
        val avatarBitmap = loadCircularAvatar(context, avatarUrl, payload.senderName)
        val avatarIcon = IconCompat.createWithBitmap(avatarBitmap)

        // Stack messages per chatId exactly like WhatsApp
        val history = appendMessageToHistory(
            context = context,
            chatId = payload.chatId,
            senderName = if (appendUserReply != null) "Moi" else payload.senderName,
            text = appendUserReply ?: payload.formattedPreview(),
            timestamp = if (appendUserReply != null) System.currentTimeMillis() else payload.timestamp,
            isMe = appendUserReply != null,
        )

        val mePerson = Person.Builder().setName("Moi").build()
        val style = NotificationCompat.MessagingStyle(mePerson)
        when {
            payload.isGroupOrChannel -> {
                style.setGroupConversation(true)
                style.setConversationTitle(conversationTitle)
            }
            payload.kind in listOf("status", "mood", "streak", "poll", "comment", "reaction") -> {
                style.setGroupConversation(false)
                style.setConversationTitle(conversationTitle)
            }
            else -> {
                style.setGroupConversation(false)
            }
        }

        history.forEach { entry ->
            val person = if (entry.isMe) {
                mePerson
            } else {
                Person.Builder()
                    .setName(entry.senderName)
                    .setIcon(avatarIcon)
                    .build()
            }
            val displayText = if (payload.kind == "group" && !entry.isMe) {
                "${entry.senderName} : ${entry.text}"
            } else {
                entry.text
            }
            style.addMessage(displayText, entry.timestamp, person)
        }

        val notifId = payload.notificationId
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CHAT_ID, payload.chatId)
            putExtra(EXTRA_KIND, payload.kind)
            putExtra(EXTRA_MESSAGE_ID, payload.messageId)
            putExtra(EXTRA_CHANNEL_ID, payload.channelId)
            putExtra(EXTRA_STATUS_ID, payload.statusId)
            putExtra(EXTRA_MOOD_ID, payload.moodId)
            putExtra(EXTRA_POLL_ID, payload.pollId)
            putExtra(EXTRA_MUSIC_TITLE, payload.musicTitle)
            putExtra(EXTRA_MUSIC_ARTIST, payload.musicArtist)
            putExtra(EXTRA_PREVIEW_URL, payload.previewUrl)
            putExtra(EXTRA_SENDER_UID, payload.senderUid)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // Action 1: Inline Reply (RemoteInput)
        val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
            .setLabel("Répondre...")
            .build()
        val replyPendingIntent = buildActionPendingIntent(
            context = context,
            action = ACTION_REPLY,
            requestCode = notifId * 10 + 1,
            payload = payload,
            conversationTitle = conversationTitle,
            mutable = true,
        )
        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_stat_on,
            "Répondre",
            replyPendingIntent,
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .build()

        // Action 2: Quick Reaction 👍
        val reactPendingIntent = buildActionPendingIntent(
            context = context,
            action = ACTION_REACT_LIKE,
            requestCode = notifId * 10 + 2,
            payload = payload,
            conversationTitle = conversationTitle,
            mutable = false,
        )
        val reactAction = NotificationCompat.Action.Builder(
            0,
            "👍 Réagir",
            reactPendingIntent,
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_THUMBS_UP)
            .build()

        // Action 3: Mark as Read
        val markReadPendingIntent = buildActionPendingIntent(
            context = context,
            action = ACTION_MARK_READ,
            requestCode = notifId * 10 + 3,
            payload = payload,
            conversationTitle = conversationTitle,
            mutable = false,
        )
        val markReadAction = NotificationCompat.Action.Builder(
            0,
            "Marquer comme lu",
            markReadPendingIntent,
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        // Action 4: One-tap Quick Suggestion Reply
        val quickPendingIntent = buildActionPendingIntent(
            context = context,
            action = ACTION_QUICK_SUGGESTION,
            requestCode = notifId * 10 + 4,
            payload = payload,
            conversationTitle = conversationTitle,
            mutable = false,
        )
        val quickAction = NotificationCompat.Action.Builder(
            0,
            payload.suggestion,
            quickPendingIntent,
        ).build()

        // Swipe dismiss clears stacked history
        val deletePendingIntent = buildActionPendingIntent(
            context = context,
            action = ACTION_DISMISSED,
            requestCode = notifId * 10 + 5,
            payload = payload,
            conversationTitle = conversationTitle,
            mutable = false,
        )

        val soundUri = getNotificationSoundUri(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_on)
            .setLargeIcon(avatarBitmap)
            .setContentTitle(conversationTitle)
            .setContentText(history.lastOrNull()?.text ?: payload.formattedPreview())
            .setStyle(style)
            .setColor(0xFFFF5A6E.toInt())
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setDefaults(NotificationCompat.DEFAULT_LIGHTS)
            .setSound(soundUri)
            .setVibrate(VIBRATION_PATTERN)
            .setAutoCancel(true)
            .setGroup(payload.chatId)
            .setNumber(history.size)
            .setContentIntent(contentPendingIntent)
            .setDeleteIntent(deletePendingIntent)
            .addAction(replyAction)
            .addAction(markReadAction)
            .addAction(reactAction)
            .addAction(quickAction)

        if (appendUserReply != null) {
            builder.setOnlyAlertOnce(true)
        }

        try {
            NotificationManagerCompat.from(context).notify(notifId, builder.build())
        } catch (_: SecurityException) {
            // Permission revoked between check and notify
        }
    }

    private fun buildActionPendingIntent(
        context: Context,
        action: String,
        requestCode: Int,
        payload: OnPushPayload,
        conversationTitle: String,
        mutable: Boolean,
    ): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_CHAT_ID, payload.chatId)
            putExtra(EXTRA_KIND, payload.kind)
            putExtra(EXTRA_MESSAGE_ID, payload.messageId)
            putExtra(EXTRA_SENDER_UID, payload.senderUid)
            putExtra(EXTRA_SENDER_NAME, payload.senderName)
            putExtra(EXTRA_CHANNEL_ID, payload.channelId)
            putExtra(EXTRA_STATUS_ID, payload.statusId)
            putExtra(EXTRA_MOOD_ID, payload.moodId)
            putExtra(EXTRA_POLL_ID, payload.pollId)
            putExtra(EXTRA_SUGGESTION, payload.suggestion)
            putExtra(EXTRA_RELAY_URL, payload.relayUrl)
            putExtra(EXTRA_NOTIF_ID, payload.notificationId)
            putExtra(EXTRA_CONVERSATION_TITLE, conversationTitle)
        }
        val mutability = if (mutable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or mutability,
        )
    }

    private data class StackedMessage(
        val senderName: String,
        val text: String,
        val timestamp: Long,
        val isMe: Boolean,
    )

    private fun appendMessageToHistory(
        context: Context,
        chatId: String,
        senderName: String,
        text: String,
        timestamp: Long,
        isMe: Boolean,
    ): List<StackedMessage> {
        val prefs = context.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
        val raw = prefs.getString(chatId, null)
        val list = mutableListOf<StackedMessage>()
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list += StackedMessage(
                        senderName = o.optString("s"),
                        text = o.optString("t"),
                        timestamp = o.optLong("ts"),
                        isMe = o.optBoolean("me"),
                    )
                }
            } catch (_: Exception) {
                list.clear()
            }
        }
        list += StackedMessage(senderName, text, timestamp, isMe)
        val trimmed = if (list.size > MAX_STACKED_MESSAGES) list.takeLast(MAX_STACKED_MESSAGES) else list
        val out = JSONArray()
        trimmed.forEach { m ->
            out.put(
                JSONObject()
                    .put("s", m.senderName)
                    .put("t", m.text)
                    .put("ts", m.timestamp)
                    .put("me", m.isMe),
            )
        }
        prefs.edit().putString(chatId, out.toString()).apply()
        return trimmed
    }

    fun clearHistory(context: Context, chatId: String) {
        context.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE).edit().remove(chatId).apply()
    }

    fun saveBridgeSession(
        context: Context,
        uid: String? = null,
        relayUrl: String? = null,
        projectId: String? = null,
        idToken: String? = null,
        fcmToken: String? = null,
        oneSignalSubId: String? = null,
    ) {
        val editor = context.getSharedPreferences(PREFS_BRIDGE, Context.MODE_PRIVATE).edit()
        if (uid != null) editor.putString("uid", uid)
        if (relayUrl != null) editor.putString("relay_url", relayUrl)
        if (projectId != null) editor.putString("project_id", projectId)
        if (idToken != null) editor.putString("id_token", idToken)
        if (fcmToken != null) editor.putString("fcm_token", fcmToken)
        if (oneSignalSubId != null) editor.putString("onesignal_sub_id", oneSignalSubId)
        editor.apply()
    }

    fun getBridgeString(context: Context, key: String): String =
        context.getSharedPreferences(PREFS_BRIDGE, Context.MODE_PRIVATE).getString(key, "").orEmpty()

    fun clearBridgeSession(context: Context) {
        context.getSharedPreferences(PREFS_BRIDGE, Context.MODE_PRIVATE).edit()
            .remove("uid")
            .remove("id_token")
            .apply()
    }

    private fun loadCircularAvatar(context: Context, url: String, senderName: String = "ON"): Bitmap {
        val cleanUrl = url.trim()
        val downloaded = if (cleanUrl.startsWith("https://")) {
            try {
                val conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 3000
                    readTimeout = 3000
                    doInput = true
                }
                conn.connect()
                if (conn.responseCode in 200..299) {
                    conn.inputStream.use { BitmapFactory.decodeStream(it) }
                } else null
            } catch (_: Throwable) {
                null
            }
        } else null

        if (downloaded != null) {
            return toCircularBitmap(downloaded)
        }

        // Fallback: generate a clean gradient blue circular bitmap with sender's initial
        return generateInitialCircularBitmap(senderName)
    }

    private fun generateInitialCircularBitmap(name: String): Bitmap {
        val size = 192
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Background circle with nice gradient / vibrant blue
        paint.color = 0xFF3B82F6.toInt() // Vibrant blue #3B82F6
        val radius = size / 2f
        canvas.drawCircle(radius, radius, radius, paint)

        // Text initial
        val initial = name.trim().take(1).uppercase().ifBlank { "O" }
        paint.color = 0xFFFFFFFF.toInt()
        paint.textSize = 88f
        paint.textAlign = Paint.Align.CENTER
        paint.isSubpixelText = true

        val textBounds = Rect()
        paint.getTextBounds(initial, 0, initial.length, textBounds)
        val y = radius + (textBounds.height() / 2f) - textBounds.bottom

        canvas.drawText(initial, radius, y, paint)
        return output
    }

    private fun toCircularBitmap(bitmap: Bitmap): Bitmap {
        val size = minOf(bitmap.width, bitmap.height).coerceIn(64, 256)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = size / 2f
        canvas.drawCircle(radius, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val srcLeft = (bitmap.width - size.coerceAtMost(bitmap.width)) / 2
        val srcTop = (bitmap.height - size.coerceAtMost(bitmap.height)) / 2
        val srcRect = Rect(
            srcLeft,
            srcTop,
            srcLeft + size.coerceAtMost(bitmap.width),
            srcTop + size.coerceAtMost(bitmap.height),
        )
        canvas.drawBitmap(bitmap, srcRect, Rect(0, 0, size, size), paint)
        return output
    }
}
