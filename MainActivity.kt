package com.example.imgpdfzip

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.canhub.cropper.CropImageContract
import com.canhub.cropper.CropImageContractOptions
import com.canhub.cropper.CropImageOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { App() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    var tab by remember { mutableIntStateOf(0) }
    Scaffold(topBar = { TopAppBar(title = { Text("صور ← PDF ← ZIP") }) }) { pad ->
        Column(Modifier.padding(pad)) {
            TabRow(selectedTabIndex = tab) {
                Tab(tab == 0, { tab = 0 }) { Text("صور إلى PDF", Modifier.padding(14.dp)) }
                Tab(tab == 1, { tab = 1 }) { Text("ضغط ZIP", Modifier.padding(14.dp)) }
            }
            if (tab == 0) PdfScreen() else ZipScreen()
        }
    }
}

fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()

fun share(ctx: Context, uri: Uri, mime: String) {
    val i = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(i, "مشاركة"))
}

fun open(ctx: Context, uri: Uri, mime: String) {
    val i = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try { ctx.startActivity(i) } catch (e: Exception) { toast(ctx, "لا يوجد تطبيق لفتح الملف") }
}

@Composable
fun NameDialog(title: String, initial: String, onOk: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("اسم الملف") }) },
        confirmButton = { TextButton({ onOk(text) }) { Text("حفظ") } },
        dismissButton = { TextButton(onCancel) { Text("إلغاء") } }
    )
}

@Composable
fun PdfScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = remember { mutableStateListOf<Item>() }
    var cropId by remember { mutableStateOf<Long?>(null) }
    var deleteId by remember { mutableStateOf<Long?>(null) }
    var showName by remember { mutableStateOf(false) }
    var maxDim by remember { mutableIntStateOf(1600) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Uri?>(null) }
    var resultSize by remember { mutableLongStateOf(0L) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(100)) { uris ->
        uris.forEach { items.add(Item(System.nanoTime(), it, 0)) }
    }
    val cropper = rememberLauncherForActivityResult(CropImageContract()) { r ->
        if (r.isSuccessful) {
            val i = items.indexOfFirst { it.id == cropId }
            val u = r.uriContent
            if (i >= 0 && u != null) items[i] = items[i].copy(uri = u)
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("➕ إضافة صور") }
            Button({ showName = true }, enabled = items.isNotEmpty() && !busy) { Text("📄 إنشاء PDF") }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("الجودة:")
            listOf("منخفضة" to 1000, "متوسطة" to 1600, "عالية" to 2400).forEach { (l, v) ->
                FilterChip(maxDim == v, { maxDim = v }, label = { Text(l) })
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
        result?.let { uri ->
            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("✅ تم الحفظ في Download/ImagesPDF (${Util.fmt(resultSize)})")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton({ open(ctx, uri, "application/pdf") }) { Text("فتح") }
                        TextButton({ share(ctx, uri, "application/pdf") }) { Text("مشاركة") }
                    }
                }
            }
        }
        if (items.isEmpty()) Text("لا توجد صور. اضغط «إضافة صور».", Modifier.padding(top = 24.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { item ->
                val idx = items.indexOf(item)
                val bmp by produceState<Bitmap?>(null, item.uri, item.rotation) {
                    value = withContext(Dispatchers.IO) { Util.load(ctx, item.uri, item.rotation, 300) }
                }
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(84.dp)) {
                            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                        }
                        Column(Modifier.padding(start = 8.dp)) {
                            Text("صفحة ${idx + 1}")
                            Row {
                                TextButton({ if (idx > 0) { val x = items.removeAt(idx); items.add(idx - 1, x) } },
                                    contentPadding = PaddingValues(6.dp)) { Text("▲") }
                                TextButton({ if (idx < items.lastIndex) { val x = items.removeAt(idx); items.add(idx + 1, x) } },
                                    contentPadding = PaddingValues(6.dp)) { Text("▼") }
                                TextButton({ items[idx] = item.copy(rotation = (item.rotation + 90) % 360) },
                                    contentPadding = PaddingValues(6.dp)) { Text("⟳ ${item.rotation}°") }
                            }
                            Row {
                                TextButton({
                                    cropId = item.id
                                    cropper.launch(CropImageContractOptions(item.uri, CropImageOptions()))
                                }, contentPadding = PaddingValues(6.dp)) { Text("✂ قص") }
                                TextButton({ deleteId = item.id }, contentPadding = PaddingValues(6.dp)) { Text("🗑 حذف") }
                            }
                        }
                    }
                }
            }
        }
    }

    deleteId?.let { id ->
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("حذف الصورة؟") },
            text = { Text("ستُزال الصورة من قائمة العمل فقط، ولن تُحذف من هاتفك.") },
            confirmButton = { TextButton({ items.removeAll { it.id == id }; deleteId = null }) { Text("حذف") } },
            dismissButton = { TextButton({ deleteId = null }) { Text("إلغاء") } }
        )
    }
    if (showName) NameDialog("اسم ملف PDF", "images", onOk = { name ->
        showName = false; busy = true; result = null
        scope.launch {
            try {
                val uri = withContext(Dispatchers.IO) { Util.createPdf(ctx, items.toList(), name, maxDim) }
                resultSize = withContext(Dispatchers.IO) { Util.sizeOf(ctx, uri) }
                result = uri
            } catch (e: Exception) { toast(ctx, "خطأ: ${e.message}") }
            busy = false
        }
    }, onCancel = { showName = false })
}

@Composable
fun ZipScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val srcs = remember { mutableStateListOf<ZipSrc>() }
    var showName by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Uri?>(null) }
    var resultSize by remember { mutableLongStateOf(0L) }
    var beforeSize by remember { mutableLongStateOf(0L) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch {
            val r = withContext(Dispatchers.IO) { uris.mapNotNull { Util.scanFile(ctx, it) } }
            srcs.addAll(r)
        }
    }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val r = withContext(Dispatchers.IO) { Util.scanTree(ctx, uri) }
            if (r != null) srcs.add(r)
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ filePicker.launch(arrayOf("*/*")) }) { Text("➕ ملفات") }
            Button({ treePicker.launch(null) }) { Text("📁 مجلد") }
        }
        Spacer(Modifier.height(8.dp))
        Button({ showName = true }, enabled = srcs.isNotEmpty() && !busy) { Text("🗜 إنشاء ZIP") }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
        result?.let { uri ->
            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("✅ تم الحفظ في Download/ImagesPDF")
                    Text("قبل: ${Util.fmt(beforeSize)}  ←  بعد: ${Util.fmt(resultSize)}")
                    TextButton({ share(ctx, uri, "application/zip") }) { Text("مشاركة") }
                }
            }
        }
        if (srcs.isEmpty()) Text("اختر ملفات أو مجلدات لضغطها.", Modifier.padding(top = 24.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(srcs) { s ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name)
                            Text("${s.files.size} ملف • ${Util.fmt(s.size)}", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton({ srcs.remove(s) }) { Text("✖") }
                    }
                }
            }
        }
    }

    if (showName) NameDialog("اسم ملف ZIP", "archive", onOk = { name ->
        showName = false; busy = true; result = null
        scope.launch {
            try {
                beforeSize = srcs.sumOf { it.size }
                val uri = withContext(Dispatchers.IO) { Util.createZip(ctx, srcs.toList(), name) }
                resultSize = withContext(Dispatchers.IO) { Util.sizeOf(ctx, uri) }
                result = uri
            } catch (e: Exception) { toast(ctx, "خطأ: ${e.message}") }
            busy = false
        }
    }, onCancel = { showName = false })
}
