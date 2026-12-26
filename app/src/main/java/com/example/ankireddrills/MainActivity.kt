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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val ANKI_PERMISSION = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
private val CARDS_URI: Uri = Uri.parse("content://com.ichi2.anki.flashcards/cards")
private const val PREFS_NAME = "anki_again_journal_prefs"
private const val KEY_SNAPSHOT_JSON = "card_snapshot_json"
private const val KEY_LOG_JSON = "again_log_json"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                AgainJournalScreen()
            }
        }
    }
}

private data class CardSnapshot(
    val lapses: Int,
    val reps: Int,
    val queue: Int,
    val mod: Long
)

private data class AgainLogEntry(
    val time: String,
    val firstLine: String,
    val reason: String
)

private data class ScanResult(
    val addedCount: Int,
    val totalCards: Int,
    val columnsInfo: String,
    val error: String? = null
)

@Composable
private fun AgainJournalScreen() {
    val context = LocalContext.current
    var logEntries by remember { mutableStateOf(loadLog(context)) }
    var status by remember {
        mutableStateOf("Готово. В журнале: ${logEntries.size}")
    }

    val exportText = remember(logEntries) {
        logEntries.joinToString("\n") { "[${it.time}] ${it.firstLine} (${it.reason})" }
    }

    fun runScan(baselineOnly: Boolean) {
        val res = scanAgainCards(context, baselineOnly = baselineOnly)
        if (res.error != null) {
            status = "Ошибка: ${res.error}"
            return
        }
        logEntries = loadLog(context)
        status = if (baselineOnly) {
            "Базовый снимок снят (${res.totalCards} карт). Колонки: ${res.columnsInfo}"
        } else {
            "Добавлено Again: ${res.addedCount} (журнал: ${logEntries.size}). Колонки: ${res.columnsInfo}"
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            runScan(baselineOnly = false)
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
        Text("Anki Again Journal", style = MaterialTheme.typography.headlineSmall)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { ensurePermissionAndRun { runScan(baselineOnly = false) } },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Text("Собрать Again", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }

            OutlinedButton(
                onClick = { ensurePermissionAndRun { runScan(baselineOnly = true) } },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Text("Снимок", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("anki_again_log", exportText))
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
                    context.startActivity(Intent.createChooser(intent, "Отправить журнал"))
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

        OutlinedButton(
            onClick = {
                clearLog(context)
                logEntries = emptyList()
                status = "Журнал очищен"
            },
            enabled = logEntries.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Очистить журнал", maxLines = 1, softWrap = false)
        }

        Text(status, style = MaterialTheme.typography.bodySmall)

        Surface(
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Text(
                text = if (exportText.isBlank()) {
                    "Нажмите «Снимок» перед сессией, затем после Again в AnkiDroid — «Собрать Again»"
                } else {
                    exportText
                },
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState())
            )
        }
    }
}

private fun scanAgainCards(context: Context, baselineOnly: Boolean): ScanResult {
    val prevSnapshot = loadSnapshotMap(context)
    val nextSnapshot = mutableMapOf<String, CardSnapshot>()
    val currentLog = loadLog(context).toMutableList()
    val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    val nowTime = timeFormatter.format(Date())

    var totalCards = 0
    var addedCount = 0
    var columnsInfo = ""

    return try {
        context.contentResolver.query(CARDS_URI, null, null, null, null)?.use { cursor ->
            val cols = cursor.columnNames?.toList().orEmpty()
            columnsInfo = if (cols.isEmpty()) "нет" else cols.take(8).joinToString(",")

            val idIdx = cursor.getColumnIndex("_id").takeIf { it >= 0 }
                ?: cursor.getColumnIndex("card_id").takeIf { it >= 0 }
                ?: -1
            val lapsesIdx = cursor.getColumnIndex("lapses").takeIf { it >= 0 } ?: -1
            val repsIdx = cursor.getColumnIndex("reps").takeIf { it >= 0 } ?: -1
            val queueIdx = cursor.getColumnIndex("queue").takeIf { it >= 0 } ?: -1
            val modIdx = cursor.getColumnIndex("mod").takeIf { it >= 0 } ?: -1

            val questionIdx = cursor.getColumnIndex("question").takeIf { it >= 0 }
            val sfldIdx = cursor.getColumnIndex("sfld").takeIf { it >= 0 }
            val textIdx = questionIdx ?: sfldIdx ?: if (cursor.columnCount > 0) 0 else -1

            var rowIndex = 0
            while (cursor.moveToNext()) {
                rowIndex++
                totalCards++

                val id = if (idIdx >= 0) {
                    runCatching { cursor.getLong(idIdx).toString() }.getOrDefault("row_$rowIndex")
                } else {
                    "row_$rowIndex"
                }

                val lapses = if (lapsesIdx >= 0) runCatching { cursor.getInt(lapsesIdx) }.getOrDefault(0) else 0
                val reps = if (repsIdx >= 0) runCatching { cursor.getInt(repsIdx) }.getOrDefault(0) else 0
                val queue = if (queueIdx >= 0) runCatching { cursor.getInt(queueIdx) }.getOrDefault(0) else 0
                val mod = if (modIdx >= 0) runCatching { cursor.getLong(modIdx) }.getOrDefault(0L) else 0L

                val snap = CardSnapshot(lapses = lapses, reps = reps, queue = queue, mod = mod)
                nextSnapshot[id] = snap

                if (!baselineOnly) {
                    val prev = prevSnapshot[id]
                    val firstLine = if (textIdx >= 0) {
                        cleanFirstLine(runCatching { cursor.getString(textIdx) }.getOrNull().orEmpty())
                    } else {
                        ""
                    }

                    if (prev != null && firstLine.isNotBlank()) {
                        val reason = when {
                            lapses > prev.lapses -> "lapses ${prev.lapses}->$lapses"
                            (queue == 1 || queue == 3) && (reps != prev.reps || mod != prev.mod) -> "relearn/learn"
                            mod != 0L && mod != prev.mod && reps > prev.reps -> "mod+reps"
                            else -> null
                        }
                        if (reason != null) {
                            currentLog.add(0, AgainLogEntry(time = nowTime, firstLine = firstLine, reason = reason))
                            addedCount++
                        }
                    }
                }
            }
        } ?: return ScanResult(0, 0, "", "Курсор AnkiDroid не вернул данных")

        saveSnapshotMap(context, nextSnapshot)
        if (!baselineOnly && addedCount > 0) {
            saveLog(context, currentLog.take(500))
        }

        ScanResult(
            addedCount = addedCount,
            totalCards = totalCards,
            columnsInfo = columnsInfo
        )
    } catch (e: Exception) {
        ScanResult(0, 0, columnsInfo, e.message ?: e.javaClass.simpleName)
    }
}

private fun loadSnapshotMap(context: Context): Map<String, CardSnapshot> {
    val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getString(KEY_SNAPSHOT_JSON, null) ?: return emptyMap()
    return try {
        val obj = JSONObject(raw)
        val map = mutableMapOf<String, CardSnapshot>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val item = obj.optJSONObject(k) ?: continue
            map[k] = CardSnapshot(
                lapses = item.optInt("lapses", 0),
                reps = item.optInt("reps", 0),
                queue = item.optInt("queue", 0),
                mod = item.optLong("mod", 0L)
            )
        }
        map
    } catch (_: Exception) {
        emptyMap()
    }
}

