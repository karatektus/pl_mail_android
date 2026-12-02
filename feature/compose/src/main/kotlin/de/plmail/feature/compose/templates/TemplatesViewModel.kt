package de.plmail.feature.compose.templates

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import de.plmail.core.data.TemplateLibrary
import de.plmail.core.data.TemplatePlace
import de.plmail.core.data.TemplateRepository
import de.plmail.core.data.TemplateWrite
import de.plmail.jmap.methods.NewTemplateFolder
import de.plmail.jmap.methods.Template
import de.plmail.jmap.methods.TemplateFields
import de.plmail.jmap.methods.TemplatePlacement
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The template being edited, in its stored form — `{{variables}}` and all. The screen turns the
 * body into chips when it loads it and back when it saves, so nothing here knows about the editor.
 *
 * [serial] changes whenever a different template is put in front of the editor, which is how the
 * screen knows to load it rather than keep what is being typed.
 */
data class TemplateDraft(
    val id: String?,
    val name: String,
    val subject: String,
    val htmlBody: String,
    val place: TemplatePlace,
    val serial: Int,
)

data class TemplatesUiState(
    val library: TemplateLibrary? = null,
    val isLoading: Boolean = true,
    val isFailed: Boolean = false,
    val editing: TemplateDraft? = null,
    val isSaving: Boolean = false,
    /** The server's refusal, or why a call failed, for a snackbar. */
    val problem: String? = null,
)

/**
 * Settings → Templates: the tree, the editor, and the folders (#116).
 *
 * Every change is written at once and the tree re-read after it, as the web does: the server
 * decides where a template lands (a folder decides its account) and what its body becomes, so the
 * tree drawn is always the server's and never a guess at it.
 */
@HiltViewModel
class TemplatesViewModel @Inject constructor(private val templates: TemplateRepository) :
    ViewModel() {

    private val _state = MutableStateFlow(TemplatesUiState())
    val state: StateFlow<TemplatesUiState> = _state.asStateFlow()

    private var serial = 0

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val library = runCatching { templates.library() }.getOrNull()

            _state.update {
                it.copy(
                    library = library ?: it.library,
                    isLoading = false,
                    isFailed = library == null,
                )
            }
        }
    }

    fun open(template: Template) {
        _state.update {
            it.copy(
                editing =
                    TemplateDraft(
                        id = template.id,
                        name = template.name,
                        subject = template.subject.orEmpty(),
                        htmlBody = template.htmlBody,
                        place = placeOf(template, it.library),
                        serial = ++serial,
                    )
            )
        }
    }

    /** A new, empty template filed at [place]. */
    fun create(place: TemplatePlace) {
        _state.update {
            it.copy(
                editing =
                    TemplateDraft(
                        id = null,
                        name = "",
                        subject = "",
                        htmlBody = "",
                        place = place,
                        serial = ++serial,
                    )
            )
        }
    }

    fun close() {
        _state.update { it.copy(editing = null) }
    }

    /**
     * Writes the editor's fields and goes back to the tree, which is re-read so it shows where the
     * server filed the template and the body as it stored it. A refusal keeps the editor open, with
     * what was typed, and says why.
     */
    fun save(name: String, subject: String, htmlBody: String, place: TemplatePlace) {
        val draft = _state.value.editing ?: return

        _state.update { it.copy(isSaving = true) }

        viewModelScope.launch {
            val write = attempt {
                templates.save(
                    id = draft.id,
                    fields =
                        TemplateFields(
                            name = name.trim(),
                            subject = subject.trim(),
                            htmlBody = htmlBody,
                            placement = TemplatePlacement(place.accountId, place.folderId),
                        ),
                )
            }

            _state.update { state ->
                when (write) {
                    is TemplateWrite.Saved -> state.copy(isSaving = false, editing = null)
                    is TemplateWrite.Refused ->
                        state.copy(isSaving = false, problem = write.error.words())
                }
            }

            if (write is TemplateWrite.Saved) refresh()
        }
    }

    /** A copy beside the original, "Copy of …", opened for editing straight away. */
    fun duplicate(template: Template, copyName: String) {
        viewModelScope.launch {
            val place = placeOf(template, _state.value.library)
            val write = attempt {
                templates.save(
                    id = null,
                    fields =
                        TemplateFields(
                            name = copyName,
                            subject = template.subject.orEmpty(),
                            htmlBody = template.htmlBody,
                            placement = TemplatePlacement(place.accountId, place.folderId),
                        ),
                )
            }

            when (write) {
                is TemplateWrite.Saved -> {
                    open(
                        template.copy(
                            id = write.id,
                            name = copyName,
                            htmlBody = write.htmlBody ?: template.htmlBody,
                        )
                    )
                    refresh()
                }
                is TemplateWrite.Refused -> _state.update { it.copy(problem = write.error.words()) }
            }
        }
    }

    fun delete(id: String) = write { templates.delete(id) }.also { close() }

    fun createFolder(name: String, place: TemplatePlace) = write {
        templates.createFolder(
            NewTemplateFolder(
                name = name.trim(),
                accountId = place.accountId.takeIf { place.folderId == null },
                parentId = place.folderId,
            )
        )
    }

    fun renameFolder(id: String, name: String) = write { templates.renameFolder(id, name.trim()) }

    fun deleteFolder(id: String) = write { templates.deleteFolder(id) }

    fun problemShown() {
        _state.update { it.copy(problem = null) }
    }

    private fun write(call: suspend () -> TemplateWrite) {
        viewModelScope.launch {
            when (val write = attempt(call)) {
                is TemplateWrite.Saved -> refresh()
                is TemplateWrite.Refused -> _state.update { it.copy(problem = write.error.words()) }
            }
        }
    }

    private suspend fun attempt(call: suspend () -> TemplateWrite): TemplateWrite = runCatching {
        call()
    }
        .getOrElse {
            TemplateWrite.Refused(
                de.plmail.jmap.methods.SetError(type = "failed", description = it.message)
            )
        }

    private fun de.plmail.jmap.methods.SetError.words(): String =
        description?.takeIf { it.isNotBlank() } ?: type

    private fun placeOf(template: Template, library: TemplateLibrary?): TemplatePlace =
        library?.placements()?.firstOrNull {
            it.folderId == template.folderId &&
                (template.folderId != null || it.accountId == template.accountId)
        } ?: TemplatePlace(template.accountId, template.folderId, 0)
}
