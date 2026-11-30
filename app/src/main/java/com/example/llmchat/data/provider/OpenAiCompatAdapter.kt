package com.example.llmchat.data.provider

import com.example.llmchat.domain.model.ChatRequest
import com.example.llmchat.domain.model.StreamChunk
import com.example.llmchat.domain.model.TokenUsage
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * OpenAI 兼容协议适配器（契约 §5）：
 * POST {baseUrl}/chat/completions，body 用 kotlinx.serialization 序列化；
 * SSE 逐行读 "data: "，"[DONE]" 结束；解析 choices[0].delta.content；
 * 错误映射到 StreamChunk.Error（401 不重试、429 retryable 退避，文案按契约 §9）。
 */
class OpenAiCompatAdapter @Inject constructor(
    private val client: OkHttpClient,
    private val json: Json
) : LlmProviderAdapter {

    override fun streamChat(baseUrl: String, apiKey: String, request: ChatRequest): Flow<StreamChunk> = flow {
        val endpoint = baseUrl.trimEnd('/') + "/chat/completions"
        val bodyDto = ChatCompletionRequestDto(
            messages = request.messages.map { ChatMessageDto(role = it.role, content = it.content) },
            model = request.model,
            temperature = request.temperature,
            topP = request.topP,
            maxTokens = request.maxTokens,
            stream = request.stream
        )
        val httpRequest = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Accept", "text/event-stream")
            .post(
                json.encodeToString(ChatCompletionRequestDto.serializer(), bodyDto)
                    .toRequestBody("application/json".toMediaType())
            )
            .build()

        val call = client.newCall(httpRequest)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    // HTTP 错误码映射（401/429 等）
                    emit(httpError(response.code, response.body?.string()))
                    return@flow
                }
                val source = response.body?.source()
                if (source == null) {
                    emit(StreamChunk.Error(0, "响应体为空", retryable = false))
                    return@flow
                }

                var usage: TokenUsage? = null
                val dataLines = StringBuilder()

                // SSE 逐行读取：空行是事件边界，"data:" 行拼成一个事件
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (line.isEmpty()) {
                        if (dataLines.isNotEmpty()) {
                            val data = dataLines.toString().trim()
                            dataLines.clear()
                            if (data == "[DONE]") break
                            when (val chunk = parseChunk(data)) {
                                is StreamChunk.Delta -> emit(chunk)
                                is StreamChunk.Error -> {
                                    emit(chunk)
                                    return@flow
                                }
                                is StreamChunk.Done -> usage = chunk.usage ?: usage
                                null -> {}
                            }
                        }
                        continue
                    }
                    // 心跳注释行（":xxx"）跳过，只收 data: 行
                    if (line.startsWith(":")) continue
                    if (line.startsWith("data:")) {
                        if (dataLines.isNotEmpty()) dataLines.append('\n')
                        dataLines.append(line.removePrefix("data:").removePrefix(" "))
                    }
                    // event:/id:/retry: 等字段忽略
                }

                // 流正常结束（[DONE] 或 EOF），补发 Done（携带最后一次 usage）
                emit(StreamChunk.Done(usage))
            }
        } catch (e: SocketTimeoutException) {
            emit(StreamChunk.Error(0, "连接超时", retryable = false))
        } catch (e: UnknownHostException) {
            emit(StreamChunk.Error(0, "网络不可用", retryable = false))
        } catch (e: ConnectException) {
            emit(StreamChunk.Error(0, "网络不可用", retryable = false))
        } catch (e: IOException) {
            emit(StreamChunk.Error(0, e.message ?: "网络不可用", retryable = false))
        } finally {
            call.cancel()
        }
    }.flowOn(Dispatchers.IO)

    /**
     * 解析一个 SSE data 事件：
     * - choices[0].delta.content -> Delta
     * - usage -> Done(usage)（部分服务端在流末尾带 usage）
     * - error 对象 -> Error
     */
    private fun parseChunk(data: String): StreamChunk? {
        val element = runCatching { json.parseToJsonElement(data) }.getOrNull() ?: return null
        val obj = element as? JsonObject ?: return null

        // 服务端错误对象：{"error": {"message": "..."}}
        val errorObj = obj["error"] as? JsonObject
        if (errorObj != null) {
            val message = (errorObj["message"] as? JsonPrimitive)?.contentOrNull ?: "服务端返回错误"
            return StreamChunk.Error(0, message, retryable = false)
        }

        // choices[0].delta.content
        val choices = obj["choices"] as? JsonArray
        val firstChoice = choices?.firstOrNull() as? JsonObject
        val deltaObj = firstChoice?.get("delta") as? JsonObject
        val content = (deltaObj?.get("content") as? JsonPrimitive)?.contentOrNull

        // usage（可选）
        val usageObj = obj["usage"] as? JsonObject
        val usage = usageObj?.let {
            TokenUsage(
                promptTokens = (it["prompt_tokens"] as? JsonPrimitive)?.intOrNull ?: 0,
                completionTokens = (it["completion_tokens"] as? JsonPrimitive)?.intOrNull ?: 0
            )
        }

        return when {
            content != null -> StreamChunk.Delta(content)
            usage != null -> StreamChunk.Done(usage)
            else -> null
        }
    }

    /** HTTP 错误映射（契约 §9 文案：401「API Key 无效」、429「请求限流，已退避重试」） */
    private fun httpError(code: Int, body: String?): StreamChunk.Error = when (code) {
        401 -> StreamChunk.Error(code, "API Key 无效", retryable = false)
        429 -> StreamChunk.Error(code, "请求限流，已退避重试", retryable = true)
        else -> {
            val message = runCatching {
                val obj = json.parseToJsonElement(body ?: "") as? JsonObject
                ((obj?.get("error") as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull
            }.getOrNull()
            StreamChunk.Error(code, message ?: "服务端错误（HTTP $code）", retryable = false)
        }
    }
}

// ---- 请求体 DTO（kotlinx.serialization，仅本文件使用） ----

@Serializable
private data class ChatMessageDto(
    val role: String,
    val content: String
)

@Serializable
private data class ChatCompletionRequestDto(
    val messages: List<ChatMessageDto>,
    val model: String,
    val temperature: Double? = null,
    @SerialName("top_p") val topP: Double? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    // 必须无默认值：kotlinx 默认 encodeDefaults=false，带默认值的 stream=true
    // 恰好不被序列化，导致服务端按非流式返回普通 JSON（真机实测踩坑）
    val stream: Boolean
)
