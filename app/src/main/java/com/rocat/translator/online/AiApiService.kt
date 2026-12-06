package com.rocat.translator.online

import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Url

/**
 * Retrofit service describing the two supported API formats.
 */
interface AiApiService {

    /**
     * OpenAI Chat Completions.
     * Base URL: https://api.openai.com/v1/
     */
    @POST
    suspend fun chatCompletion(@Url endpoint: String, @Body request: OpenAiChatRequest): OpenAiChatResponse

    /**
     * Google Gemini generateContent.
     * Base URL: https://generativelanguage.googleapis.com/
     * The API key is sent in an x-goog-api-key header by [AiApiClient].
     */
    @POST
    suspend fun generateContent(@Url endpoint: String, @Body request: GeminiRequest): GeminiResponse
}