private fun saveSnapshotMap(context: Context, map: Map<String, CardSnapshot>) {
    val obj = JSONObject()
    for ((k, v) in map) {
        obj.put(
            k,
            JSONObject().apply {
                put("lapses", v.lapses)
                put("reps", v.reps)
                put("queue", v.queue)
                put("mod", v.mod)
            }
        )
    }
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_SNAPSHOT_JSON, obj.toString())
        .apply()
}

private fun loadLog(context: Context): List<AgainLogEntry> {
    val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getString(KEY_LOG_JSON, null) ?: return emptyList()
    return try {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(
                    AgainLogEntry(
                        time = obj.optString("time", ""),
                        firstLine = obj.optString("firstLine", ""),
                        reason = obj.optString("reason", "")
                    )
                )
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveLog(context: Context, entries: List<AgainLogEntry>) {
    val arr = JSONArray()
    for (e in entries) {
        arr.put(
            JSONObject().apply {
                put("time", e.time)
                put("firstLine", e.firstLine)
                put("reason", e.reason)
            }
        )
    }
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_LOG_JSON, arr.toString())
        .apply()
}

private fun clearLog(context: Context) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .remove(KEY_LOG_JSON)
        .apply()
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
    val fileName = "anki_again_log_$stamp.txt"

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
stionIdx = cursor.getColumnIndex("question")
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
