package app.luma.feature.wardrobe.reference

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.luma.core.common.Outcome
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferenceSlot
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaReferenceSheet
import app.luma.designsystem.icons.LumaIcons
import app.luma.feature.wardrobe.data.WardrobeEnvironment
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import app.luma.feature.wardrobe.ui.WardrobeMessage
import app.luma.feature.wardrobe.ui.WardrobeMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Settings key of Settings > Wardrobe > Reference photo (screen 23). */
const val REFERENCE_SETTINGS_KEY = "wardrobe.reference"

/** Reference commands shared by the sheet and the picker; every one is reversible. */
class ReferenceActions(
    private val env: WardrobeEnvironment,
    private val scope: CoroutineScope,
    private val messages: WardrobeMessages,
) {
    /** Removes with a short Undo; the store purges the file when the snackbar ends. */
    fun remove(photo: ReferencePhoto, alsoDeletePreviews: Boolean = false) {
        scope.launch {
            when (val r = env.references.remove(photo.id, alsoDeletePreviews)) {
                is Outcome.Success ->
                    messages.post(
                        WardrobeMessage(
                            text = "Reference removed",
                            actionLabel = "Undo",
                            undo = { env.references.undoRemove(r.value) },
                        )
                    )
                is Outcome.Failure -> messages.post("Couldn't remove the reference.")
            }
        }
    }
}

/**
 * The reference sheet for one request (spec "Your reference", screens 16, 19, 20). Change, Retake
 * and Add open the picker (screen 22) with the slot; the picker returns here with this request's
 * choice intact because the include flag lives in the caller's controller, not in the picker.
 */
@Composable
fun ReferenceSheetHost(
    visible: Boolean,
    ui: ReferenceUi,
    included: Boolean,
    onIncludedChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onOpenPicker: (ReferenceSlot?, Boolean) -> Unit,
    onRemove: (ReferencePhoto) -> Unit,
    onOpenSettings: (String) -> Unit,
    onChooseAnotherModel: (() -> Unit)? = null,
) {
    var explain by rememberSaveable { mutableStateOf(false) }
    val images = LocalWardrobeImages.current
    LumaReferenceSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        status = ui.status,
        included = included,
        onIncludedChange = onIncludedChange,
        onChange = { onOpenPicker(ReferenceSlot.FullBody, false) },
        onRetake = { onOpenPicker(ReferenceSlot.FullBody, true) },
        onAdd = { onOpenPicker(null, false) },
        onRemove = {
            ui.photo?.let(onRemove)
            onDismiss()
        },
        onManageInSettings = { onOpenSettings(REFERENCE_SETTINGS_KEY) },
        onWhatIsUploaded = { explain = true },
        photo = images.reference(ui.photo),
        detail = ui.detail,
        reason = ui.reason,
        canAddAnother = ui.canAddAnother,
        onChooseAnotherModel = onChooseAnotherModel,
    )
    if (explain) {
        LumaDialog(
            title = "What gets uploaded",
            body =
                "Only when you include it: this reference photo and the item cutouts, resized and " +
                    "without location or file names. Nothing else from your library. It's stored " +
                    "privately on this phone, encrypted and not backed up. Removing it can't recall " +
                    "what a provider already received.",
            icon = LumaIcons.Lock,
            confirmLabel = "OK",
            dismissLabel = "Close",
            onConfirm = { explain = false },
            onDismissRequest = { explain = false },
        )
    }
}
