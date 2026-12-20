package de.moritzf.quota.minimax

class MiniMaxQuotaException(
    message: String,
    val statusCode: Int = 0,
    val rawBody: String? = null,
    cause: Throwable? = null,
) : RuntimeException(message, cause) {
    fun isRejectedKey(): Boolean = statusCode in KEY_REJECTIONS

    internal companion object {
        val KEY_REJECTIONS = setOf(401, 403, 1004, 2049)
    }
}
