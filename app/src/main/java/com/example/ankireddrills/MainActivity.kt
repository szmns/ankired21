package com.example.ankireddrills

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val ANKI_PERMISSION = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
private val CARDS_URI: Uri = Uri.parse("content://com.ichi2.anki.flashcards/cards")
private const val PREFS_NAME = "anki_red_snapshot_prefs"
private const val KEY_SNAPSHOT = "red_snapshot_keys"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                RedDiffExportScreen()
            }
        }
    }
}

private data class RedCardEntry(
    val key: String,
    val firstLine: String
)

private data class LoadResult(
    val entries: List<RedCardEntry>,
    val status: String
)

@Composable
private fun RedDiffExportScreen() {
    val context = LocalContext.current
    var onlyNew by remember { mutableStateOf(true) }
    var status by remember {
        val snapCount = loadSnapshot(context).size
        mutableStateOf("Готово. В снимке: $snapCount")
    }
    var allEntries by remember { mutableStateOf<List<RedCardEntry>>(emptyList()) }
    var exportText by remember { mutableStateOf("") }

    fun rebuildText(entries: List<RedCardEntry>, filterNew: Boolean) {
        val snapshot = loadSnapshot(context)
        val filtered = if (filterNew) {
            entries.filter { it.key !in snapshot }
        } else {
            entries
        }
        exportText = filtered.joinToString("\n") { "• ${it.firstLine}" }
        val modeLabel = if (filterNew) "новых" else "всех красных"
        status = "Показано $modeLabel: ${filtered.size} (всего flag=1: ${entries.size}, в снимке: ${snapshot.size})"
    }

    fun refreshCards() {
        val loaded = loadAllRedCards(context)
        if (loaded.entries.isEmpty() && loaded.status.startsWith("Ошибка")) {
            allEntries = emptyList()
            exportText = ""
            status = loaded.status
            return
        }
        allEntries = loaded.entries
        rebuildText(allEntries, onlyNew)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            refreshCards()
        } else {
            status = "Нет разрешения на базу AnkiDroid"
        }
    }

    fun ensurePermissionAndRun(action: () -> Unit) {
        val hasPerm = ContextCompat.checkSelfPermission(context, ANKI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
        if (hasPerm) action() else permissionLauncher.launch(ANKI_PERMISSION)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Anki Red Diff Export", style = MaterialTheme.typography.headlineSmall)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = onlyNew,
                onClick = {
                    onlyNew = true
                    if (allEntries.isNotEmpty()) rebuildText(allEntries, true)
                },
                label = { Text("Только новые", maxLines = 1, softWrap = false) }
            )
            FilterChip(
                selected = !onlyNew,
                onClick = {
                    onlyNew = false
                    if (allEntries.isNotEmpty()) rebuildText(allEntries, false)
                },
                label = { Text("Все красные", maxLines = 1, softWrap = false) }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { ensurePermissionAndRun { refreshCards() } },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Text("Собрать", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }

            OutlinedButton(
                onClick = {
                    ensurePermissionAndRun {
                        val loaded = loadAllRedCards(context)
                        if (loaded.entries.isNotEmpty() || !loaded.status.startsWith("Ошибка")) {
                            allEntries = loaded.entries
                            saveSnapshot(context, loaded.entries.map { it.key }.toSet())
                            rebuildText(allEntries, onlyNew)
                            status = "Снимок обновлён (${loaded.entries.size} карточек)"
                        } else {
                            status = loaded.status
                        }
                    }
                },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Text("Зафиксировать", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("anki_red_diff", exportText))
                    status = "Скопировано в буфер"
                },
                enabled = exportText.isNotBlank(),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
            ) {
                Text("Копировать", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }

            OutlinedButton(
                onClick = {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, exportText)
                    }
                    context.startActivity(Intent.createChooser(intent, "Отправить список"))
                },
                enabled = exportText.isNotBlank(),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
            ) {
                Text("Поделиться", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }

            OutlinedButton(
                onClick = {
                    status = saveTxtToDownloads(context, exportText)
                },
                enabled = exportText.isNotBlank(),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
            ) {
                Text(".txt", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }

        Text(status, style = MaterialTheme.typography.bodyMedium)

        Surface(
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Text(
                text = if (exportText.isBlank()) "Новых красных карточек нет (или нажмите «Зафиксировать»)" else exportText,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState())
            )
        }
    }
}

