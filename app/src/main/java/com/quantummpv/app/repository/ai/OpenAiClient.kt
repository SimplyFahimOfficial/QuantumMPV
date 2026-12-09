/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.repository.ai

import com.quantummpv.app.data.network.LocalNetworkRoute
import com.quantummpv.app.network.awaitResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
private data class OpenAiModel(
  val id: String,
  val pricing: JsonObject? = null,
)

@Serializable
private data class OpenAiModelListResponse(
  val data: List<OpenAiModel> = emptyList(),
)

@Serializable
private data class OpenAiMessage(
  val role: String,
  val content: String,
)

@Serializable
private data class OpenAiErrorBody(
  val error: OpenAiErrorDetail? = null,
)

@Serializable
private data class OpenAiErrorDetail(
  val message: String? = null,
)

@Serializable
private data class OpenAiChatRequest(
  val model: String,
  val messages: List<OpenAiMessage>,
  val temperature: Double? = null,
  @SerialName("max_completion_tokens") val maxCompletionTokens: Int = 200,
)

@Serializable
private data class CompatibleChatRequest(
  val model: String,
  val messages: List<OpenAiMessage>,
  val temperature: Double,
  @SerialName("max_tokens") val maxTokens: Int,
)

/**
 * OpenAI, or with [compatible] any server speaking its chat API at a user-chosen [baseUrl] (mpvRx ea74d898): LM
 * Studio, Ollama, vLLM, LiteLLM and hosted gateways. A compatible endpoint gets the classic `max_tokens` body and no
 * reasoning-model roles, may need no key (local servers), and never follows a redirect, so the key cannot be carried
 * to another host or downgraded to plain HTTP.
 */
class OpenAiClient(
  private val client: OkHttpClient,
  private val json: Json,
  private val baseUrl: () -> String = { BASE_URL },
  private val providerName: String = "OpenAI",
  private val compatible: Boolean = false,
) : AiClient {
  companion object {
    private const val BASE_URL = "https://api.openai.com/v1"
    private val JSON_MEDIA_TYPE = "application/json".toMediaType()

    /**
     * Why [raw] cannot be used as a custom endpoint, or null when it can. HTTPS anywhere; plain HTTP only to this
     * device or a private LAN address literal, where the key never crosses the internet. Hostnames are refused for
     * HTTP because DNS could point them anywhere. No credentials, query or fragment in the URL.
     */
    fun customEndpointProblem(raw: String): String? {
      val url = raw.trim().trimEnd('/').toHttpUrlOrNull() ?: return "Enter an http:// or https:// URL"
      if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) {
        return "The URL must not contain a user name, password, query or fragment"
      }
      if (url.isHttps) return null
      val host = url.host
      val loopback = host == "localhost" || LocalNetworkRoute.literalAddress(host)?.isLoopbackAddress == true
      return if (loopback || LocalNetworkRoute.privateLiteral(host) != null) {
        null
      } else {
        "Plain http:// is allowed only for this device or a private LAN address such as 192.168.1.10; use https://"
      }
    }
  }

  private val apiClient: OkHttpClient =
    client
      .newBuilder()
      .connectTimeout(60, TimeUnit.SECONDS)
      .readTimeout(120, TimeUnit.SECONDS)
      .writeTimeout(60, TimeUnit.SECONDS)
      .apply { if (compatible) followRedirects(false).followSslRedirects(false) }
      .build()

  private fun endpoint(path: String): HttpUrl {
    val raw = baseUrl()
    if (compatible) customEndpointProblem(raw)?.let { throw IllegalArgumentException("$providerName: $it") }
    val url = raw.trim().trimEnd('/').toHttpUrlOrNull() ?: throw IllegalArgumentException("$providerName: invalid base URL")
    return url.newBuilder().addPathSegments(path).build()
  }

  private fun request(
    path: String,
    apiKey: String,
  ): Request.Builder =
    Request.Builder().url(endpoint(path)).apply {
      if (apiKey.isNotBlank()) {
        require(apiKey.all { it.code in 0x21..0x7e }) { "The API key must be one printable token without spaces" }
        header("Authorization", "Bearer $apiKey")
      }
    }

  override suspend fun fetchModels(apiKey: String): Result<List<AiModelInfo>> =
    withContext(Dispatchers.IO) {
      runCatchingCancellable {
        val request = request("models", apiKey).get().build()

        apiClient.newCall(request).awaitResponse().use { response ->
          val body = response.body.string()
          if (!response.isSuccessful) throw Exception("$providerName API error ${response.code}: ${parseError(body, apiKey)}")

          val parsed = json.decodeFromString<OpenAiModelListResponse>(body)
          parsed.data.map { model ->
            AiModelInfo(
              id = model.id,
              displayName = model.id,
              isFree = AiModelPricing.isZeroCost(model.pricing),
            )
          }
        }
      }
    }

  override suspend fun verifyKey(apiKey: String): Result<String> =
    withContext(Dispatchers.IO) {
      runCatchingCancellable {
        val request = request("models", apiKey).get().build()

        apiClient.newCall(request).awaitResponse().use { response ->
          if (!response.isSuccessful) throw Exception("Invalid API key: ${response.code}")
          if (compatible) "Endpoint reachable" else "API key verified successfully"
        }
      }
    }

  override suspend fun generateContent(
    apiKey: String,
    model: String,
    instruction: String,
    userInput: String,
    options: AiGenerationOptions,
  ): Result<AiGeneratedContent> =
    withContext(Dispatchers.IO) {
      runCatchingCancellable {
        val reasoning = !compatible && isReasoningModel(model)
        val messages =
          listOf(
            OpenAiMessage(role = if (reasoning) "developer" else "system", content = instruction),
            OpenAiMessage(role = "user", content = userInput),
          )
        val requestBody =
          if (compatible) {
            json.encodeToString(
              CompatibleChatRequest.serializer(),
              CompatibleChatRequest(model, messages, options.temperature, options.maxTokens),
            )
          } else {
            json.encodeToString(
              OpenAiChatRequest.serializer(),
              OpenAiChatRequest(
                model = model,
                messages = messages,
                temperature = options.temperature.takeUnless { reasoning },
                maxCompletionTokens = options.maxTokens,
              ),
            )
          }

        val request = request("chat/completions", apiKey).post(requestBody.toRequestBody(JSON_MEDIA_TYPE)).build()

        apiClient.newCall(request).awaitResponse().use { response ->
          val body = response.body.string()
          if (!response.isSuccessful) throw Exception("$providerName generate error ${response.code}: ${parseError(body, apiKey)}")
          AiResponseParser.openAiCompatible(json, body, providerName)
        }
      }
    }

  private fun parseError(
    body: String,
    apiKey: String,
  ): String {
    val message =
      try {
        json.decodeFromString<OpenAiErrorBody>(body).error?.message ?: body
      } catch (_: Exception) {
        body
      }
    // A misconfigured server may echo the request; the key must not reach logs or the screen.
    return (if (apiKey.isBlank()) message else message.replace(apiKey, "[redacted]")).take(200)
  }

  private fun isReasoningModel(model: String): Boolean {
    val id = model.substringAfterLast('/').lowercase()
    return id.matches(Regex("^o\\d.*")) ||
      id.matches(Regex("^gpt-[5-9].*")) ||
      id.contains("reasoning") ||
      id.contains("codex")
  }
}
