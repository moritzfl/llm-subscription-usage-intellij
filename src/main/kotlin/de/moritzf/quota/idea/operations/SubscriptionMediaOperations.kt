package de.moritzf.quota.idea.operations

import de.moritzf.quota.idea.common.QuotaProviderType
import de.moritzf.quota.idea.common.rethrowIfCancellation
import de.moritzf.quota.idea.mcp.*
import de.moritzf.quota.idea.mistral.MistralApiKeyStore
import de.moritzf.quota.idea.settings.AccountCapability
import de.moritzf.quota.idea.settings.ProviderAccount
import de.moritzf.quota.idea.zai.ZaiApiKeyStore
import de.moritzf.quota.mistral.MistralQuotaException
import de.moritzf.quota.supergrok.SuperGrokImagineClient
import de.moritzf.quota.zai.ZaiQuotaException
import de.moritzf.quota.zai.ZaiVideoClient

internal suspend fun SubscriptionOperations.subscription_image_edit(
    prompt: String,
    provider: ImageEditProvider = ImageEditProvider.SUPERGROK,
    imageUrl: String? = null,
    localFile: String? = null,
    maskUrl: String? = null,
    targetFile: String? = null,
    model: String = "",
): String {
    if (!maskUrl.isNullOrBlank()) {
        return errorResult("Image edits do not support masks. Send the source image only.")
    }
    return when (provider) {
        ImageEditProvider.OPEN_AI ->
            codexResult(
                codexClient(AccountCapability.IMAGE_EDIT)
                    .imageEdit(
                        prompt,
                        imageUrl,
                        resolveOptionalPath(localFile),
                        targetFile,
                        projectBaseDirectory(),
                        model,
                    ),
            )
        ImageEditProvider.SUPERGROK ->
            superGrokImageEdit(prompt, imageUrl, localFile, targetFile, model)
    }
}

internal suspend fun SubscriptionOperations.subscription_image_generation(
    prompt: String,
    provider: ImageGenerationProvider = ImageGenerationProvider.OPEN_AI,
    targetFile: String? = null,
): String {
    return when (provider) {
        ImageGenerationProvider.OPEN_AI ->
            codexResult(
                codexClient(AccountCapability.IMAGE_GENERATION)
                    .imageGeneration(prompt, targetFile, projectBaseDirectory()),
            )

        ImageGenerationProvider.SUPERGROK -> superGrokImageGeneration(prompt, targetFile)

        ImageGenerationProvider.MISTRAL -> mistralImageGeneration(prompt, targetFile)

        ImageGenerationProvider.ZAI -> zaiImageGeneration(prompt, targetFile)

        ImageGenerationProvider.MINIMAX -> miniMaxImageGeneration(prompt, targetFile)
    }
}

internal suspend fun SubscriptionOperations.subscription_speech_to_text(
    provider: SpeechToTextProvider = SpeechToTextProvider.OPEN_AI,
    audioUrl: String? = null,
    localFile: String? = null,
    language: String? = null,
    diarize: Boolean = false,
    model: String = "",
    account: String? = null,
): String {
    if (!localFile.isNullOrBlank() && !audioUrl.isNullOrBlank()) {
        return errorResult("Pass either audioUrl or localFile, not both.")
    }
    return withAudioAccount(provider.providerType, AccountCapability.SPEECH_TO_TEXT, account) {
        selected ->
        val source = resolveOptionalPath(localFile)
        when (provider) {
            SpeechToTextProvider.OPEN_AI ->
                codexResult(
                    CodexMcpClient.forAccount(selected.id)
                        .transcribe(audioUrl, source, language, diarize, model),
                )
            SpeechToTextProvider.SUPERGROK ->
                accounts.withSuperGrok(selected) { token ->
                    superGrokAudioClient.transcribe(
                        token,
                        audioUrl,
                        source,
                        language,
                        diarize,
                        model,
                    )
                }
            SpeechToTextProvider.MISTRAL ->
                mistralAudioClient.transcribe(
                    selected.mistralKey(),
                    audioUrl,
                    source,
                    language,
                    diarize,
                    model,
                )
            SpeechToTextProvider.ZAI -> {
                val key =
                    ZaiApiKeyStore.forAccount(selected.id)
                        .loadBlocking()
                        ?.takeIf(String::isNotBlank)
                        ?: error("Z.ai API key missing. Add a Z.ai API key in settings.")
                zaiAudioClient.transcribe(
                    key,
                    audioUrl = audioUrl,
                    localFile = source,
                    model = model,
                )
            }
            SpeechToTextProvider.MINIMAX ->
                accounts.withMiniMax(selected) { key, region ->
                    miniMaxAudioClient.transcribe(key, region, source, language, diarize, model)
                }
        }
    }
}

