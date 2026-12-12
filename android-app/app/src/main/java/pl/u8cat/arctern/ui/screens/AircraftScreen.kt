package pl.u8cat.arctern.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.core.graphics.scale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.util.Format
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.Period
import java.time.ZoneOffset
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Longest side of a saved aircraft photo, in pixels. */
private const val PHOTO_MAX_PX = 2048

/**
 * An aircraft, by the [registration] a flight was flown under: its photo, what the user looked up about it (model,
 * type code, serial number, when it was built, Mode S, airline, operator, country), and the user's flights on it.
 */
@Composable
internal fun AircraftScreen(registration: String, onBack: () -> Unit, vm: ArcternViewModel = viewModel()) {
    BackHandler(onBack = onBack)
    val all by vm.aircraft.collectAsStateWithLifecycle()
    val flights by vm.flights.collectAsStateWithLifecycle()
    val key = Aircraft.key(registration)
    val aircraft = all.firstOrNull { it.registration == key }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Scaffold(
        topBar = {
            ScreenTopBar(
                title = key,
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (aircraft == null) {
                Text("This aircraft isn't saved yet: save the flight first.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri != null) scope.launch {
                    val jpeg = withContext(Dispatchers.IO) { runCatching { preparePhoto(context, uri) }.getOrNull() }
                    if (jpeg != null) vm.setAircraftPhoto(aircraft.id, jpeg)
                }
            }
            PhotoCard(aircraft, vm, onPick = { picker.launch("image/*") }, onRemove = { vm.setAircraftPhoto(aircraft.id, null) })
            DetailsCard(aircraft) { vm.updateAircraft(it) }
            val mine = flights.filter { it.aircraftId == aircraft.id }.sortedBy { it.flightDate }
            PanelCard {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Your flights on it", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (mine.isEmpty()) Text("None yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    mine.forEach { f ->
                        val route = "${Format.code(f.departureIata, f.departureIcao)} → ${Format.code(f.arrivalIata, f.arrivalIcao)}"
                        Text(listOf(Format.date(f.flightDate), f.flightNumber, route).filter { it.isNotBlank() }.joinToString(" · "))
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoCard(a: Aircraft, vm: ArcternViewModel, onPick: () -> Unit, onRemove: () -> Unit) {
    val image by produceState<ImageBitmap?>(null, a.photo) {
        value = if (a.photo.isEmpty()) null
        else withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(vm.photoFile(a.photo).path)?.asImageBitmap() }.getOrNull() }
    }
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            image?.let {
                Image(
                    it, contentDescription = "Photo of ${a.registration}", contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(10.dp)),
                )
                if (a.photoCredit.isNotBlank()) {
                    Text("© " + a.photoCredit.removePrefix("©").trim(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row {
                TextButton(onClick = onPick) { Text(if (a.photo.isEmpty()) "Add a photo" else "Replace the photo") }
                if (a.photo.isNotEmpty()) TextButton(onClick = onRemove) { Text("Remove") }
            }
        }
    }
}

@Composable
private fun DetailsCard(a: Aircraft, onSave: (Aircraft) -> Unit) {
    var model by remember(a.id) { mutableStateOf(a.model) }
    var typeCode by remember(a.id) { mutableStateOf(a.typeCode) }
    var serial by remember(a.id) { mutableStateOf(a.serialNumber) }
    var built by remember(a.id) { mutableStateOf(a.built) }
    var modeS by remember(a.id) { mutableStateOf(a.modeS) }
    var airline by remember(a.id) { mutableStateOf(a.airline) }
    var airlineCode by remember(a.id) { mutableStateOf(a.airlineCode) }
    var operator by remember(a.id) { mutableStateOf(a.operator) }
    var operatorCode by remember(a.id) { mutableStateOf(a.operatorCode) }
    var country by remember(a.id) { mutableStateOf(a.country) }
    var credit by remember(a.id) { mutableStateOf(a.photoCredit) }
    val builtOk = built.isBlank() || Aircraft.parseBuilt(built) != null
    val edited = a.copy(
        model = model.trim(), typeCode = typeCode.trim().uppercase(), serialNumber = serial.trim(),
        built = if (built.isBlank()) "" else Aircraft.parseBuilt(built) ?: a.built, modeS = modeS.trim().uppercase(),
        airline = airline.trim(), airlineCode = airlineCode.trim().uppercase(), operator = operator.trim(),
        operatorCode = operatorCode.trim().uppercase(), country = country.trim(), photoCredit = credit.trim(),
    )
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("About it", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Field("Model", model, { model = it }, "As named in full: Airbus A320-214", Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Type code", typeCode, { typeCode = it }, "ICAO: A320", Modifier.weight(1f))
                Field("Serial number (MSN)", serial, { serial = it }, null, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = built, onValueChange = { built = it }, label = { Text("Built") }, singleLine = true,
                    isError = !builtOk, modifier = Modifier.weight(1f),
                    supportingText = { Text(if (!builtOk) "2007, 2007-11 or 2007-11-15" else Aircraft.parseBuilt(built)?.let(::age) ?: "2007-11") },
                )
                Field("Mode S", modeS, { modeS = it }, "Hex: A1B2C3", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Airline", airline, { airline = it }, null, Modifier.weight(2f))
                Field("Code", airlineCode, { airlineCode = it }, null, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Operator", operator, { operator = it }, "When not the airline", Modifier.weight(2f))
                Field("Code", operatorCode, { operatorCode = it }, null, Modifier.weight(1f))
            }
            Field("Country of registration", country, { country = it }, null, Modifier.fillMaxWidth())
            Field("Photo credit", credit, { credit = it }, "Who took the photo", Modifier.fillMaxWidth())
            Button(onClick = { onSave(edited) }, enabled = builtOk && edited != a, modifier = Modifier.fillMaxWidth()) { Text("Save") }
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, hint: String?, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = modifier,
        supportingText = hint?.let { { Text(it) } },
    )
}

/** How old an aircraft built on [built] ("2007", "2007-11", "2007-11-15") is today: "19 years old". */
internal fun age(built: String, today: LocalDate = LocalDate.now(ZoneOffset.UTC)): String? {
    val parts = built.split('-').mapNotNull { it.toIntOrNull() }
    val date = runCatching { LocalDate.of(parts[0], parts.getOrElse(1) { 7 }, parts.getOrElse(2) { 1 }) }.getOrNull() ?: return null
    if (date.isAfter(today)) return null
    val years = Period.between(date, today).years
    return if (years == 0) "Under a year old" else "$years year${if (years == 1) "" else "s"} old"
}

/** A picked image, turned upright, at most [PHOTO_MAX_PX] on its longer side, as JPEG; null if it can't be read. */
private fun preparePhoto(context: Context, uri: Uri): ByteArray? {
    val bitmap: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
        // ImageDecoder applies the camera's EXIF orientation.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val scale = min(1.0, PHOTO_MAX_PX.toDouble() / max(w, h))
            if (scale < 1) decoder.setTargetSize((w * scale).roundToInt(), (h * scale).roundToInt())
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PHOTO_MAX_PX) sample *= 2
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val scale = min(1.0, PHOTO_MAX_PX.toDouble() / max(decoded.width, decoded.height))
        if (scale < 1) decoded.scale((decoded.width * scale).roundToInt(), (decoded.height * scale).roundToInt()) else decoded
    }
    return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}
