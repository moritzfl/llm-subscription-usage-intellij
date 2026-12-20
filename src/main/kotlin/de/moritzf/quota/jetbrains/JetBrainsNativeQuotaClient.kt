package de.moritzf.quota.jetbrains

import de.moritzf.quota.shared.JsonSupport
import de.moritzf.quota.shared.RawResponseRedactor
import de.moritzf.quota.shared.auth.OAuthCredentials
import de.moritzf.quota.shared.auth.OAuthUrlCodec
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

data class JetBrainsAccessSource(
    val key: String,
    val name: String,
    val licenseId: String? = null,
    val workspaceId: String? = null,
    val organizationId: String? = null,
)

data class JetBrainsAccessSources(val sources: List<JetBrainsAccessSource>, val rawJson: String)

/**
 * Independent JetBrains Account login. These quota endpoints and Junie's OAuth client are not a
 * documented third-party API; never obtain a license or access another application's credentials.
 */
class JetBrainsNativeQuotaClient(
    private val httpClient: HttpClient = HttpClient.newHttpClient(),
    private val tokenUri: URI = URI("https://oauth.account.jetbrains.com/oauth2/token"),
    private val cloudUri: URI = URI("https://api.jetbrains.cloud"),
    private val aiUri: URI = URI("https://api.jetbrains.ai"),
) {
    fun listSources(credentials: OAuthCredentials): JetBrainsAccessSources {
        val refresh = credentials.refreshToken.requireCredential()
        val token = switchAudience(refresh, "jcp-user-management")
        val response =
            request(
                HttpRequest.newBuilder()
                    .uri(cloudUri.resolve("/user-management/api/ai-access-options"))
                    .timeout(Duration.ofSeconds(30))
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/json")
                    .GET()
                    .build(),
                "access sources",
            )
        val root = response.objectOrError("access sources")
        val options =
            root["aiAccessOptions"] as? JsonArray
                ?: throw JetBrainsQuotaException(
                    "JetBrains AI returned no access source list.",
                    200,
                    response,
                )
        val sources =
            options
                .mapNotNull { item ->
                    val option = item as? JsonObject ?: return@mapNotNull null
                    if ((option["aiAccessEnabled"] as? JsonPrimitive)?.booleanOrNull != true)
                        return@mapNotNull null
                    val type = option.text("type")
                    val workspace = option.text("workspaceId")
                    val organization = option.text("orgId")
                    val license = option.text("licenseId")
                    when {
                        type.equals("workspace", ignoreCase = true) && workspace != null ->
                            JetBrainsAccessSource(
                                key = "workspace:$workspace",
                                name =
                                    option.text("workspaceName")
                                        ?: option.text("orgName")
                                        ?: "Workspace",
                                workspaceId = workspace,
                                organizationId = organization,
                            )
                        license != null ->
                            JetBrainsAccessSource(
                                key = "license:$license",
                                name = option.text("name") ?: "License",
                                licenseId = license,
                            )
                        else -> null
                    }
                }
                .distinctBy { it.key }
        return JetBrainsAccessSources(sources, response)
    }

    fun fetchQuota(credentials: OAuthCredentials, selectedSource: String?): JetBrainsQuota {
        val options = listSources(credentials)
        val source =
            if (selectedSource.isNullOrBlank()) {
                options.sources.singleOrNull()
                    ?: throw JetBrainsQuotaException(
                        if (options.sources.isEmpty())
                            "No enabled JetBrains AI access source found."
                        else "Select a JetBrains AI license or workspace in settings.",
                        200,
                        options.rawJson,
                    )
            } else {
                options.sources.firstOrNull { it.key == selectedSource }
                    ?: throw JetBrainsQuotaException(
                        "The selected JetBrains AI access source is no longer available.",
                        200,
                        options.rawJson,
                    )
            }
        val headers =
            if (source.licenseId != null) {
                val idToken = credentials.idToken.requireCredential()
                val body =
                    JsonObject(mapOf("licenseId" to JsonPrimitive(source.licenseId))).toString()
                val tokenResponse =
                    sensitiveRequest(
                        post(
                            aiUri.resolve("/auth/jetbrains-jwt/provide-access/license/v2"),
                            body,
                            mapOf("Authorization" to "Bearer $idToken"),
                        ),
                        "license access",
                        JetBrainsQuotaException.Credential.ID_TOKEN,
                    )
                val token =
                    tokenResponse.sensitiveObject("license access").text("token")
                        ?: throw JetBrainsQuotaException(
                            "JetBrains AI did not return license access.",
                        )
                mapOf(
                    "Grazie-Authenticate-JWT" to token,
                    "Grazie-Agent" to """{"name":"llm-subscription-usage","version":"1"}""",
                )
            } else {
                val refresh = credentials.refreshToken.requireCredential()
                val organizationToken = switchAudience(refresh, "org-service")
                val organizations =
                    sensitiveRequest(
                        HttpRequest.newBuilder()
                            .uri(cloudUri.resolve("/org/orgsuserinfo"))
                            .timeout(Duration.ofSeconds(30))
                            .header("Authorization", "Bearer $organizationToken")
                            .GET()
                            .build(),
                        "organization access",
                    )
                val signedOrganizations =
                    JWT.find(organizations)?.value
                        ?: throw JetBrainsQuotaException(
                            "JetBrains AI did not return organization access.",
                        )
                val scope = buildMap {
                    source.organizationId?.let { put("org_id", it) }
                    put("workspace_id", requireNotNull(source.workspaceId))
                    put("orgs_user_info", signedOrganizations)
                }
                val token =
                    try {
                        switchAudience(refresh, "ai-access", scope)
                    } catch (exception: JetBrainsQuotaException) {
                        if (
                            exception.statusCode !in listOf(400, 403) ||
                                exception.rejectedCredential != null ||
                                source.organizationId == null
                        )
                            throw exception
                        switchAudience(refresh, "ai-access", scope - "org_id")
                    }
                mapOf("Authorization" to "Bearer $token")
            }
        val license = source.licenseId != null
        val quotaRequest =
            if (license) post(aiUri.resolve("/user/v5/quota/get"), "{}", headers)
            else get(aiUri.resolve("/quota/api/quota/get"), headers)
        val quota = request(quotaRequest, "quota")
        val quotaElement = quota.objectOrError("quota")
        val refillRequest =
            if (license) post(aiUri.resolve("/user/v5/quota/metadata/refill"), "{}", headers)
            else get(aiUri.resolve("/quota/api/quota/refill"), headers)
        var warning: String? = null
        val refill =
            try {
                request(refillRequest, "refill")
            } catch (exception: JetBrainsQuotaException) {
                if (exception.statusCode == 429) {
                    val error =
                        buildMap<String, JsonElement> {
                            put("message", JsonPrimitive(exception.message.orEmpty()))
                            exception.rawBody?.let { body ->
                                val parsed = runCatching {
                                    JsonSupport.json.parseToJsonElement(body)
                                }
                                    .getOrNull()
                                put(
                                    if (parsed == null) "diagnostic" else "response",
                                    parsed ?: JsonPrimitive(body),
                                )
                            }
                        }
                    val raw =
                        JsonObject(
                                mapOf(
                                    "access_options" to
                                        JsonSupport.json.parseToJsonElement(options.rawJson),
                                    "quota" to quotaElement,
                                    "refill_error" to JsonObject(error),
                                ),
                            )
                            .toString()
                    throw JetBrainsQuotaException(exception.message.orEmpty(), 429, raw, exception)
                }
                warning = exception.message
                exception.rawBody
            }
        val refillElement = refill?.let {
            runCatching { JsonSupport.json.parseToJsonElement(it) }.getOrNull()
        }
        if (refill != null && refillElement == null) warning = "JetBrains AI refill is not JSON."
        val sections =
            buildMap<String, JsonElement> {
                put("access_options", JsonSupport.json.parseToJsonElement(options.rawJson))
                put("quota", quotaElement)
                if (warning == null && refillElement != null) put("refill", refillElement)
                if (warning != null) {
                    put(
                        "refill_error",
                        JsonObject(
                            buildMap {
                                put("message", JsonPrimitive(warning))
                                if (refillElement != null) put("response", refillElement)
                                else if (refill != null)
                                    put(
                                        "diagnostic",
                                        JsonPrimitive(RawResponseRedactor.redactText(refill)),
                                    )
                            },
                        ),
                    )
                }
            }
        val raw = JsonObject(sections).toString()
        return parseJetBrainsNativeQuota(
                quota,
                if (warning == null) refill else null,
                source.name,
                raw,
            )
            .copy(warnings = listOfNotNull(warning))
            .also { it.rawJson = raw }
    }

    private fun switchAudience(
        refreshToken: String,
        audience: String,
        scope: Map<String, String> = emptyMap(),
    ): String {
        val body =
            OAuthUrlCodec.formEncode(
                linkedMapOf(
                        "grant_type" to "switch_audience",
                        "refresh_token" to refreshToken,
                        "audience" to audience,
                        "client_id" to "junie-cli",
                    )
                    .apply { putAll(scope) },
            )
        val response =
            sensitiveRequest(
                HttpRequest.newBuilder()
                    .uri(tokenUri)
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build(),
                "account access",
                JetBrainsQuotaException.Credential.REFRESH_TOKEN,
            )
        return response.sensitiveObject("account access").text("access_token")
            ?: throw JetBrainsQuotaException("JetBrains AI did not return account access.")
    }

    private fun request(
        request: HttpRequest,
        label: String,
        redactBody: Boolean = true,
        credential: JetBrainsQuotaException.Credential? = null,
    ): String {
        val response =
            try {
                httpClient.send(request, HttpResponse.BodyHandlers.ofString())
            } catch (exception: IOException) {
                throw JetBrainsQuotaException(
                    "JetBrains AI $label request failed.",
                    cause = exception,
                )
            }
        val body =
            if (redactBody) {
                val credentials =
                    listOf("Authorization", "Grazie-Authenticate-JWT")
                        .mapNotNull { request.headers().firstValue(it).orElse(null) }
                        .map { it.removePrefix("Bearer ") }
                credentials.fold(RawResponseRedactor.redactText(response.body())) { text, secret ->
                    RawResponseRedactor.redactText(text, secret)
                }
            } else response.body()
        if (response.statusCode() !in 200..299) {
            val invalidGrant =
                credential == JetBrainsQuotaException.Credential.REFRESH_TOKEN &&
                    response.statusCode() == 400 &&
                    runCatching { body.sensitiveObject(label).text("error") }.getOrNull() ==
                        "invalid_grant"
            throw JetBrainsQuotaException(
                "JetBrains AI $label request failed (HTTP ${response.statusCode()}).",
                response.statusCode(),
                if (redactBody) body else null,
                rejectedCredential =
                    credential.takeIf { response.statusCode() == 401 || invalidGrant },
            )
        }
        return body
    }

    /** Auth responses may contain credentials, so they are never retained in diagnostics. */
    private fun sensitiveRequest(
        request: HttpRequest,
        label: String,
        credential: JetBrainsQuotaException.Credential? = null,
    ): String = request(request, label, redactBody = false, credential = credential)

    private fun post(uri: URI, body: String, headers: Map<String, String>): HttpRequest =
        HttpRequest.newBuilder()
            .uri(uri)
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()

    private fun get(uri: URI, headers: Map<String, String>): HttpRequest =
        HttpRequest.newBuilder()
            .uri(uri)
            .timeout(Duration.ofSeconds(30))
            .header("Accept", "application/json")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .GET()
            .build()

    private fun String.objectOrError(label: String): JsonObject =
        runCatching { JsonSupport.json.parseToJsonElement(this) as? JsonObject }.getOrNull()
            ?: throw JetBrainsQuotaException("JetBrains AI $label response is not JSON.", 200, this)

    private fun String.sensitiveObject(label: String): JsonObject =
        runCatching { JsonSupport.json.parseToJsonElement(this) as? JsonObject }.getOrNull()
            ?: throw JetBrainsQuotaException("JetBrains AI $label response is not JSON.")

    private fun String?.requireCredential(): String =
        this?.takeIf { it.isNotBlank() }
            ?: throw JetBrainsQuotaException("Log in to JetBrains AI from plugin settings.")

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private companion object {
        val JWT = Regex("[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]+")
    }
}
