package com.slora.ai

import android.app.Activity
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import android.graphics.BitmapFactory
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private var spoken by mutableStateOf("")
    private var liveStart by mutableStateOf(false)
    private var wakeEnabled by mutableStateOf(false)
    private var wakeStatus by mutableStateOf("")
    private lateinit var wake: WakeListener
    private var preview by mutableStateOf(false)
    private fun stopWake() { if (::wake.isInitialized) wake.stop(); wakeEnabled = false }
    private fun beginWake() { if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { wakeEnabled = true; wake.start() } else micWake.launch(Manifest.permission.RECORD_AUDIO) }
    private val micWake = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if(it) beginWake() else wakeStatus = "Microphone permission denied" }
    private val mic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { liveStart = it }
    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: ""
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wake = WakeListener(this, { wakeEnabled = false; liveStart = true }, { wakeStatus = it })
        setContent { SloraScreen(spoken, { spoken = "" }, liveStart, { liveStart = false }, { stopWake(); if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) liveStart = true else mic.launch(Manifest.permission.RECORD_AUDIO) }, wakeEnabled, wakeStatus, { if(wakeEnabled) stopWake() else beginWake() }, {
            try { speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")) } catch (_: Exception) {}
        }) }
    }
    override fun onStop() { stopWake(); liveStart = false; super.onStop() }
    override fun onDestroy() { super.onDestroy() }
}

