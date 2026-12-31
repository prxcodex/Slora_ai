package com.slora.ai

import android.media.*
import android.util.Base64
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/** Foreground-only prototype. No background microphone service. */
class LiveSession(private val key: String, private val personality: String, private val voice: String, private val preview: Boolean, private val action: (String, String, (String) -> Unit) -> Unit, private val status: (String) -> Unit) {
    private val running = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val client = OkHttpClient.Builder().readTimeout(0, java.util.concurrent.TimeUnit.SECONDS).build()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var player: AudioTrack? = null
    private val playback = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val epoch = java.util.concurrent.atomic.AtomicInteger(0)

    fun start() {
        if (closed.get() || !running.compareAndSet(false, true)) return
        status("Connecting to Gemini Live…")
        val url = "https://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent".toHttpUrl().newBuilder().addQueryParameter("key", key).build()
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (closed.get()) { webSocket.cancel(); return }
                val setup = JSONObject().put("setup", JSONObject()
                    .put("model", "models/gemini-live-1")
                    .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")).put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", personality))))
                    .put("outputAudioTranscription", JSONObject()).put("tools", JSONArray().put(JSONObject().put("functionDeclarations", JSONArray().put(JSONObject().put("name", "phone_control").put("description", "Request an explicit phone navigation action or open an installed app. For call use exact number in app. For sms use number followed by newline and exact message in app. For click use exact visible button label in app. For type use field hint followed by newline and exact text. scroll_down and scroll_up take no app. Each action needs approval. Never use for passwords, payments or destructive actions.").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("action", JSONObject().put("type", "STRING").put("enum", JSONArray(listOf("home","back","notifications","recents","quick_settings","open_app","call","sms","click","scroll_down","scroll_up","type")))).put("app", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("action"))))))))
                webSocket.send(setup.toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!running.get()) return
                try {
                    val json = JSONObject(text)
                    if (json.has("setupComplete") && recorder == null) {
                        status("Listening — speak Bengali, Hindi or English")
                        webSocket.send(JSONObject().put("realtimeInput", JSONObject().put("text", "Greet the user briefly." )).toString())
                        if (!preview) capture(webSocket) else { val outputSize = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT); player = AudioTrack(AudioManager.STREAM_MUSIC, 24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(outputSize,8192), AudioTrack.MODE_STREAM); player?.play() }
                    }
                    val calls = json.optJSONObject("toolCall")?.optJSONArray("functionCalls")
                    if (calls != null) for (i in 0 until calls.length()) {
                        val call = calls.optJSONObject(i) ?: continue
                        val id = call.optString("id"); val args = call.optJSONObject("args") ?: JSONObject()
                        val a = args.optString("action"); val app = args.optString("app")
                        action(a, app) { result -> if(running.get()) webSocket.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(JSONObject().put("id", id).put("name", "phone_control").put("response", JSONObject().put("result", result))))).toString()) }
                    }
                    val content = json.optJSONObject("serverContent") ?: return
                    if (preview && content.optBoolean("turnComplete")) { playback.execute { try { Thread.sleep(1500) } catch (_: Exception) {}; close() } }
                    if (content.optBoolean("interrupted")) {
                        epoch.incrementAndGet()
                        try { player?.pause(); player?.flush(); player?.play() } catch (_: Exception) {}
                    }
                    val transcript = content.optJSONObject("outputTranscription")?.optString("text")
                    if (!transcript.isNullOrBlank()) status("SLORA: $transcript")
                    val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts") ?: return
                    for (i in 0 until parts.length()) {
                        val data = parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data") ?: continue
                        val bytes = Base64.decode(data, Base64.DEFAULT)
                        val current = epoch.get()
                        playback.execute { if (running.get() && current == epoch.get()) try { player?.write(bytes, 0, bytes.size) } catch (_: Exception) {} }
                    }
                } catch (_: Exception) { status("Invalid Live response") }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (running.get()) status("Live connection failed: ${response?.code ?: t.javaClass.simpleName}"); close() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (running.get()) status("Live session closed: $code"); close() }
        })
    }

    @Suppress("MissingPermission")
    private fun capture(ws: WebSocket) {
        Thread {
            try {
                if (!running.get()) return@Thread
                val inputSize = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val outputSize = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val input = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(inputSize, 4096))
                recorder = input
                val output = AudioTrack(AudioManager.STREAM_MUSIC, 24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(outputSize, 8192), AudioTrack.MODE_STREAM)
                player = output
                if (!running.get()) return@Thread
                output.play(); input.startRecording()
                val buffer = ByteArray(3200)
                while (running.get()) {
                    val n = input.read(buffer, 0, buffer.size)
                    if (n <= 0) break
                    val audio = JSONObject().put("data", Base64.encodeToString(buffer.copyOf(n), Base64.NO_WRAP)).put("mimeType", "audio/pcm;rate=16000")
                    if (!ws.send(JSONObject().put("realtimeInput", JSONObject().put("audio", audio)).toString())) break
                }
            } catch (_: Exception) { if (running.get()) status("Microphone or audio playback unavailable") } finally { close() }
        }.start()
    }
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        running.set(false); epoch.incrementAndGet()
        try { recorder?.stop() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        try { player?.pause() } catch (_: Exception) {}
        try { player?.flush() } catch (_: Exception) {}
        playback.shutdownNow()
        try { player?.release() } catch (_: Exception) {}
        socket?.close(1000, "Session ended")
        client.dispatcher().cancelAll()
        client.dispatcher().executorService().shutdown()
    }
}
