package com.hfcaller

internal data class AccountSession(
    val id: String,
    val current: Boolean,
    val accessExpiresInSeconds: Long,
    val refreshExpiresInSeconds: Long
)

internal data class AccountSessionPage(val sessions: List<AccountSession>, val nextAfter: String?)

internal object AccountSessionInventoryPolicy {
    const val PAGE_SIZE = 20
    private val idPattern = Regex("[0-9a-f]{32}")
    fun validId(value: String) = idPattern.matches(value)

    fun validate(after: String, page: AccountSessionPage): AccountSessionPage {
        require(after.isEmpty() || validId(after))
        require(page.sessions.size <= PAGE_SIZE)
        val ids = page.sessions.map { it.id }
        require(ids == ids.sorted().distinct() && ids.all { validId(it) && it > after })
        require(page.sessions.count { it.current } <= 1)
        page.sessions.forEach {
            require(it.accessExpiresInSeconds in 0L..3600L)
            require(it.refreshExpiresInSeconds in 1L..2592000L)
            require(it.accessExpiresInSeconds <= it.refreshExpiresInSeconds)
            require(!it.current || it.accessExpiresInSeconds > 0)
        }
        require(page.nextAfter == null ||
            (page.sessions.size == PAGE_SIZE && page.nextAfter == ids.last()))
        return page
    }

    fun canRevoke(session: AccountSession) = validId(session.id) && !session.current
}
