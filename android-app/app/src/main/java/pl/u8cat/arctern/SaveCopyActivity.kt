package pl.u8cat.arctern

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * "Save to device" in the share sheet: Android asks where to keep a copy of one of Arctern's exports (a folder, a cloud
 * drive) under its name, and the file is copied there. It takes a file of the exports folder by name only, and shows
 * nothing of its own but a message once saved.
 */
class SaveCopyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val file = File(File(getExternalFilesDir(null), "exports"), name)
        if (name.isEmpty() || name.contains('/') || name.startsWith(".") || !file.isFile) {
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
                val message = try {
                    withContext(Dispatchers.IO) {
                        (contentResolver.openOutputStream(uri) ?: error("the file can't be opened")).use { out -> file.inputStream().use { it.copyTo(out) } }
                    }
                    "Saved $name."
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "Couldn't save $name: ${e.message}"
                }
                Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
                finish()
            }
        }
        if (savedInstanceState == null) create.launch(name)
    }

    companion object {
        private const val EXTRA_NAME = "name"
        private const val EXTRA_MIME = "mime"

        /** Saving [file] (in the exports folder) of type [mime]. */
        fun intent(context: Context, file: File, mime: String): Intent =
            Intent(context, SaveCopyActivity::class.java).putExtra(EXTRA_NAME, file.name).putExtra(EXTRA_MIME, mime)
    }
}