private fun loadSnapshot(context: Context): Set<String> {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return prefs.getStringSet(KEY_SNAPSHOT, emptySet())?.toSet() ?: emptySet()
}

private fun saveSnapshot(context: Context, keys: Set<String>) {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    prefs.edit().putStringSet(KEY_SNAPSHOT, keys).apply()
}

private fun loadAllRedCards(context: Context): LoadResult {
    val byKey = linkedMapOf<String, RedCardEntry>()

    return try {
        context.contentResolver.query(CARDS_URI, null, null, null, null)?.use { cursor ->
            val flagsCol = cursor.getColumnIndex("flags")
            val flagCol = cursor.getColumnIndex("flag")
            val flagIdx = when {
                flagsCol >= 0 -> flagsCol
                flagCol >= 0 -> flagCol
                else -> -1
            }

            val idCol = cursor.getColumnIndex("_id")
            val cardIdCol = cursor.getColumnIndex("card_id")
            val idIdx = when {
                idCol >= 0 -> idCol
                cardIdCol >= 0 -> cardIdCol
                else -> -1
            }

            val questionIdx = cursor.getColumnIndex("question")
            val sfldIdx = cursor.getColumnIndex("sfld")
            val textIdx = when {
                questionIdx >= 0 -> questionIdx
                sfldIdx >= 0 -> sfldIdx
                cursor.columnCount > 0 -> 0
                else -> -1
            }

            var rowIndex = 0
            while (cursor.moveToNext()) {
                rowIndex++
                val rawFlag = if (flagIdx >= 0) cursor.getInt(flagIdx) else 0
                val flagCode = rawFlag and 0b111
                if (flagCode != 1 && rawFlag != 1) continue

                val rawText = if (textIdx >= 0) {
                    runCatching { cursor.getString(textIdx) }.getOrNull().orEmpty()
                } else {
                    ""
                }
                val firstLine = cleanFirstLine(rawText)
                if (firstLine.isBlank()) continue

                val idPart = if (idIdx >= 0) {
                    runCatching { cursor.getLong(idIdx).toString() }.getOrDefault("")
                } else {
                    ""
                }
                val key = if (idPart.isNotBlank()) "id:$idPart" else "line:$firstLine#$rowIndex"
                byKey.putIfAbsent(key, RedCardEntry(key = key, firstLine = firstLine))
            }
        } ?: return LoadResult(emptyList(), "Курсор AnkiDroid не вернул данных")

        LoadResult(byKey.values.toList(), "Загружено красных карточек: ${byKey.size}")
    } catch (e: Exception) {
        LoadResult(emptyList(), "Ошибка чтения: ${e.message ?: e.javaClass.simpleName}")
    }
}

private fun cleanFirstLine(raw: String): String {
    val noTags = raw
        .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("<[^>]*>"), " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
    return noTags
        .lineSequence()
        .map { it.replace(Regex("\\s+"), " ").trim() }
        .firstOrNull { it.isNotBlank() }
        .orEmpty()
}

private fun saveTxtToDownloads(context: Context, content: String): String {
    val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
    val fileName = "anki_red_new_$stamp.txt"

    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return "Не удалось создать файл в Загрузках"
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
            }
            "Сохранено в Загрузки/$fileName"
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val file = File(dir, fileName)
            file.writeText(content, Charsets.UTF_8)
            "Сохранено в ${file.absolutePath}"
        }
    } catch (e: Exception) {
        "Ошибка сохранения: ${e.message ?: e.javaClass.simpleName}"
    }
}
