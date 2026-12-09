package de.plmail.feature.onboarding

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.ConnectionAttempt
import de.plmail.core.data.ServerConnector
import de.plmail.core.datastore.CredentialStore
import de.plmail.core.datastore.KeyVault
import de.plmail.core.datastore.ServerConnection
import de.plmail.jmap.client.Credential
import de.plmail.jmap.client.PairingInvitation
import de.plmail.jmap.client.PairingUri
import de.plmail.jmap.client.ParsedAddress
import de.plmail.jmap.client.ParsedInvitation
import de.plmail.jmap.client.ServerAddress
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Onboarding, as a state machine over one connector and one store.
 *
 * The ordering rule the whole class exists to enforce: **nothing is written until a session has
 * come back**. Every path — pasted password, tapped deep link, key accepted on the second attempt —
 * ends at the same [ConnectionAttempt.Connected], and only [confirm] persists. A flow that saved
 * the address as soon as it was typed, or the credential as soon as it was pasted, would leave the
 * app launching into a mailbox it cannot reach, with no screen able to explain why.
 */
@HiltViewModel
class OnboardingViewModel
@Inject
constructor(
    private val connector: ServerConnector,
    private val credentials: CredentialStore,
    private val keys: KeyVault,
    private val saved: SavedStateHandle,
) : ViewModel() {

    private val _state = MutableStateFlow(OnboardingUiState())
    val state: StateFlow<OnboardingUiState> = _state.asStateFlow()

    /** A pairing code, once one has been scanned or tapped. Never surfaced in [state]. */
    private var invitation: PairingInvitation? = null

    fun addressChanged(text: String) {
        if (text != _state.value.address) forgetInvitation()

        _state.update {
            it.copy(
                address = text,
                noBrowser = false,
                // Cleared rather than recomputed: the previous failure was
                // about the previous address, and leaving it under a field the
                // user is actively fixing reads as though the new text is
                // already wrong too.
                addressProblem = ServerAddress.parse(text),
                failure = null,
            )
        }
    }

    fun appPasswordChanged(text: String) {
        val password = text.trim()
        if (password != _state.value.appPassword) forgetInvitation()

        _state.update { it.copy(appPassword = password, failure = null) }
    }

    /**
     * Lets the form take over from a scanned invitation (#2).
     *
     * A scan fills the address in and connects on its own. When that fails — a code with an address
     * that does not answer from here, say — the form is what the user turns to, and what they type
     * is what they mean: kept, the invitation went on winning in [connect], and "Connect" with a
     * corrected address and a pasted app password tried the scanned address again. Any edit drops
     * it; scanning again brings a fresh one.
     */
    private fun forgetInvitation() {
        if (invitation == null) return

        invitation = null
        _state.update { it.copy(isPairing = false) }
    }

    /**
     * Signs in through the browser (#187): asks the screen to open the server's sign-in page, which
     * hands a pairing code back through the deep link once the person has signed in and confirmed.
     *
     * The verifier is kept in [saved] rather than a field: the browser is in front while the person
     * signs in — long enough, with a password manager and a second factor, for the system to stop
     * this process — and without it the code that comes back cannot be redeemed.
     */
    fun signInWithBrowser() {
        val current = _state.value
        val address = current.parsedAddress ?: return
        if (current.isBusy) return

        val signIn = connector.browserSignIn(address)

        saved[PENDING_VERIFIER] = signIn.verifier
        _state.update { it.copy(browserUrl = signIn.url, noBrowser = false, failure = null) }
    }

    /** The screen has handed [OnboardingUiState.browserUrl] to a browser. */
    fun browserOpened() {
        _state.update { it.copy(browserUrl = null) }
    }

    /** No browser could open the page; nothing will come back for the verifier to redeem. */
    fun browserUnavailable() {
        saved.remove<String>(PENDING_VERIFIER)
        _state.update { it.copy(browserUrl = null, noBrowser = true) }
    }

    /**
     * Takes a `plmail://pair?…` URI, from the camera or from a tapped link.
     *
     * Silently ignores anything that is not one. The deep link is the app's entry point for the
     * scheme, so it will be handed URIs meant for other parts of the app as those arrive, and the
     * scanner sees every barcode in frame — neither is a failure to report.
     */
    fun invitationReceived(uri: String) {
        when (val parsed = PairingUri.parse(uri)) {
            is ParsedInvitation.Valid -> invitationScanned(parsed.invitation)
            is ParsedInvitation.Incomplete,
            ParsedInvitation.NotAPairingUri -> Unit
        }
    }

    /**
     * The same entry point for a code that arrived through the camera.
     *
     * Takes the parsed invitation rather than a URI the scanner would have to rebuild: the scanner
     * has already parsed it to decide the barcode was ours, and re-encoding it only to parse it
     * again is a second place for the two to disagree.
     */
    fun invitationScanned(scanned: PairingInvitation) {
        // The code a browser sign-in hands back is refused without the
        // verifier this app made for it. Attached to whatever invitation comes
        // next, since nothing in the link says where it came from: a QR code's
        // code ignores it, and it is good for one code either way.
        val verifier = saved.remove<String>(PENDING_VERIFIER)

        invitation = if (verifier != null) scanned.copy(verifier = verifier) else scanned
        _state.update {
            it.copy(
                address = scanned.address.display,
                addressProblem = ParsedAddress.Valid(scanned.address),
                isPairing = true,
                failure = null,
            )
        }

        connect()
    }

    /**
     * Attempts the connection the current state describes.
     *
     * One entry point for both routes so that the trust prompt, the retry after accepting a key and
     * the failure handling exist once. The alternative — a `pair()` and a `signIn()` each with
     * their own copy — is how one of them ends up missing the trust case.
     */
    fun connect() {
        val current = _state.value
        val pending = invitation

        if (current.isBusy) return
        if (pending == null && !current.canConnect) return

        _state.update { it.copy(step = OnboardingStep.Connecting, failure = null) }

        viewModelScope.launch {
            val outcome =
                if (pending != null) {
                    connector.pair(pending, current.acceptedKey)
                } else {
                    connector.verify(
                        address = requireNotNull(current.parsedAddress),
                        credential = Credential.AppPassword(current.appPassword),
                        pinned = current.acceptedKey,
                    )
                }

            _state.update { it.reduce(outcome) }
        }
    }

    /**
     * Accepts the presented key and tries again.
     *
     * The fingerprint is kept in memory rather than saved here. The user has agreed to a key, not
     * yet to the server, and if the retry fails nothing should have been written — otherwise a typo
     * in an address would leave a pin behind for a host they never connected to.
     */
    fun acceptKey() {
        val step = _state.value.step
        if (step !is OnboardingStep.ConfirmKey) return

        _state.update { it.copy(acceptedKey = step.fingerprint, step = OnboardingStep.Entry) }
        connect()
    }

    /** Declines the key and returns to the form, leaving nothing pinned. */
    fun rejectKey() {
        _state.update { it.copy(step = OnboardingStep.Entry, acceptedKey = null) }
    }

    /**
     * Saves the connection the user has just been shown.
     *
     * The only method that writes anything, and it can only be reached from
     * [OnboardingStep.Confirm] — which is only reachable from a session that came back.
     */
    fun confirm() {
        val step = _state.value.step
        if (step !is OnboardingStep.Confirm) return

        viewModelScope.launch {
            // The keys first. Saving the connection is what moves the app off
            // this screen, and the scope this runs in goes with it.
            //
            // Replaces whatever an earlier pairing left: none, when this one
            // brought none, because a device paired again may be paired to
            // somebody else.
            keys.save(step.server.pairedKeys)

            credentials.save(
                ServerConnection(
                    address = step.server.address,
                    credential = step.server.credential,
                    pinnedKey = step.server.pinnedKey,
                    username = step.server.username,
                )
            )

            _state.update { it.copy(step = OnboardingStep.Done) }
        }
    }

    /** Backs out of the confirmation without saving, e.g. it was the wrong one of two boxes. */
    fun cancelConfirmation() {
        _state.update { it.copy(step = OnboardingStep.Entry) }
    }

    private companion object {
        const val PENDING_VERIFIER = "browserSignInVerifier"
    }

    private fun OnboardingUiState.reduce(outcome: ConnectionAttempt): OnboardingUiState =
        when (outcome) {
            is ConnectionAttempt.Connected ->
                copy(step = OnboardingStep.Confirm(outcome.server), failure = null)

            is ConnectionAttempt.NeedsTrust ->
                copy(step = OnboardingStep.ConfirmKey(outcome.host, outcome.fingerprint))

            is ConnectionAttempt.Refused ->
                copy(step = OnboardingStep.Entry, failure = outcome.error)
        }
}
