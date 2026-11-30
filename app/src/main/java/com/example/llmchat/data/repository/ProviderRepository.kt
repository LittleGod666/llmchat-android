package com.example.llmchat.data.repository

import com.example.llmchat.data.local.dao.ProviderDao
import com.example.llmchat.data.local.entity.ProviderEntity
import com.example.llmchat.data.security.CryptoManager
import com.example.llmchat.di.IoDispatcher
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 服务商仓库（契约 §5）：providers CRUD + 连接测试；
 * save 时加密 API Key 入库、读取时解密（decryptedKey）。
 */
@Singleton
class ProviderRepository @Inject constructor(
    private val providerDao: ProviderDao,
    private val cryptoManager: CryptoManager,
    private val client: OkHttpClient,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) {

    // ---------- 观察 ----------

    fun observeAll(): Flow<List<ProviderEntity>> = providerDao.observeAll()

    fun observeById(id: Long): Flow<ProviderEntity?> = providerDao.observeById(id)

    suspend fun getById(id: Long): ProviderEntity? = providerDao.observeById(id).first()

    // ---------- CRUD（API Key 加密入库） ----------

    /** 新建服务商：plainApiKey 为明文，内部加密后存储 */
    suspend fun create(
        name: String,
        baseUrl: String,
        plainApiKey: String,
        protocol: String = "openai_compat",
        modelsJson: String = "[]",
        defaultParamsJson: String = "{}",
        enabled: Boolean = true
    ): Long {
        val entity = ProviderEntity(
            name = name,
            baseUrl = baseUrl,
            apiKeyEncrypted = cryptoManager.encrypt(plainApiKey),
            protocol = protocol,
            modelsJson = modelsJson,
            defaultParamsJson = defaultParamsJson,
            enabled = enabled,
            createdAt = System.currentTimeMillis()
        )
        return providerDao.insert(entity)
    }

    /**
     * 更新服务商：plainApiKey 非空时重新加密覆盖，null/空白则保留库内原密文
     */
    suspend fun update(provider: ProviderEntity, plainApiKey: String? = null) {
        val encrypted = if (plainApiKey.isNullOrBlank()) {
            provider.apiKeyEncrypted
        } else {
            cryptoManager.encrypt(plainApiKey)
        }
        providerDao.update(provider.copy(apiKeyEncrypted = encrypted))
    }

    suspend fun delete(provider: ProviderEntity) = providerDao.delete(provider)

    /** 读取解密后的 API Key（仅内部调用/测试连接用，UI 不回显） */
    suspend fun decryptedKey(id: Long): String {
        val entity = providerDao.observeById(id).first() ?: return ""
        return runCatching { cryptoManager.decrypt(entity.apiKeyEncrypted) }.getOrDefault("")
    }

    // ---------- 连接测试（契约 §5：GET {baseUrl}/models，带 Bearer） ----------

    /**
     * 测试连接：GET {baseUrl}/models，
     * 成功返回 Result.success（附模型数量），失败按契约 §9 文案返回 Result.failure
     */
    suspend fun testConnection(baseUrl: String, apiKey: String): Result<String> =
        withContext(ioDispatcher) {
            try {
                val request = Request.Builder()
                    .url(baseUrl.trimEnd('/') + "/models")
                    .addHeader("Authorization", "Bearer $apiKey")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string() ?: ""
                        val count = runCatching {
                            val obj = json.parseToJsonElement(body) as? JsonObject
                            (obj?.get("data") as? JsonArray)?.size
                        }.getOrNull()
                        Result.success(if (count != null) "连接成功，共 $count 个模型" else "连接成功")
                    } else {
                        val message = when (response.code) {
                            401 -> "API Key 无效"
                            429 -> "请求限流，已退避重试"
                            else -> "服务端错误（HTTP ${response.code}）"
                        }
                        Result.failure(RuntimeException(message))
                    }
                }
            } catch (e: SocketTimeoutException) {
                Result.failure(RuntimeException("连接超时"))
            } catch (e: UnknownHostException) {
                Result.failure(RuntimeException("网络不可用"))
            } catch (e: ConnectException) {
                Result.failure(RuntimeException("网络不可用"))
            } catch (e: IOException) {
                Result.failure(RuntimeException(e.message ?: "网络不可用"))
            } catch (e: Exception) {
                // URL 非法等其他异常
                Result.failure(RuntimeException(e.message ?: "连接失败"))
            }
        }
}
