package pl.shotfinder.app.ui

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun photos(context: Context): List<Uri> = buildList {
    val table = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    context.contentResolver.query(table, arrayOf(MediaStore.MediaColumns._ID),
        MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?", arrayOf("Pictures/RetroShot%"),
        MediaStore.MediaColumns.DATE_ADDED + " DESC"
    )?.use { while (it.moveToNext()) add(ContentUris.withAppendedId(table, it.getLong(0))) }
}

@Composable
private fun Photo(uri: Uri, full: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, uri, full) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (!full) context.contentResolver.loadThumbnail(uri, Size(320, 320), null)
                else ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                    val long = maxOf(info.size.width, info.size.height)
                    if (long > 2048) decoder.setTargetSize(info.size.width * 2048 / long, info.size.height * 2048 / long)
                }
            }.getOrNull()?.asImageBitmap()
        }
    }
    Box(modifier.background(Color(0xFF15151A))) {
        image?.let { Image(it, "Photo", Modifier.fillMaxSize(), contentScale = if (full) ContentScale.Fit else ContentScale.Crop) }
    }
}

@Composable
fun Gallery(onDeleted: (Uri) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var list by remember { mutableStateOf(photos(context)) }
    var open by remember { mutableStateOf<Uri?>(null) }
    var sure by remember { mutableStateOf(false) }
    BackHandler { if (open != null) open = null else onClose() }
    Column(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {}.systemBarsPadding()) {
        val shown = open
        Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Chip("‹ Back", false) { if (shown != null) open = null else onClose() }
            if (shown == null) Text("${list.size} photos", color = Color.Gray)
            else {
                Chip("Share", false) {
                    val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, shown)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = android.content.ClipData.newRawUri("", shown)
                    context.startActivity(Intent.createChooser(send, "Share photo"))
                }
                Chip(if (sure) "Tap again to delete" else "Delete", sure) {
                    if (!sure) sure = true else {
                        if (runCatching { context.contentResolver.delete(shown, null, null) }.getOrDefault(0) > 0) {
                            onDeleted(shown)
                            list = list - shown
                            open = null
                        } else Toast.makeText(context, "Could not delete", Toast.LENGTH_SHORT).show()
                        sure = false
                    }
                }
            }
        }
        if (shown != null) Photo(shown, true, Modifier.fillMaxSize())
        else LazyVerticalGrid(GridCells.Fixed(3), horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(list) { uri -> Photo(uri, false, Modifier.aspectRatio(1f).clickable { open = uri; sure = false }) }
        }
    }
}
