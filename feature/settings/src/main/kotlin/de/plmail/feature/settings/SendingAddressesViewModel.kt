package de.plmail.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.SendingAddress
import de.plmail.core.data.SendingAddresses
import de.plmail.jmap.methods.IdentityPatch
import de.plmail.jmap.methods.NewIdentity
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Saving, and how it went: the editor closes on [Done], and shows [Failed]'s words. */
sealed interface AddressWrite {
    data object Idle : AddressWrite

    data object Saving : AddressWrite

    data object Done : AddressWrite

    data class Failed(val message: String?) : AddressWrite
}

/**
 * An Always Bcc (#931) or a default Reply-To (#264) as the editor left it: the account's list, or
 * the address's own.
 */
data class ListEdit(val inherit: Boolean, val own: List<String>) {

    /** Whether it now follows the account and did not before. */
    fun returnsToAccount(inherited: Boolean?): Boolean = inherit && inherited != true

    /** The address's own list where that is new, or null where nothing changed. */
    fun newList(inherited: Boolean?, stored: List<String>): List<String>? = own.takeIf {
        !inherit && (inherited == true || it != stored)
    }
}

/** One account's sending addresses, and editing them (#119). */
@HiltViewModel
class SendingAddressesViewModel @Inject constructor(private val addresses: SendingAddresses) :
    ViewModel() {

    private val accountKey = MutableStateFlow<String?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val list: StateFlow<List<SendingAddress>> =
        accountKey
            .flatMapLatest { key -> key?.let(addresses::of) ?: emptyFlow() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Whether the signature is the person's to write, or their organisation's (#193). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val maySign: StateFlow<Boolean> =
        accountKey
            .flatMapLatest { key -> key?.let(addresses::maySign) ?: emptyFlow() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    private val _write = MutableStateFlow<AddressWrite>(AddressWrite.Idle)
    val write: StateFlow<AddressWrite> = _write.asStateFlow()

    fun open(accountKey: String) {
        this.accountKey.value = accountKey
    }

    fun settle() = _write.update { AddressWrite.Idle }

    /** Only what changed is sent; see [IdentityPatch]. */
    fun save(
        address: SendingAddress,
        name: String,
        htmlSignature: String?,
        bcc: ListEdit?,
        replyTo: ListEdit?,
    ) = run {
        addresses.update(
            it,
            address.identityId,
            IdentityPatch(
                name = name.trim().takeIf { new -> new != address.name },
                htmlSignature = htmlSignature,
                inheritBcc = bcc?.returnsToAccount(address.bccInherited) == true,
                bcc = bcc?.newList(address.bccInherited, address.bcc),
                inheritReplyTo = replyTo?.returnsToAccount(address.replyToInherited) == true,
                replyTo = replyTo?.newList(address.replyToInherited, address.replyTo),
            ),
        )
    }

    fun add(email: String, name: String, htmlSignature: String) = run {
        addresses.add(it, NewIdentity(email.trim(), name.trim(), htmlSignature))
    }

    fun remove(address: SendingAddress) = run { addresses.remove(it, address.identityId) }

    private fun run(block: suspend (String) -> Unit) {
        val key = accountKey.value ?: return
        if (_write.value == AddressWrite.Saving) return

        _write.value = AddressWrite.Saving
        viewModelScope.launch {
            _write.value =
                runCatching { block(key) }
                    .fold({ AddressWrite.Done }, { AddressWrite.Failed(it.message) })
        }
    }
}
