package de.moritzf.proxy.subscription

class SubscriptionModelCatalog(private val providers: List<SubscriptionProxyProvider>) {
    private val providersById = providers.associateBy { it.id }
    private val modelsByLocalId: Map<String, SubscriptionProxyModel>
    val models: List<SubscriptionProxyModel>

    init {
        val collected =
            providers
                .filter { it.isConfigured() }
                .flatMap { provider -> provider.models().map { it.withKnownReasoningLevels() } }
        val duplicates = collected.groupBy { it.localId }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) {
            "Duplicate advertised proxy model IDs: ${duplicates.sorted().joinToString(", ")}"
        }
        models = collected
        modelsByLocalId = models.associateBy { it.localId }
    }

    fun resolve(localId: String?, route: SubscriptionProxyRoute): SubscriptionProxyModel? {
        val requested = localId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return modelsByLocalId[requested]
            ?: providers
                .asSequence()
                .filter { it.isConfigured() }
                .firstNotNullOfOrNull { it.fallbackModel(requested, route) }
                ?.withKnownReasoningLevels()
    }

    fun providerFor(model: SubscriptionProxyModel): SubscriptionProxyProvider? {
        return providersById[model.providerId]?.takeIf { it.isConfigured() }
    }

    fun configuredProviderIds(): Set<String> {
        return providers.filter { it.isConfigured() }.map { it.id }.toSet()
    }

    /** Native completion routes are upstream capabilities for the editor only. */
    internal fun proxyModels(): List<SubscriptionProxyModel> = models.mapNotNull { model ->
        val routes = model.supportedRoutes.intersect(PROXY_ROUTES)
        when {
            routes.isEmpty() -> null
            routes == model.supportedRoutes -> model
            else -> model.copy(supportedRoutes = routes)
        }
    }

    fun defaultModel(route: SubscriptionProxyRoute): SubscriptionProxyModel? {
        val routeModels = models.filter { route in it.supportedRoutes }
        return routeModels.firstOrNull { it.isDefault } ?: routeModels.maxByOrNull { it.localId }
    }

    companion object {
        internal val PROXY_ROUTES =
            setOf(
                SubscriptionProxyRoute.CHAT_COMPLETIONS,
                SubscriptionProxyRoute.RESPONSES,
                SubscriptionProxyRoute.ANTHROPIC_MESSAGES,
            )
    }
}
