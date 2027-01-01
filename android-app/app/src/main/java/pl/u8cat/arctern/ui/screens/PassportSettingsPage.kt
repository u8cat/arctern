package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.util.PassportSettings

/** The photo's size here, in pixels on its longer side: enough for its 70 dp at any screen density. */
private const val THUMBNAIL_PX = 512

/**
 * Settings → Flight passport: whether the data page shows the user's name and photo (off at first), the name and photo,
 * and which details show with them.
 */
@Composable
internal fun PassportSettingsPage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    fun save() = PassportSettings.save(context)
    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Name and photo", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text("Show them on the data page and in shared pictures", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Switch(checked = PassportSettings.personal, onCheckedChange = { PassportSettings.personal = it; save() })
        }
    }
    if (PassportSettings.personal) {
        val version = PassportSettings.photoVersion
        // Scaled down for the small picture here: a photo from a backup may be of any size.
        val photo by produceState<ImageBitmap?>(null, version) {
            value = withContext(Dispatchers.IO) { PassportSettings.readPhoto(context, THUMBNAIL_PX)?.asImageBitmap() }
        }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) scope.launch {
                val jpeg = withContext(Dispatchers.IO) { runCatching { preparePhoto(context, uri) }.getOrNull() }
                if (jpeg != null) {
                    withContext(Dispatchers.IO) { PassportSettings.photoFile(context).writeBytes(jpeg) }
                    PassportSettings.photoVersion++
                }
            }
        }
        PanelCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("My details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = PassportSettings.surname, onValueChange = { PassportSettings.surname = it.take(PassportSettings.MAX_NAME); save() },
                    label = { Text("Surname") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = PassportSettings.givenNames, onValueChange = { PassportSettings.givenNames = it.take(PassportSettings.MAX_NAME); save() },
                    label = { Text("Given names") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(56.dp, 70.dp).clip(RoundedCornerShape(6.dp)).background(colors.surfaceVariant), contentAlignment = Alignment.Center) {
                        photo?.let { Image(it, contentDescription = "My photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                            ?: Text("Photo", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = { picker.launch("image/*") }) { Text("Choose a photo") }
                    if (photo != null) {
                        TextButton(onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { PassportSettings.photoFile(context).delete() }
                                PassportSettings.photoVersion++
                            }
                        }) { Text("Remove") }
                    }
                }
            }
        }
        PanelCard {
            Column {
                Text("On the data page", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                PassportSettings.Detail.entries.forEach { d ->
                    val on = d in PassportSettings.shown
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Checkbox) {
                            PassportSettings.shown = if (it) PassportSettings.shown + d else PassportSettings.shown - d
                            save()
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Checkbox(checked = on, onCheckedChange = null)
                        Text(d.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
    Text(
        "Your name and photo stay on this phone and in your backups.",
        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
    )
}
