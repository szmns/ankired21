package com.example.ankireddrills

import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ichi2.anki.FlashCardsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class DrillItem(
    val word: String,
    val task: String,
    val answer: String
)

class MainActivity : ComponentActivity() {
    private val ankiPermission = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
    private var onPermissionResult: ((Boolean) -> Unit)? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> onPermissionResult?.invoke(granted) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                var apiKey by remember { mutableStateOf("") }
                var status by remember { mutableStateOf("Готово к запуску") }
                var drills by remember { mutableStateOf<List<DrillItem>>(emptyList()) }
                var showAnswers by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()

                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Anki Red Drills", style = MaterialTheme.typography.headlineSmall)
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("Gemini API Key") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Button(
                            onClick = {
                                ensureAnkiPermission { granted ->
                                    if (!granted) {
                                        status = "Нет доступа к AnkiDroid API"
                                        return@ensureAnkiPermission
                                    }
                                    scope.launch {
                                        status = "Читаю карточки..."
                                        val words = withContext(Dispatchers.IO) { readRedWords() }
                                        if (words.isEmpty()) {
                                            status = "Карточки с флагом 1 не найдены (или проверьте API AnkiDroid)"
                                            return@launch
                                        }
                                        if (apiKey.isBlank()) {
                                            status = "Найдено слов: ${words.size}. Вставьте Gemini API Key для генерации"
                                            drills = words.map { DrillItem(it, "Переведите и составьте фразу: $it", it) }
                                            return@launch
                                        }
                                        status = "Генерирую упражнения (${words.size} слов)..."
                                        drills = withContext(Dispatchers.IO) {
                                            generateDrills(apiKey.trim(), words)
                                        }
                                        status = "Готово: ${drills.size} упражнений"
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Собрать из красных карточек")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showAnswers = !showAnswers }) {
                                Text(if (showAnswers) "Скрыть ответы" else "Показать ответы")
                            }
                        }
                        Text(status, style = MaterialTheme.typography.bodyMedium)

                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(drills) { item ->
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(item.word, style = MaterialTheme.typography.titleMedium)
                                        Spacer(Modifier.height(4.dp))
                                        Text(item.task)
                                        if (showAnswers) {
                                            Spacer(Modifier.height(4.dp))
                                            Text("Ответ: ${item.answer}", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun ensureAnkiPermission(cb: (Boolean) -> Unit) {
        if (ContextCompat.checkSelfPermission(this, ankiPermission) == PackageManager.PERMISSION_GRANTED) {
            cb(true)
        } else {
            onPermissionResult = cb
            permissionLauncher.launch(ankiPermission)
        }
    }

    private fun readRedWords(): List<String> {
        val result = mutableListOf<String>()
        val noteIds = mutableSetOf<Long>()
        val cardUri = Uri.parse("content://com.ichi2.anki.flashcards/cards")
        contentResolver.query(cardUri, null, null, null, null)?.use { c ->
            val noteCol = c.getColumnIndex("note_id")
            val flagCol = c.getColumnIndex("flags")
            while (c.moveToNext()) {
                val flags = if (flagCol >= 0) c.getInt(flagCol) else 0
                val flagColor = flags and 0b111
                if (flagColor == 1 && noteCol >= 0) {
                    noteIds.add(c.getLong(noteCol))
                }
            }
        }
        val noteUri = FlashCardsContract.Note.CONTENT_URI
        for (nid in noteIds.take(15)) {
            val uri = Uri.withAppendedPath(noteUri, nid.toString())
            contentResolver.query(uri, null, null, null, null)?.use { n ->
                if (n.moveToFirst()) {
                    val fldsIdx = n.getColumnIndex(FlashCardsContract.Note.FLDS)
                    if (fldsIdx >= 0) {
                        val firstField = n.getString(fldsIdx).split("\u001f").firstOrNull().orEmpty()
                        val clean = firstField.replace(Regex("<[^>]*>"), "").trim()
                        if (clean.isNotEmpty()) result.add(clean)
                    }
                }
            }
        }
        return result
    }

    private fun generateDrills(apiKey: String, words: List<String>): List<DrillItem> {
        val prompt = """
            Создай короткие упражнения для слов: ${words.joinToString(", ")}.
            Верни ТОЛЬКО JSON-массив вида [{"word":"...","task":"...","answer":"..."}].
        """.trimIndent()
        val bodyJson = JSONObject().put(
            "contents",
            JSONArray().put(
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
            )
        )
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()
        OkHttpClient().newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val text = JSONObject(raw)
                .optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)
                ?.optString("text").orEmpty()
                .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val arr = JSONArray(text)
            return (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                DrillItem(
                    word = obj.optString("word"),
                    task = obj.optString("task"),
                    answer = obj.optString("answer")
                )
            }
        }
    }
}
