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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val ANKI_PERMISSION = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
private val CARDS_URI: Uri = Uri.parse("content://com.ichi2.anki.flashcards/cards")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                RedExportScreen()
            }
        }
    }
}

@Composable
private fun RedExportScreen() {
    val context = LocalContext.current
    var status by remember { mutableStateOf("Готово к выгрузке") }
    var exportText by remember { mutableStateOf("") }

    fun runExport() {
        val result = loadRedCardsLast24h(context)
        exportText = result.text
        status = result.status
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            runExport()
        } else {
            status = "Нет разрешения на базу AnkiDroid"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Anki Red 24h Export", style = MaterialTheme.typography.headlineSmall)

        Button(
            onClick = {
                val hasPerm = ContextCompat.checkSelfPermission(context, ANKI_PERMISSION) ==
                    PackageManager.PERMISSION_GRANTED
                if (hasPerm) runExport() else permissionLauncher.launch(ANKI_PERMISSION)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Собрать красные за 24 часа")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("anki_red_24h", exportText))
                    status = "Скопировано в буфер"
                },
                enabled = exportText.isNotBlank()
            ) {
                Text("Копировать")
            }

            OutlinedButton(
                onClick = {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, exportText)
                    }
                    context.startActivity(Intent.createChooser(intent, "Отправить список"))
                },
                enabled = exportText.isNotBlank()
            ) {
                Text("Поделиться")
            }

            OutlinedButton(
                onClick = {
                    status = saveTxtToDownloads(context, exportText)
                },
                enabled = exportText.isNotBlank()
            ) {
                Text("Сохранить .txt")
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
                text = if (exportText.isBlank()) "Список появится здесь" else exportText,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState())
            )
        }
    }
}

private data class ExportResult(val text: String, val status: String)

private fun loadRedCardsLast24h(context: Context): ExportResult {
    val cutoffMs = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
    val items = linkedSetOf<String>()
    var usedTimeFilter = false

    return try {
        context.contentResolver.query(CARDS_URI, null, null, null, null)?.use { cursor ->
            val colNames = cursor.columnNames.toSet()

            val flagsCol = cursor.getColumnIndex("flags")
            val flagCol = cursor.getColumnIndex("flag")
            val flagIdx = when {
                flagsCol >= 0 -> flagsCol
                flagCol >= 0 -> flagCol
                else -> -1
            }

            val timeIdx = cursor.getColumnIndex("mod")

            val questionIdx = cursor.getColumnIndex("question")
            val sfldIdx = cursor.getColumnIndex("sfld")
            val textIdx = when {
                questionIdx >= 0 -> questionIdx
                sfldIdx >= 0 -> sfldIdx
                cursor.columnCount > 0 -> 0
                else -> -1
            }

            while (cursor.moveToNext()) {
                val rawFlag = if (flagIdx >= 0) cursor.getInt(flagIdx) else 0
                val flagCode = rawFlag and 0b111
                if (flagCode != 1 && rawFlag != 1) continue

                if (timeIdx >= 0) {
                    usedTimeFilter = true
                    val rawMod = cursor.getLong(timeIdx)
                    val modMs = if (rawMod < 10_000_000_000L) rawMod * 1000L else rawMod
                    if (modMs > 0 && modMs < cutoffMs) continue
                }

                val rawText = if (textIdx >= 0) {
                    runCatching { cursor.getString(textIdx) }.getOrNull().orEmpty()
                } else {
                    ""
                }
                val firstLine = cleanFirstLine(rawText)
                if (firstLine.isNotBlank()) {
                    items.add(firstLine)
                }
            }

            if (items.isEmpty() && usedTimeFilter) {
                cursor.moveToPosition(-1)
                while (cursor.moveToNext()) {
                    val rawFlag = if (flagIdx >= 0) cursor.getInt(flagIdx) else 0
                    val flagCode = rawFlag and 0b111
                    if (flagCode != 1 && rawFlag != 1) continue
                    val rawText = if (textIdx >= 0) {
                        runCatching { cursor.getString(textIdx) }.getOrNull().orEmpty()
                    } else {
                        ""
                    }
                    val firstLine = cleanFirstLine(rawText)
                    if (firstLine.isNotBlank()) items.add(firstLine)
                }
                val listText = items.joinToString("\n") { "• $it" }
                return ExportResult(
                    text = listText,
                    status = "За 24ч по mod пусто — показано всего красных: ${items.size} (колонок: ${colNames.size})"
                )
            }
        } ?: return ExportResult("", "Курсор AnkiDroid не вернул данных")

        val listText = items.joinToString("\n") { "• $it" }
        val modeNote = if (usedTimeFilter) "фильтр по mod (24ч)" else "без фильтра времени"
        ExportResult(listText, "Найдено: ${items.size} ($modeNote)")
    } catch (e: Exception) {
        ExportResult("", "Ошибка чтения: ${e.message ?: e.javaClass.simpleName}")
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
    val fileName = "anki_red_24h_$stamp.txt"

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
