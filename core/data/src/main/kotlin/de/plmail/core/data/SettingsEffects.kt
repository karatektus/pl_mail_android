package de.plmail.core.data

import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** What this phone does itself once a setting has changed on the server. */
fun interface SettingsEffects {
    suspend fun after(id: String, value: JsonElement)
}

/**
 * The settings this app keeps a copy of or draws by, read again as soon as one is changed here
 * instead of at the next sync. Everything else needs nothing: the server does it.
 */
class ServerSettingsEffects
@Inject
constructor(
    private val clients: AccountClients,
    private val appearance: AppearanceRepository,
    private val preferences: ServerPreferencesRepository,
    private val notifications: NotificationSettingsRepository,
    private val remoteImages: RemoteImagesRepository,
    private val tabs: InboxTabRepository,
    private val sync: DeltaSync,
) : SettingsEffects {

    override suspend fun after(id: String, value: JsonElement) {
        try {
            when (id) {
                in APPEARANCE -> {
                    appearance.follow(APPEARANCE.getValue(id))
                    appearance.refresh()
                }
                in PREFERENCES -> preferences.refresh()
                "notificationContent",
                "notifySkipRead" -> notifications.refresh()
                "inboxTabs" ->
                    (value as? JsonPrimitive)?.booleanOrNull?.let { tabs.adoptWantsTabs(it) }
                "alwaysShowImages" -> {
                    clients.current()?.invalidateSession()
                    remoteImages.refresh()
                }
                in SESSION -> {
                    clients.current()?.invalidateSession()
                    sync.syncAll()
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // The setting is stored either way; the next sync brings the rest.
        }
    }

    internal companion object {
        /** The settings the phone's look follows, by the name `Appearance` has for each. */
        val APPEARANCE =
            mapOf(
                "theme" to "theme",
                "density" to "density",
                "sidebarDensity" to "sidebarDensity",
                "listDensity" to "listDensity",
                "readingDensity" to "readingDensity",
                "fontFamily" to "fontFamily",
                "fontScale" to "fontScale",
                "paneAlpha" to "paneAlpha",
                "messageList.avatars" to "listAvatars",
                "messageList.accountCorner" to "accountCorner",
                "messageList.preview" to "previewLines",
                "messageList.unreadEmphasis" to "unreadEmphasis",
            )

        /** The settings [ServerPreferencesRepository] keeps. */
        val PREFERENCES =
            DESCRIBED +
                setOf(
                    "undoSendSeconds",
                    "replyAllByDefault",
                    "newestFirst",
                    "markReadAfter",
                    "forwardQuoteFolded",
                    "tabUnreadCount",
                    "messageList.attachments",
                    "messageList.labels",
                    "messageList.sender",
                    "messageList.date",
                    "messageList.messageCount",
                    "messageList.replied",
                    "messageList.star",
                    "protectSubject",
                    "attachPublicKey",
                    "signPlainMail",
                    "blockPartialEncryption",
                )

        /** Answers the Session carries, which decide how lists are paged and drawn. */
        val SESSION =
            setOf(
                "conversationView",
                "accountInboxTabs",
                "labelsByAccount",
                "labelsApart",
                "foldersInLabels",
            )
    }
}