@Composable
fun SloraScreen(spoken: String, consumed: () -> Unit, liveStart: Boolean, stopLive: () -> Unit, startLive: () -> Unit, wakeEnabled: Boolean, wakeStatus: String, toggleWake: () -> Unit, listen: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("slora", 0) }
    val vault = remember { KeyVault(prefs) }
    var chatId by remember { mutableStateOf(prefs.getString("activeChat", "1") ?: "1") }
    var chatIds by remember { mutableStateOf(prefs.getString("chatIds", "1")!!.split(",")) }
    var avatar by remember { mutableStateOf(prefs.getString("avatar", "") ?: "") }
    var voice by remember { mutableStateOf(prefs.getString("voice", "Default") ?: "Default") }
    var attachment by remember { mutableStateOf<Attachment?>(null) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { readAttachment(context, uri) }.onSuccess { attachment = it }.onFailure { error -> android.util.Log.e("SLORA", "Attachment error", error) }
    }
    val avatarPicker = androidx.activity.compose.rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { readAttachment(context, uri) }.onSuccess { if (it.mime.startsWith("image/")) { avatar = it.data; prefs.edit().putString("avatar", avatar).apply() } }
    }
    var key by remember { mutableStateOf(runCatching { vault.read() }.getOrDefault("")) }
    var name by remember { mutableStateOf(prefs.getString("name", "SLORA") ?: "SLORA") }
    var personality by remember { mutableStateOf(prefs.getString("personality", "Friendly, helpful assistant") ?: "Friendly, helpful assistant") }
    var dark by remember { mutableStateOf(prefs.getBoolean("dark", true)) }
    var settings by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var messages by remember { mutableStateOf(loadMessages(prefs.getString("history_$chatId", "[]") ?: "[]")) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    var selectedVoice by remember { mutableStateOf(prefs.getString("ttsVoice", "") ?: "") }
    val tts = remember { TextToSpeech(context) { ttsReady = it == TextToSpeech.SUCCESS } }
    var liveStatus by remember { mutableStateOf("") }
    val geminiVoices = listOf("Aoede", "Kore", "Leda", "Zephyr", "Puck", "Charon", "Fenrir", "Orus", "Enceladus", "Iapetus")
    var geminiVoice by remember { mutableStateOf(prefs.getString("geminiVoice", "Kore") ?: "Kore") }
    var previewVoice by remember { mutableStateOf("") }
    var pendingAction by remember { mutableStateOf<Pair<String,String>?>(null) }
    var actionReply by remember { mutableStateOf<((String)->Unit)?>(null) }
    if(pendingAction != null) { val pending = pendingAction!!; AlertDialog(onDismissRequest = { actionReply?.invoke("Denied"); pendingAction=null }, title={ Text("Allow phone action?") }, text={ Text(pending.first + " " + pending.second) }, confirmButton={ TextButton(onClick={ val result = when(pending.first) { "open_app" -> PhoneControl.openApp(pending.second); "call" -> PhoneControl.dial(pending.second); "sms" -> PhoneControl.draftSms(pending.second); else -> PhoneControl.execute(pending.first, pending.second) }; actionReply?.invoke(result); pendingAction=null }) { Text("Allow once") } }, dismissButton={ TextButton(onClick={ actionReply?.invoke("Denied"); pendingAction=null }) { Text("Deny") } }) }
    if (liveStart) {
        LaunchedEffect(key, personality) {
            if (key.isBlank()) { liveStatus = "Add your Gemini API key"; return@LaunchedEffect }
            val session = LiveSession(key, personality, geminiVoice, false, { a, app, reply -> (context as Activity).runOnUiThread { if(pendingAction != null) reply("Another action is pending") else { pendingAction = a to app; actionReply = reply } } }) { status -> (context as Activity).runOnUiThread { liveStatus = status } }
            PhoneControl.reset(); session.start()
            try { awaitCancellation() } finally { session.close() }
        }
        AlertDialog(onDismissRequest = stopLive, title = { Text("SLORA Live") }, text = { Text(liveStatus.ifBlank { "Connecting…" }) }, confirmButton = { TextButton(onClick = stopLive) { Text("End session") } })
    }
    if(previewVoice.isNotBlank()) { LaunchedEffect(previewVoice, key) { val session = LiveSession(key, "Say: Hello, I am SLORA.", previewVoice, true, { _,_,reply -> reply("Not allowed in preview") }) { st -> (context as Activity).runOnUiThread { liveStatus=st } }; session.start(); try { awaitCancellation() } finally { session.close() } }; AlertDialog(onDismissRequest={ previewVoice="" }, title={ Text("Gemini voice preview") }, text={ Text(liveStatus) }, confirmButton={ TextButton(onClick={previewVoice=""}) { Text("Stop") } }) }
    DisposableEffect(Unit) { onDispose { tts.stop(); tts.shutdown() } }
    LaunchedEffect(spoken) { if (spoken.isNotBlank()) { input = spoken; consumed() } }
    LaunchedEffect(messages) { prefs.edit().putString("history_$chatId", JSONArray().apply { messages.forEach { put(JSONObject().put("role", it.role).put("text", it.text)) } }.toString()).apply() }
    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Row {
                        if (avatar.isNotBlank()) runCatching { BitmapFactory.decodeByteArray(Base64.decode(avatar, Base64.DEFAULT), 0, Base64.decode(avatar, Base64.DEFAULT).size) }.getOrNull()?.let { Image(it.asImageBitmap(), null, Modifier.size(40.dp), contentScale = ContentScale.Crop) }
                        Text(name, style = MaterialTheme.typography.headlineMedium)
                    }
                    TextButton(onClick = { settings = !settings }) { Text(if (settings) "Chat" else "Settings") }
                }
                if (settings) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Gemini API key")
                    OutlinedTextField(key, { key = it }, modifier = Modifier.fillMaxWidth(), visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), singleLine = true)
                    OutlinedTextField(name, { name = it }, label = { Text("Assistant name") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(personality, { personality = it }, label = { Text("Personality") }, modifier = Modifier.fillMaxWidth())
                    Row { Checkbox(dark, { dark = it }); Text("Dark theme") }
                    Button(onClick = { runCatching { vault.save(key) }.onFailure { error = it.message ?: "Key storage failed" }; prefs.edit().putString("name", name).putString("personality", personality).putBoolean("dark", dark).apply() }) { Text("Save settings") }
                    TextButton(onClick = { key = ""; vault.save("") }) { Text("Remove API key") }
                    TextButton(onClick = { avatarPicker.launch(arrayOf("image/*")) }) { Text("Choose avatar") }
                    Text("Gemini Live voices (preview requires API quota)")
                    geminiVoices.forEach { option -> Row { TextButton(onClick={ geminiVoice=option; prefs.edit().putString("geminiVoice", option).apply() }) { Text((if(geminiVoice==option) "✓ " else "") + option) }; TextButton(enabled=key.isNotBlank(), onClick={ previewVoice=option }) { Text("Preview") } } }
                    TextButton(onClick=toggleWake) { Text(if(wakeEnabled) "Stop Hey SLORA listener" else "Listen for Hey SLORA (foreground only)") }
                    Text(wakeStatus)
                    Text("Wake recognition uses Android speech service; may use network. Live API quota and billing depend on your Google project. No free usage guarantee.")
                    Text("Installed Android voices")
                    if (ttsReady) tts.voices?.filter { it.locale.language in listOf("bn", "hi", "en") }?.sortedBy { it.name }?.take(10)?.forEach { option ->
                        Row { TextButton(onClick = { selectedVoice = option.name; tts.voice = option; prefs.edit().putString("ttsVoice", selectedVoice).apply() }) { Text((if (selectedVoice == option.name) "✓ " else "") + option.name, modifier = Modifier.widthIn(max = 230.dp)) }; TextButton(onClick = { tts.voice = option; tts.speak("Hello, I am SLORA.", TextToSpeech.QUEUE_FLUSH, null, "preview") }) { Text("Preview") } }
                    }
                    Text("Voices depend on your installed Android speech engine. Live voice uses the API default.")
                    TextButton(onClick = { context.startActivity(Intent("android.settings.ACCESSIBILITY_SETTINGS")) }) { Text("Optional phone control settings") }
                    if (SloraAccessibility.instance != null) {
                        TextButton(onClick = { SloraAccessibility.instance?.safeAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME) }) { Text("Home") }
                        TextButton(onClick = { SloraAccessibility.instance?.safeAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK) }) { Text("Back") }
                        TextButton(onClick = { SloraAccessibility.instance?.safeAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) }) { Text("Notifications") }
                    }
                    Text("AI phone control: Home, Back, Notifications, Recents and opening installed apps by exact name. Each action requires confirmation. Exact-label button taps and scrolling require approval. Typing requires exact field hint and approval. Sensitive apps, payments and destructive actions are blocked.")
                    }
                } else {
                    Row { TextButton(onClick = startLive) { Text("Live voice") }; TextButton(enabled = !busy, onClick = {
                        val id = System.currentTimeMillis().toString(); chatIds = chatIds + id; chatId = id; messages = emptyList(); prefs.edit().putString("chatIds", chatIds.joinToString(",")).putString("activeChat", id).apply()
                    }) { Text("New chat") }; if (busy) TextButton(onClick = { job?.cancel() }) { Text("Stop") } }
                    var showHistory by remember { mutableStateOf(false) }
                    var historyQuery by remember { mutableStateOf("") }
                    TextButton(onClick = { showHistory = !showHistory }) { Text("Chat history (${chatIds.size})") }
                    if (showHistory) {
                        OutlinedTextField(historyQuery, { historyQuery = it }, label = { Text("Search chats") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        LazyColumn(Modifier.heightIn(max = 160.dp)) { items(chatIds.filter { id -> historyQuery.isBlank() || loadMessages(prefs.getString("history_$id", "[]") ?: "[]").any { it.text.contains(historyQuery, true) } }) { id -> Row { TextButton(enabled = !busy, onClick = { chatId = id; messages = loadMessages(prefs.getString("history_$id", "[]") ?: "[]"); prefs.edit().putString("activeChat", id).apply(); showHistory = false }) { Text(loadMessages(prefs.getString("history_$id", "[]") ?: "[]").firstOrNull()?.text?.take(25)?.ifBlank { "New chat" } ?: "New chat") }; TextButton(enabled = !busy && chatIds.size > 1, onClick = { prefs.edit().remove("history_$id").apply(); chatIds = chatIds - id; if (chatId == id) { chatId = chatIds.first(); messages = loadMessages(prefs.getString("history_$chatId", "[]") ?: "[]") }; prefs.edit().putString("chatIds", chatIds.joinToString(",")).putString("activeChat", chatId).apply() }) { Text("Delete") } } } }
                    }
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(messages) { msg ->
                            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = if (msg.role == "user") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {
                                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                    Text(if (msg.role == "user") "You" else name, style = MaterialTheme.typography.labelMedium)
                                    Text(msg.text)
                                    if (msg.role == "model" && msg.text.isNotBlank()) TextButton(onClick = { if (ttsReady) { tts.voices?.firstOrNull { it.name == selectedVoice }?.let { tts.voice = it }; tts.speak(msg.text, TextToSpeech.QUEUE_FLUSH, null, "slora") } }) { Text("Listen") }
                                }
                            }
                        }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                    attachment?.let { a -> Row { Text("${a.mime}: ${a.data.length / 1024} KB"); TextButton(onClick = { attachment = null }) { Text("Remove") } } }
                    Row {
                        TextButton(onClick = { picker.launch(arrayOf("image/*", "application/pdf", "text/*")) }) { Text("+") }
                        OutlinedTextField(input, { input = it }, modifier = Modifier.weight(1f), placeholder = { Text("Message SLORA") })
                        TextButton(onClick = listen) { Text("Mic") }
                        TextButton(enabled = !busy && (input.isNotBlank() || attachment != null), onClick = {
                            if (key.isBlank()) { error = "Add your Gemini API key in Settings" } else {
                                val prompt = input.ifBlank { if (attachment != null) "Please analyze this attachment." else "" }; val selected = attachment; attachment = null; input = ""; error = ""
                                val history = messages + Msg("user", prompt)
                                messages = history + Msg("model", "")
                                busy = true
                                job = scope.launch {
                                    try { streamGemini(key, personality, history, selected) { chunk -> messages = messages.dropLast(1) + Msg("model", messages.last().text + chunk) } }
                                    catch (e: CancellationException) { throw e }
                                    catch (e: Exception) { error = e.message ?: "Request failed" }
                                    finally { busy = false }
                                }
                            }
                        }) { Text("Send") }
                    }
                }
            }
        }
    }
}