internal suspend fun SubscriptionOperations.subscription_text_to_speech(
    text: String,
    provider: TextToSpeechProvider,
    targetFile: String? = null,
    voiceId: String? = null,
    refAudioFile: String? = null,
    model: String = "",
    responseFormat: String = "mp3",
    account: String? = null,
): String {
    if (text.isBlank()) return errorResult("Speech text is required.")
    if (!refAudioFile.isNullOrBlank() && provider != TextToSpeechProvider.MISTRAL) {
        return errorResult("Only Mistral supports refAudioFile. Choose a voiceId for $provider.")
    }
    return withAudioAccount(provider.providerType, AccountCapability.TEXT_TO_SPEECH, account) {
        selected ->
        val base = projectBaseDirectory()
        when (provider) {
            TextToSpeechProvider.SUPERGROK ->
                accounts.withSuperGrok(selected) { token ->
                    superGrokAudioClient.synthesize(
                        token,
                        text,
                        targetFile,
                        base,
                        voiceId,
                        responseFormat = responseFormat,
                    )
                }
            TextToSpeechProvider.MISTRAL ->
                mistralAudioClient.synthesize(
                    selected.mistralKey(),
                    text,
                    targetFile,
                    base,
                    voiceId,
                    resolveOptionalPath(refAudioFile),
                    model,
                    responseFormat,
                )
            TextToSpeechProvider.MINIMAX ->
                accounts.withMiniMax(selected) { key, region ->
                    miniMaxAudioClient.synthesize(
                        key,
                        region,
                        text,
                        targetFile,
                        base,
                        voiceId,
                        model,
                        responseFormat,
                    )
                }
        }
    }
}

internal suspend fun SubscriptionOperations.subscription_list_voices(
    provider: TextToSpeechProvider,
    account: String? = null,
    pageToken: String? = null,
): String {
    if (!pageToken.isNullOrBlank() && provider != TextToSpeechProvider.MISTRAL) {
        return errorResult("Only Mistral accepts pageToken.")
    }
    return withAudioAccount(provider.providerType, AccountCapability.LIST_VOICES, account) {
        selected ->
        when (provider) {
            TextToSpeechProvider.SUPERGROK ->
                accounts.withSuperGrok(selected) { superGrokAudioClient.listVoices(it) }
            TextToSpeechProvider.MISTRAL ->
                mistralAudioClient.listVoices(selected.mistralKey(), pageToken)
            TextToSpeechProvider.MINIMAX ->
                accounts.withMiniMax(selected) { key, region ->
                    miniMaxAudioClient.listVoices(key, region)
                }
        }
    }
}

private fun ProviderAccount.mistralKey(): String =
    MistralApiKeyStore.forAccount(id).loadBlocking()?.takeIf(String::isNotBlank)
        ?: error("Mistral API key missing. Add a Mistral API key in settings.")

private suspend fun SubscriptionOperations.withAudioAccount(
    type: QuotaProviderType,
    capability: AccountCapability,
    account: String?,
    block: suspend (ProviderAccount) -> String,
): String =
    try {
        block(accounts.select(type, capability, account))
    } catch (failure: Exception) {
        failure.rethrowIfCancellation()
        errorResult(failure.message ?: "${type.displayName} audio request failed.")
    }

internal suspend fun SubscriptionOperations.subscription_video_generation(
    prompt: String,
    provider: VideoGenerationProvider = VideoGenerationProvider.SUPERGROK,
    model: String = "",
    duration: Int = SuperGrokImagineClient.DEFAULT_VIDEO_DURATION_SECONDS,
    imageUrl: String? = null,
    waitForCompletion: Boolean = true,
    pollTimeoutSeconds: Int = SuperGrokImagineClient.DEFAULT_VIDEO_POLL_TIMEOUT_SECONDS,
    targetFile: String? = null,
): String {
    return when (provider) {
        VideoGenerationProvider.SUPERGROK ->
            superGrokVideoGeneration(
                prompt,
                model.ifBlank { SuperGrokImagineClient.DEFAULT_VIDEO_MODEL },
                duration,
                imageUrl,
                waitForCompletion,
                pollTimeoutSeconds,
                targetFile,
            )

        VideoGenerationProvider.ZAI ->
            zaiVideoGeneration(
                prompt,
                model.ifBlank { ZaiVideoClient.DEFAULT_MODEL },
                imageUrl,
                waitForCompletion,
                pollTimeoutSeconds,
                targetFile,
            )
    }
}

internal suspend fun SubscriptionOperations.supergrok_video_generation(
    prompt: String,
    model: String = SuperGrokImagineClient.DEFAULT_VIDEO_MODEL,
    duration: Int = SuperGrokImagineClient.DEFAULT_VIDEO_DURATION_SECONDS,
    imageUrl: String? = null,
    waitForCompletion: Boolean = true,
    pollTimeoutSeconds: Int = SuperGrokImagineClient.DEFAULT_VIDEO_POLL_TIMEOUT_SECONDS,
    targetFile: String? = null,
): String {
    return superGrokVideoGeneration(
        prompt,
        model,
        duration,
        imageUrl,
        waitForCompletion,
        pollTimeoutSeconds,
        targetFile,
    )
}

