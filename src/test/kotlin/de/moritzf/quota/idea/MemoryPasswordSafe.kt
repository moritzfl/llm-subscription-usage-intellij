package de.moritzf.quota.idea

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.ide.passwordSafe.PasswordSafe
import java.util.concurrent.ConcurrentHashMap

internal class MemoryPasswordSafe : PasswordSafe() {
    private val values = ConcurrentHashMap<CredentialAttributes, Credentials>()
    @Volatile var beforeRead: () -> Unit = {}
    override var isRememberPasswordByDefault = false
    override val isMemoryOnly = true

    override fun get(attributes: CredentialAttributes): Credentials? {
        beforeRead()
        return values[attributes]
    }

    override fun set(attributes: CredentialAttributes, credentials: Credentials?) {
        if (credentials == null) values.remove(attributes) else values[attributes] = credentials
    }

    override fun set(
        attributes: CredentialAttributes,
        credentials: Credentials?,
        memoryOnly: Boolean,
    ) = set(attributes, credentials)

    override fun isPasswordStoredOnlyInMemory(
        attributes: CredentialAttributes,
        credentials: Credentials,
    ) = true
}
