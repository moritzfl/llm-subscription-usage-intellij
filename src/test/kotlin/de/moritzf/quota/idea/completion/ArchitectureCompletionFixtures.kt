package de.moritzf.quota.idea.completion

import de.moritzf.proxy.server.CompletionsHandler
import de.moritzf.proxy.subscription.SubscriptionModelCatalog
import de.moritzf.quota.mistral.proxy.MistralSubscriptionProxyProvider

internal object ArchitectureCompletionFixtures {
    class Http(val handler: CompletionsHandler)

    class Provider(val provider: MistralSubscriptionProxyProvider)

    class Valid(val catalog: SubscriptionModelCatalog)
}
