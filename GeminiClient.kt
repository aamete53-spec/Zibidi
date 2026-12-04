package com.jarvis.assistant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class GeminiClient(private val toolExecutor: PhoneToolExecutor) {

    private val history = JSONArray()

    suspend fun askJarvis(apiKey: String, userText: String): String = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext "Lütfen önce ayarlardan Gemini API anahtarını gir."

        history.put(
            JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", userText)))
        )

        repeat(4) {
            val responseJson = callApi(apiKey)
            val candidates = responseJson.optJSONArray("candidates")
                ?: return@withContext "Yanıt alınamadı: ${responseJson.optJSONObject("error")?.optString("message") ?: "Bilinmeyen hata"}"

            val content = candidates.getJSONObject(0).getJSONObject("content")
            val parts = content.getJSONArray("parts")
            history.put(content)

            val functionCalls = mutableListOf<JSONObject>()
            val textReply = StringBuilder()

            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.has("functionCall")) functionCalls.add(p.getJSONObject("functionCall"))
                if (p.has("text")) textReply.append(p.getString("text"))
            }

            if (functionCalls.isEmpty()) {
                return@withContext textReply.toString().ifBlank { "Anlaşıldı." }
            }

            val responseParts = JSONArray()
            for (fc in functionCalls) {
                val name = fc.getString("name")
                val args = fc.optJSONObject("args") ?: JSONObject()
                val result = toolExecutor.execute(name, args)
                responseParts.put(
                    JSONObject().put(
                        "functionResponse",
                        JSONObject()
                            .put("name", name)
                            .put("response", result)
                    )
                )
            }
            history.put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", responseParts)
            )
        }
        return@withContext "İşlem tamamlandı."
    }

    private fun callApi(apiKey: String): JSONObject {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            doOutput = true
        }

        val body = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put(
                            "text",
                            "Sen kullanıcının telefonunda yaşayan Jarvis adlı kişisel yapay zeka asistanısın. " +
                                "Türkçe, net, zeki ve kısa cümlelerle sesli okunmaya uygun yanıtlar ver. " +
                                "Telefon bilgilerine veya işlemlere ihtiyaç duyduğunda sana verilen araçları kullan."
                        )
                    )
                )
            )
            .put("contents", history)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", buildToolDeclarations())))

        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val text = stream.bufferedReader().readText()
        return JSONObject(text)
    }

    private fun buildToolDeclarations(): JSONArray {
        return JSONArray()
            .put(tool("get_device_status", "Pil yüzdesi, şarj, ağ ve saat bilgisini alır.", emptyMap()))
            .put(tool("get_contacts", "Rehberde isimle kişi ve numara arar.", mapOf("query" to "STRING")))
            .put(tool("make_call", "Verilen telefon numarasını arar.", mapOf("phone_number" to "STRING")))
            .put(tool("get_upcoming_events", "Önümüzdeki 7 günün takvim etkinliklerini getirir.", emptyMap()))
            .put(tool("get_notifications", "Telefondaki son bildirimleri okur.", emptyMap()))
            .put(tool("open_app", "Telefondaki bir uygulamayı adıyla açar.", mapOf("app_name" to "STRING")))
            .put(tool("set_volume", "Medya ses seviyesini 0-100 arası ayarlar.", mapOf("percent" to "INTEGER")))
            .put(tool("toggle_flashlight", "El fenerini açar veya kapatır.", mapOf("enabled" to "BOOLEAN")))
    }

    private fun tool(name: String, desc: String, params: Map<String, String>): JSONObject {
        val props = JSONObject()
        val req = JSONArray()
        for ((k, t) in params) {
            props.put(k, JSONObject().put("type", t))
            req.put(k)
        }
        val schema = JSONObject().put("type", "OBJECT").put("properties", props)
        if (req.length() > 0) schema.put("required", req)
        return JSONObject()
            .put("name", name)
            .put("description", desc)
            .put("parameters", schema)
    }
}
