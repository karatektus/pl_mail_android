package de.plmail.core.data

import de.plmail.core.datastore.EncryptionRules
import de.plmail.crypto.MailAddress
import de.plmail.crypto.OutgoingContent
import de.plmail.crypto.OutgoingFile
import de.plmail.crypto.OutgoingMessages
import de.plmail.crypto.UnlockedAddressKey
import de.plmail.crypto.UnlockedSmimeKey
import de.plmail.jmap.client.JmapClient
import de.plmail.jmap.mail.EmailAddress
import de.plmail.jmap.methods.ContactKeyLookup
import de.plmail.jmap.methods.ContactKeyLookupResult
import de.plmail.jmap.methods.RecipientKey
import de.plmail.jmap.methods.RecipientPolicySet
import de.plmail.jmap.protocol.AccountId
import de.plmail.jmap.protocol.Capability
import de.plmail.jmap.protocol.RequestBuilder
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.pgpainless.PGPainless

/**
 * Whether a message can go out end-to-end encrypted, and the encrypting itself (#9, phase 4).
 *
 * The composer asks [keysFor] as recipients are added: the server answers per address with the key
 * it holds — looking one up through WKD and the key servers when it has none — and with the key the
 * From address signs with. [plan] turns that into the composer's decision, by the web app's rules.
 *
 * [seal] runs when the message is saved: it asks the server again, without looking anything up, so
 * the message is encrypted to the keys the server will check it against — a key accepted on the web
 * while the person was writing is the one used, and the import is not refused.
 */