data class Msg(val role: String, val text: String)
fun loadMessages(raw: String): List<Msg> = runCatching { val a = JSONArray(raw); (0 until a.length()).map { a.getJSONObject(it).let { o -> Msg(o.getString("role"), o.getString("text")) } } }.getOrDefault(emptyList())

suspend fun streamGemini(key: String, personality: String, history: List<Msg>, attachment: Attachment?, emit: (String) -> Unit) = coroutineScope {
    val client = OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build()
    val body = JSONObject().put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", personality))))
        .put("contents", JSONArray().apply { history.filter { it.text.isNotBlank() }.forEach { put(JSONObject().put("role", it.role).put("parts", JSONArray().put(JSONObject().put("text", it.text)))) } })
    if (attachment != null) {
        val contents = body.getJSONArray("contents")
        val parts = contents.getJSONObject(contents.length() - 1).getJSONArray("parts")
        parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", attachment.mime).put("data", attachment.data)))
    }
    val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:streamGenerateContent?alt=sse"
    val request = Request.Builder().url(url).header("x-goog-api-key", key).post(body.toString().toRequestBody("application/json".toMediaType())).build()
    val call = client.newCall(request)
    val task = launch(Dispatchers.IO) {
        call.execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("Gemini HTTP ${response.code}: ${response.body?.string()?.take(300)}")
            val reader = response.body?.charStream()?.buffered() ?: return@use
            while (true) {
                ensureActive()
                val line = reader.readLine() ?: break
                if (!line.startsWith("data: ")) continue
                val json = runCatching { JSONObject(line.removePrefix("data: ")) }.getOrNull() ?: continue
                val parts = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: continue
                for (i in 0 until parts.length()) {
                    val text = parts.optJSONObject(i)?.optString("text", "") ?: ""
                    if (text.isNotEmpty()) withContext(Dispatchers.Main) { emit(text) }
                }
            }
        }
    }
    try { task.join() } finally { call.cancel(); client.dispatcher().executorService().shutdown() }
}


data class Attachment(val mime: String, val data: String)
fun readAttachment(context: android.content.Context, uri: Uri): Attachment {
    val resolver = context.contentResolver
    val mime = resolver.getType(uri) ?: throw IllegalArgumentException("Unknown file type")
    require(mime.startsWith("image/") || mime == "application/pdf" || mime.startsWith("text/")) { "Unsupported file type" }
    val bytes = resolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            require(out.size() <= 4 * 1024 * 1024) { "File exceeds 4 MiB" }
        }
        out.toByteArray()
    } ?: throw IllegalArgumentException("Cannot read file")
    require(bytes.size <= 4 * 1024 * 1024) { "File exceeds 4 MiB" }
    return Attachment(mime, Base64.encodeToString(bytes, Base64.NO_WRAP))
}