internal suspend fun SubscriptionOperations.superGrokImageGeneration(
    prompt: String,
    targetFile: String?,
): String {
    return withSuperGrokAuth("Grok image generation failed.", AccountCapability.IMAGE_GENERATION) {
        accessToken ->
        superGrokImagineClient.generateImage(
            accessToken = accessToken,
            prompt = prompt,
            targetFile = targetFile,
            baseDirectory = projectBaseDirectory(),
        )
    }
}

internal suspend fun SubscriptionOperations.superGrokImageEdit(
    prompt: String,
    imageUrl: String?,
    localFile: String?,
    targetFile: String?,
    model: String,
): String {
    return withSuperGrokAuth("Grok image edit failed.", AccountCapability.IMAGE_EDIT) { accessToken
        ->
        superGrokImagineClient.editImage(
            accessToken = accessToken,
            prompt = prompt,
            imageUrl = imageUrl,
            localFile = resolveOptionalPath(localFile),
            model = model,
            targetFile = targetFile,
            baseDirectory = projectBaseDirectory(),
        )
    }
}

internal suspend fun SubscriptionOperations.superGrokVideoGeneration(
    prompt: String,
    model: String,
    duration: Int,
    imageUrl: String?,
    waitForCompletion: Boolean,
    pollTimeoutSeconds: Int,
    targetFile: String? = null,
): String {
    return withSuperGrokAuth("Grok video generation failed.", AccountCapability.VIDEO_GENERATION) {
        accessToken ->
        superGrokImagineClient.generateVideo(
            accessToken = accessToken,
            prompt = prompt,
            model = model,
            duration = duration,
            imageUrl = imageUrl,
            waitForCompletion = waitForCompletion,
            pollTimeoutSeconds = pollTimeoutSeconds,
            targetFile = targetFile,
            baseDirectory = projectBaseDirectory(),
        )
    }
}

internal suspend fun SubscriptionOperations.miniMaxImageGeneration(
    prompt: String,
    targetFile: String?,
): String {
    return withMiniMaxKey(
        "MiniMax image generation failed.",
        AccountCapability.IMAGE_GENERATION,
    ) { apiKey, region ->
        miniMaxImageClient.generateImage(
            apiKey,
            region,
            prompt,
            targetFile,
            projectBaseDirectory(),
        )
    }
}

internal suspend fun SubscriptionOperations.zaiVideoGeneration(
    prompt: String,
    model: String,
    imageUrl: String?,
    waitForCompletion: Boolean,
    pollTimeoutSeconds: Int,
    targetFile: String? = null,
): String {
    val apiKey =
        resolvedApiKey(QuotaProviderType.ZAI, AccountCapability.VIDEO_GENERATION) {
            ZaiApiKeyStore.forAccount(it).loadBlocking()
        }
    if (apiKey.isNullOrBlank()) {
        return errorResult("Z.ai API key missing. Add a Z.ai API key in settings.")
    }
    return try {
        zaiVideoClient.generateVideo(
            apiKey,
            prompt,
            model,
            imageUrl,
            waitForCompletion,
            pollTimeoutSeconds,
            targetFile,
            projectBaseDirectory(),
        )
    } catch (exception: ZaiQuotaException) {
        exception.rethrowIfCancellation()
        errorResult(exception.message ?: "Z.ai video generation failed.")
    } catch (exception: Exception) {
        exception.rethrowIfCancellation()
        errorResult(exception.message ?: "Z.ai video generation failed.")
    }
}

internal suspend fun SubscriptionOperations.zaiImageGeneration(
    prompt: String,
    targetFile: String?,
): String {
    val apiKey =
        resolvedApiKey(QuotaProviderType.ZAI, AccountCapability.IMAGE_GENERATION) {
            ZaiApiKeyStore.forAccount(it).loadBlocking()
        }
    if (apiKey.isNullOrBlank()) {
        return errorResult("Z.ai API key missing. Add a Z.ai API key in settings.")
    }
    return try {
        zaiImageClient.generateImage(apiKey, prompt, targetFile, projectBaseDirectory())
    } catch (exception: ZaiQuotaException) {
        exception.rethrowIfCancellation()
        errorResult(exception.message ?: "Z.ai image generation failed.")
    } catch (exception: Exception) {
        exception.rethrowIfCancellation()
        errorResult(exception.message ?: "Z.ai image generation failed.")
    }
}

internal suspend fun SubscriptionOperations.mistralImageGeneration(
    prompt: String,
    targetFile: String?,
): String {
    val apiKey =
        resolvedApiKey(QuotaProviderType.MISTRAL, AccountCapability.IMAGE_GENERATION) {
            MistralApiKeyStore.forAccount(it).loadBlocking()
        }
    if (apiKey.isNullOrBlank()) {
        return errorResult("Mistral API key missing. Add a Mistral API key in settings.")
    }
    return try {
        mistralImageClient.generateImage(apiKey, prompt, targetFile, projectBaseDirectory())
    } catch (exception: MistralQuotaException) {
        exception.rethrowIfCancellation()
        errorResult(exception.message ?: "Mistral image generation failed.")
    } catch (exception: Exception) {
        exception.rethrowIfCancellation()
        errorResult(exception.message ?: "Mistral image generation failed.")
    }
}