@Singleton
class OutgoingEncryption
@Inject
constructor(
    private val clients: AccountClients,
    private val encryption: EncryptionRepository,
) {

    /**
     * What plMail knows about the keys of [addresses], for a message from [from] in [accountId].
     *
     * [RecipientKeys.Unavailable] when encryption does not apply on this device at all: a server
     * without it, or a device paired without keys. Throws when the server cannot be asked.
     */
    suspend fun keysFor(
        accountId: String,
        from: String,
        addresses: List<String>,
        lookUp: Boolean,
    ): RecipientKeys {
        val client = clients.current() ?: return RecipientKeys.Unavailable
        if (client.session().keys == null) return RecipientKeys.Unavailable

        // Without opening protected keys: nobody is asked to confirm it is them
        // for typing an address.
        val signers = encryption.signers()
        // A shared mailbox whose key was not handed over is worth saying (#273), to somebody who
        // has keys here at all.
        val mayBeWaiting =
            AccountId(accountId) in client.session().accountsWithOwnKey && encryption.hasKeysHere()
        if (signers.isEmpty && !mayBeWaiting) return RecipientKeys.Unavailable

        val answer = lookup(client, AccountId(accountId), from, addresses, lookUp)
        val sender = answer.sender
        val certificate = sender?.smime

        return RecipientKeys.Known(
            ownKey = signers.holds(sender),
            isWaitingForKey =
                sender?.mailbox != null && sender.fingerprint != null && !signers.holds(sender),
            byAddress = answer.recipients.associateBy { it.email.lowercase() },
            ownCertificate =
                certificate != null &&
                    signers.certificates.any { it.equals(certificate, ignoreCase = true) },
        )
    }

    /**
     * Opens the signing keys now, asking the person to confirm it is them if they are protected —
     * before a message is handed to the send queue, which has no screen to ask on. False when they
     * declined. The keys then stay open in memory for a few minutes, long enough for the send.
     */
    suspend fun openKeys(): Boolean =
        try {
            encryption.unlockedAddressKeys(interactive = true)
            true
        } catch (_: KeysLocked) {
            false
        }

    /**
     * The message, encrypted to every recipient and to the sender, signed by the sender: the bytes
     * to upload and import, and the fingerprints the import names.
     *
     * Throws [EncryptionRefused] when a recipient has no key, or the From address none this device
     * opens — the composer checked both, but the answer can change between its check and this.
     */
    internal suspend fun seal(
        client: JmapClient,
        accountId: AccountId,
        draft: ComposeDraft,
        from: SealAs,
        files: List<OutgoingFile>,
        rules: EncryptionRules = EncryptionRules(),
    ): SealedMessage {
        val recipients = (draft.to + draft.cc + draft.bcc).mapNotNull { it.email?.trim() }
        val answer = lookup(client, accountId, from.email, recipients, lookUp = false)

        if (!from.encrypt) return sign(draft, from, files, answer, rules)

        if (from.scheme == EncryptionScheme.SMIME) {
            return sealSmime(draft, from, files, recipients, answer, rules)
        }

        val missing = recipients.filter { answer.forAddress(it)?.key == null }
        if (missing.isNotEmpty()) throw EncryptionRefused.Missing(missing.distinct())

        val signer = signingKey(answer)
        val publicKeys =
            recipients.mapNotNull { answer.forAddress(it)?.key }.distinctBy { it.fingerprint }

        val content = content(draft, from, files.withKeyOf(signer, rules))

        return withContext(Dispatchers.Default) {
            val raw =
                try {
                    val certificates = publicKeys.map {
                        PGPainless.getInstance().readKey().parseCertificate(it.publicKey)
                    }

                    OutgoingMessages.seal(content, certificates, signer, rules.protectSubject)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    // A key that cannot be read or cannot encrypt: expired,
                    // revoked, or without an encryption subkey.
                    throw EncryptionRefused.Unusable
                }

            SealedMessage(
                raw = raw,
                fingerprints =
                    (publicKeys.map { it.fingerprint } + signer.fingerprint)
                        .map { it.lowercase() }
                        .distinct(),
                signer = signer.fingerprint.lowercase(),
            )
        }
    }

    /**
     * The message signed and left readable (#274). No fingerprints: nobody has to be able to open
     * it, so the server only asks who signed.
     */
    private suspend fun sign(
        draft: ComposeDraft,
        from: SealAs,
        files: List<OutgoingFile>,
        answer: ContactKeyLookupResult,
        rules: EncryptionRules,
    ): SealedMessage {
        val certificate =
            if (from.scheme == EncryptionScheme.SMIME) signingCertificate(from, answer) else null
        val key = if (certificate == null) signingKey(answer) else null
        val content = content(draft, from, key?.let { files.withKeyOf(it, rules) } ?: files)

        return withContext(Dispatchers.Default) {
            try {
                SealedMessage(
                    raw =
                        if (certificate != null) OutgoingMessages.signSmime(content, certificate)
                        else OutgoingMessages.sign(content, key!!),
                    fingerprints = emptyList(),
                    signer = (certificate?.fingerprint ?: key!!.fingerprint).lowercase(),
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                throw EncryptionRefused.Unsignable
            }
        }
    }

    /**
     * The opened key the server names for the From address: the person's, or their copy of the
     * shared mailbox's (#273), which signs for the mailbox and nothing else does.
     */
    private suspend fun signingKey(answer: ContactKeyLookupResult): UnlockedAddressKey {
        val keys =
            try {
                encryption.unlockedKeys(interactive = true)
            } catch (_: KeysLocked) {
                throw EncryptionRefused.Locked
            }
        val mailbox = answer.sender?.mailbox?.toString()
        val candidates =
            if (mailbox == null) keys.addressKeys
            else keys.mailboxKeys.filter { it.accountId == mailbox && it.isActive }.map { it.key }

        return candidates.firstOrNull { it.fingerprint.equals(answer.sender?.fingerprint, true) }
            ?: throw if (mailbox == null) EncryptionRefused.NoOwnKey
            else EncryptionRefused.NoMailboxKey
    }

    /** The opened certificate the server names for the From address. */
    private suspend fun signingCertificate(
        from: SealAs,
        answer: ContactKeyLookupResult,
    ): UnlockedSmimeKey {
        val keys =
            try {
                encryption.unlockedKeys(interactive = true).smimeKeys
            } catch (_: KeysLocked) {
                throw EncryptionRefused.Locked
            }

        return keys.firstOrNull { it.fingerprint.equals(answer.sender?.smime, ignoreCase = true) }
            ?: keys.firstOrNull { it.servesAt(from.email) }
            ?: throw EncryptionRefused.NoOwnCertificate
    }

    /**
     * These files and the sender's public key, where the person wants it sent along. A message that
     * was sealed before and reopened has it already.
     */
    private fun List<OutgoingFile>.withKeyOf(
        signer: UnlockedAddressKey,
        rules: EncryptionRules,
    ): List<OutgoingFile> {
        if (!rules.attachPublicKey) return this
        val key = OutgoingMessages.publicKeyFile(signer)

        return filterNot { it.name == key.name } + key
    }

    /**
     * The S/MIME branch of [seal] (#47): every recipient's current certificate and the sender's
     * own, signed with the certificate the server names for the From address — the one it checks
     * the import's `signer` against.
     */
    private suspend fun sealSmime(
        draft: ComposeDraft,
        from: SealAs,
        files: List<OutgoingFile>,
        recipients: List<String>,
        answer: ContactKeyLookupResult,
        rules: EncryptionRules,
    ): SealedMessage {
        val missing = recipients.filter { answer.forAddress(it)?.smime == null }
        if (missing.isNotEmpty()) throw EncryptionRefused.Missing(missing.distinct())

        val signer = signingCertificate(from, answer)
        val certificates =
            recipients.mapNotNull { answer.forAddress(it)?.smime }.distinctBy { it.fingerprint }
        val content = content(draft, from, files)

        return withContext(Dispatchers.Default) {
            val raw =
                try {
                    OutgoingMessages.sealSmime(
                        content,
                        certificates.map { it.certificate },
                        signer,
                        rules.protectSubject,
                    )
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    // A certificate that cannot be read, or is not RSA.
                    throw EncryptionRefused.Unusable
                }

            SealedMessage(
                raw = raw,
                fingerprints =
                    (certificates.map { it.fingerprint } + signer.fingerprint)
                        .map { it.lowercase() }
                        .distinct(),
                signer = signer.fingerprint.lowercase(),
            )
        }
    }

    private fun content(draft: ComposeDraft, from: SealAs, files: List<OutgoingFile>) =
        OutgoingContent(
            from = MailAddress(from.email, from.name),
            to = draft.to.toMailAddresses(),
            cc = draft.cc.toMailAddresses(),
            bcc = draft.bcc.toMailAddresses(),
            replyTo = draft.replyTo.toMailAddresses(),
            subject = draft.subject,
            html = draft.bodyHtml,
            text = DecryptedHtml.toText(draft.bodyHtml),
            files = files,
            messageId = OutgoingMessages.messageId(from.email),
            date = ZonedDateTime.now(),
            inReplyTo = draft.inReplyTo.orEmpty().map(::bracketed),
            references = draft.references.orEmpty().map(::bracketed),
        )

    /**
     * Stores whether mail to [email] is encrypted from now on (#109): [encrypt] is one of
     * [RecipientPolicySet.POLICIES]. Returns what the server stored; throws when it refused or
     * could not be asked.
     */
    suspend fun setPolicy(email: String, encrypt: String): String {
        val client = clients.current() ?: error("Not connected to a server.")
        val request = RequestBuilder(using = Capability.USING_KEYS)
        val call = request.add(RecipientPolicySet(email.trim().lowercase(), encrypt))

        return client.send(request).result(call).encrypt
    }

    private suspend fun lookup(
        client: JmapClient,
        accountId: AccountId,
        from: String,
        addresses: List<String>,
        lookUp: Boolean,
    ): ContactKeyLookupResult {
        val wanted = addresses.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()

        val request = RequestBuilder(using = Capability.USING_KEYS)
        val call =
            request.add(
                ContactKeyLookup(
                    emails = wanted.take(ContactKeyLookup.MAX),
                    lookup = lookUp,
                    accountId = accountId,
                    from = from,
                )
            )

        return client.send(request).result(call)
    }

    /** JMAP carries Message-IDs without their brackets; the header has them. */
    private fun bracketed(id: String): String =
        id.trim().let { if (it.startsWith("<")) it else "<$it>" }

    private fun List<EmailAddress>.toMailAddresses(): List<MailAddress> = mapNotNull { address ->
        address.email?.trim()?.takeIf { it.isNotEmpty() }?.let { MailAddress(it, address.name) }
    }
}

/**
 * The address an encrypted or signed message is written from: the composer knows it, the draft
 * keeps it.
 */
data class SealAs(
    val email: String,
    val name: String? = null,
    /** OpenPGP, or S/MIME when that is what every recipient can be reached with (#47). */
    val scheme: EncryptionScheme = EncryptionScheme.PGP,
    /** False for a message that is signed and stays readable (#274). */
    val encrypt: Boolean = true,
)

/** How a message is end-to-end encrypted, or signed. */
enum class EncryptionScheme {
    PGP,
    SMIME,
}

internal class SealedMessage(
    val raw: ByteArray,
    val fingerprints: List<String>,
    val signer: String,
)

/** Why a message that was to be encrypted was not. Nothing was saved or sent. */
sealed class EncryptionRefused(message: String) : IllegalStateException(message) {

    class Missing(val addresses: List<String>) :
        EncryptionRefused(
            "There is no key for ${addresses.joinToString(", ")}. Remove them, or switch " +
                "encryption off for this message."
        )

    object NoOwnKey :
        EncryptionRefused(
            "You have no key for this From address, so nothing can be signed or encrypted from it."
        )

    object NoMailboxKey :
        EncryptionRefused(
            "Nobody has handed you this shared mailbox's key yet, so nothing can be signed or " +
                "encrypted from it."
        )

    object NoOwnCertificate :
        EncryptionRefused(
            "You have no S/MIME certificate for this From address, so this message cannot be " +
                "signed or encrypted with S/MIME."
        )

    object Unusable : EncryptionRefused("The message could not be encrypted. Nothing was sent.")

    object Unsignable : EncryptionRefused("The message could not be signed. Nothing was sent.")

    object SignerRefused :
        EncryptionRefused(
            "The server did not accept the key this message was signed with. Nothing was sent; " +
                "send it again, or switch signing off for this message."
        )

    object Locked :
        EncryptionRefused(
            "Your keys are locked on this device. Confirm it is you, or switch encryption and " +
                "signing off for this message."
        )

    object KeysChanged :
        EncryptionRefused(
            "A recipient's key changed while you were writing. Nothing was sent; send it again."
        )
}

/** What the server knows about the keys of a message's recipients. */
sealed interface RecipientKeys {

    /** Encryption does not apply here: no support on the server, or no keys on this device. */
    data object Unavailable : RecipientKeys

    data class Known(
        /** Whether the From address has a key, and this device opens it. */
        val ownKey: Boolean,
        /** By lower-cased address. An address missing here has not been asked about yet. */
        val byAddress: Map<String, RecipientKey>,
        /** Whether the From address has an S/MIME certificate this device opens (#47). */
        val ownCertificate: Boolean = false,
        /**
         * Whether the From address signs with a shared mailbox's key that nobody has handed this
         * person yet (#273). [ownKey] is then false.
         */
        val isWaitingForKey: Boolean = false,
    ) : RecipientKeys
}

/** The person's choice for this one message. */
enum class EncryptionMode {
    /** Encrypt when every recipient can be reached encrypted — the default. */
    AUTO,
    ON,
    OFF,
}

/** What the composer is going to do, and what stops it. */
data class EncryptionPlan(
    /** Whether encryption applies to this message at all; the composer shows nothing otherwise. */
    val available: Boolean = false,
    val encrypt: Boolean = false,
    /** Signed; always so when [encrypt]. */
    val sign: Boolean = false,
    /** Whether this device can sign for the From address, so that signing is offered at all. */
    val canSign: Boolean = false,
    /** How, when [encrypt]: OpenPGP unless S/MIME is the way every recipient can be reached. */
    val scheme: EncryptionScheme = EncryptionScheme.PGP,
    /** Recipients that have not been asked about yet: nothing is decided while there are any. */
    val pending: Boolean = false,
    val blocked: EncryptionBlock? = null,
    /**
     * Recipients without a key, when the message goes out unencrypted because of them though others
     * have one: the composer says so.
     */
    val unencryptedFor: List<String> = emptyList(),
)

sealed interface EncryptionBlock {
    /** Encryption is on, and these recipients have no key. */
    data class Missing(val addresses: List<String>) : EncryptionBlock

    /**
     * A recipient asks for encryption, or the person sends nothing half encrypted, and these cannot
     * be reached encrypted.
     */
    data class Partial(val addresses: List<String>) : EncryptionBlock

    /** Encryption or signing is on, and the From address has no key this device opens. */
    data object NoOwnKey : EncryptionBlock

    /** The From address is a shared mailbox's, and its key was not handed over yet (#273). */
    data object NoMailboxKey : EncryptionBlock

    /** Encryption is on, and this device holds no keys. */
    data object NoKeysHere : EncryptionBlock

    /** The keys here are protected, and the person did not confirm it is them. */
    data object KeysLocked : EncryptionBlock

    /** The same, for a message that was only to be signed. */
    data object KeysLockedForSigning : EncryptionBlock
}

/**
 * The web app's decision (`#plan()` in `assets/controllers/compose/encryption_controller.js`).
 * [keys] is null until the server has been asked. "Reachable" means with OpenPGP when every
 * recipient has a key, otherwise with S/MIME when every recipient has a certificate, the sender has
 * one and there is no Bcc (#47).
 * - **On**: encrypted; blocked while recipients are not reachable — the shorter list is named.
 * - **Auto**: encrypted when every recipient is reachable and nobody is set to `never`. When some
 *   are and others are not, the message goes out unencrypted and the composer says for whom — or is
 *   blocked, when one of the recipients is set to `always` or the person sends nothing half
 *   encrypted ([EncryptionRules.blockPartialEncryption]).
 * - **Off**: not encrypted.
 *
 * A message that is not encrypted may still be signed (#274), by [signing]: **On** and **Off** say
 * so, **Auto** signs for anybody who can check it — a recipient with a key or a certificate — for
 * one set to be signed to always, and for everybody with [EncryptionRules.signPlainMail]. With
 * S/MIME when there is a certificate and nobody else on the message uses OpenPGP: every mail
 * program checks that one, where a `signature.asc` is an attachment nobody asked for.
 */
fun plan(
    mode: EncryptionMode,
    addresses: List<String>,
    keys: RecipientKeys?,
    /** The Bcc recipients among [addresses]: S/MIME is not used with any. */
    bcc: List<String> = emptyList(),
    signing: EncryptionMode = EncryptionMode.AUTO,
    rules: EncryptionRules = EncryptionRules(),
): EncryptionPlan {
    val known =
        when (keys) {
            // Not asked yet: nothing shown, nothing decided.
            null -> return EncryptionPlan(encrypt = mode == EncryptionMode.ON, pending = true)
            RecipientKeys.Unavailable ->
                return if (mode == EncryptionMode.ON) {
                    EncryptionPlan(
                        available = true,
                        encrypt = true,
                        blocked = EncryptionBlock.NoKeysHere,
                    )
                } else {
                    EncryptionPlan()
                }
            is RecipientKeys.Known -> keys
        }

    val wanted = addresses.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
    val pending = wanted.any { it !in known.byAddress }
    val answers = wanted.mapNotNull { known.byAddress[it] }
    val pgpMissing = answers.filter { it.key == null }.map { it.email }
    val smimeMissing = answers.filter { it.smime == null }.map { it.email }
    val hasBcc = bcc.any { it.isNotBlank() }

    // A shared mailbox's key that was not handed over yet decides as if it were here, and is said
    // below: the message would be encrypted, and must not go out readable for want of it (#273).
    val mayHaveKey = known.ownKey || known.isWaitingForKey

    // OpenPGP whenever everyone has a key; S/MIME when everyone has a
    // certificate, the sender has one too and nobody is in Bcc (S/MIME names
    // every recipient in the envelope).
    val scheme =
        when {
            wanted.isNotEmpty() && pgpMissing.isEmpty() && mayHaveKey -> EncryptionScheme.PGP
            known.ownCertificate && !hasBcc && wanted.isNotEmpty() && smimeMissing.isEmpty() ->
                EncryptionScheme.SMIME
            else -> null
        }
    // Who to name when neither works: the shorter list, as the web app does.
    val missing =
        when {
            scheme != null -> emptyList()
            known.ownCertificate && !hasBcc && smimeMissing.size < pgpMissing.size -> smimeMissing
            else -> pgpMissing
        }
    val canSign = known.ownKey || known.ownCertificate

    val reachable = answers.any { it.key != null || it.smime != null }

    val plan =
        when (mode) {
            EncryptionMode.OFF -> EncryptionPlan(available = true, pending = pending)
            EncryptionMode.ON ->
                EncryptionPlan(
                    available = true,
                    encrypt = true,
                    scheme = scheme ?: EncryptionScheme.PGP,
                    pending = pending,
                    blocked =
                        when {
                            scheme != null -> null
                            !canSign && !mayHaveKey -> EncryptionBlock.NoOwnKey
                            wanted.isNotEmpty() && pgpMissing.isEmpty() -> EncryptionBlock.NoOwnKey
                            missing.isNotEmpty() -> EncryptionBlock.Missing(missing)
                            else -> null
                        },
                )
            EncryptionMode.AUTO -> {
                val encrypt = scheme != null && !pending && answers.none { it.refusesEncryption }
                val partial =
                    if (!encrypt && (canSign || mayHaveKey) && missing.isNotEmpty() && reachable)
                        missing
                    else emptyList()

                EncryptionPlan(
                    available = true,
                    encrypt = encrypt,
                    scheme = scheme ?: EncryptionScheme.PGP,
                    pending = pending,
                    blocked =
                        EncryptionBlock.Partial(partial).takeIf {
                            partial.isNotEmpty() &&
                                (rules.blockPartialEncryption || answers.any { it.wantsEncryption })
                        },
                    unencryptedFor = partial,
                )
            }
        }

    if (plan.encrypt) {
        val lacksKey = known.isWaitingForKey && plan.scheme == EncryptionScheme.PGP
        return plan.copy(
            sign = true,
            canSign = canSign,
            blocked = plan.blocked ?: EncryptionBlock.NoMailboxKey.takeIf { lacksKey },
        )
    }

    val sign =
        when (signing) {
            EncryptionMode.ON -> true
            EncryptionMode.OFF -> false
            EncryptionMode.AUTO ->
                canSign &&
                    wanted.isNotEmpty() &&
                    (rules.signPlainMail || reachable || answers.any { it.wantsSignature })
        }
    val othersUsePgp = answers.any { !it.own && it.key != null }

    return plan.copy(
        sign = sign,
        canSign = canSign,
        scheme =
            if (known.ownCertificate && (!othersUsePgp || !known.ownKey)) EncryptionScheme.SMIME
            else EncryptionScheme.PGP,
        // Asked for by hand, and nothing to do it with: said, not left out.
        blocked =
            plan.blocked
                ?: when {
                    !sign || canSign -> null
                    known.isWaitingForKey -> EncryptionBlock.NoMailboxKey
                    else -> EncryptionBlock.NoOwnKey
                },
    )
}
