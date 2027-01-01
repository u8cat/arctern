package pl.u8cat.arctern

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * "Save to device" in the share sheet: Android asks where to keep a copy of one of Arctern's exports (a folder, a cloud
 * drive) under its name, and the file is copied there. It takes a file of the exports folder by name only, and shows
 * nothing of its own but a message once saved. The copy runs to its end even if the screen goes away meanwhile; one
 * that fails removes the file it began.
 */
class SaveCopyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val file = File(File(getExternalFilesDir(null), "exports"), name)
        if (name.isEmpty() || name.contains('/') || name.startsWith(".")) {
            finish()
            return
        }
        if (!file.isFile) {
            // Made for an earlier share and since cleared away.
            Toast.makeText(applicationContext, "Couldn't save $name: share it again.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val mime = intent.getStringExtra(EXTRA_MIME) ?: "application/octet-stream"
        val create = registerForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
            if (uri == null) {
                finish()
                return@registerForActivityResult
            }
            lifecycleScope.launch {
                withContext(NonCancellable) {
                    val message = withContext(Dispatchers.IO) {
                        try {
                            (contentResolver.openOutputStream(uri) ?: throw java.io.IOException()).use { out -> file.inputStream().use { it.copyTo(out) } }
                            // Under the name it was saved as: the picker lets it be changed.
                            "Saved ${savedName(uri) ?: name}."
                        } catch (e: Exception) {
                            runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
                            "Couldn't save $name: the place chosen may be full or unavailable."
                        }
                    }
                    Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
                    if (!isFinishing) finish()
                }
            }
        }
        if (savedInstanceState == null) create.launch(name)
    }

    /** The name [uri]'s document has where it was saved, if the place tells. */
    private fun savedName(uri: android.net.Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()

    companion object {
        private const val EXTRA_NAME = "name"
        private const val EXTRA_MIME = "mime"

        /** Saving [file] (in the exports folder) of type [mime]. */
        fun intent(context: Context, file: File, mime: String): Intent =
            Intent(context, SaveCopyActivity::class.java).putExtra(EXTRA_NAME, file.name).putExtra(EXTRA_MIME, mime)
    }
}
