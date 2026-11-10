package app.luma.feature.wardrobe.generation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import app.luma.designsystem.component.LumaReferenceStatus
import app.luma.feature.wardrobe.WardrobeNavigator
import app.luma.feature.wardrobe.reference.ReferenceSheetHost

/** Whether the reference sheet is open; one per screen that generates. */
@Composable
fun rememberReferenceSheetState(): MutableState<Boolean> = rememberSaveable {
    mutableStateOf(false)
}

/**
 * Opens the reference sheet for a usable or stale reference, the picker otherwise (the chip table:
 * None and Unavailable go straight to the picker).
 */
fun openReference(gen: GenerationController, sheet: MutableState<Boolean>, nav: WardrobeNavigator) {
    val s = gen.reference.status
    if (s == LumaReferenceStatus.None || s == LumaReferenceStatus.Unavailable) nav.picker()
    else sheet.value = true
}

/**
 * The generation sheet and the reference sheet, in that order, for a full-screen Box overlay slot.
 * The picker opened from either returns to the same place with the choice intact (the include flag
 * and selected method live in [gen]).
 */
@Composable
fun GenerationOverlays(
    gen: GenerationController,
    nav: WardrobeNavigator,
    referenceSheet: MutableState<Boolean>,
) {
    GenerationSheet(
        gen,
        onReference = { openReference(gen, referenceSheet, nav) },
        onOpenSettings = nav.openSettings,
    )
    ReferenceSheetHost(
        visible = referenceSheet.value,
        ui = gen.reference,
        included = gen.include,
        onIncludedChange = gen::updateInclude,
        onDismiss = { referenceSheet.value = false },
        onOpenPicker = { slot, camera ->
            referenceSheet.value = false
            nav.picker(slot, camera)
        },
        onRemove = gen::removeReference,
        onOpenSettings = nav.openSettings,
        onChooseAnotherModel =
            if (gen.reference.status == LumaReferenceStatus.Unsupported) {
                {
                    referenceSheet.value = false
                    gen.chooseAnotherModel()
                }
            } else null,
    )
}

/** Routes a screen-owned recovery (settings, browser, edit) to navigation. */
fun handleRecovery(r: Recovery, nav: WardrobeNavigator, onEditSelection: () -> Unit = nav.back) {
    when (r) {
        is Recovery.OpenSettings -> nav.openSettings(r.key)
        is Recovery.OpenUrl -> nav.openUrl(r.url)
        Recovery.EditSelection -> onEditSelection()
        else -> Unit
    }
}
