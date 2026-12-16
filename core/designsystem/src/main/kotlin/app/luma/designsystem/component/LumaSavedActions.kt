package app.luma.designsystem.component

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/** Only for newly published MediaStore copies. Never pass the editor input or a private source. */
@Composable
fun LumaSavedActions(uri: Uri, mime: String, viewLabel: String, onView: (() -> Unit)?) {
    val context = LocalContext.current
    var failed by remember(uri) { mutableStateOf(false) }
    val share = {
        failed = false
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("Saved copy", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(Intent.createChooser(send, null))
        } catch (_: ActivityNotFoundException) {
            failed = true
        } catch (_: SecurityException) {
            failed = true
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 288.dp * LocalDensity.current.fontScale
            if (wide && onView != null && uri.scheme == "content") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LumaButton(viewLabel, onView, Modifier.weight(1f))
                    LumaButton("Share", share, Modifier.weight(1f), LumaButtonStyle.Secondary,
                        leadingIcon = LumaIcons.Share)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onView != null) LumaButton(viewLabel, onView, Modifier.fillMaxWidth())
                    if (uri.scheme == "content") {
                        LumaButton("Share", share, Modifier.fillMaxWidth(), LumaButtonStyle.Secondary,
                            leadingIcon = LumaIcons.Share)
                    }
                }
            }
        }
        if (failed) {
            LumaText("Couldn’t open sharing. Your copy is saved.", color = LumaTheme.colors.error)
        }
    }
}
