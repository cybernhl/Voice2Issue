package com.cybernhl.voice2issue

/**
 * Token / repo / 上次 issue 的儲存介面。
 * Android 實作見 app/androidApp 的 AndroidTokenStorage（Keystore AES-GCM 加密 token）。
 * common 預設實作只放記憶體，給 desktop / 測試用。
 */
interface TokenStorage {
    fun getToken(): String
    fun saveToken(token: String)
    fun getRepo(): String
    fun saveRepo(repo: String)
    fun getLastIssueNumber(): Int? = null
    fun getLastIssueUrl(): String? = null
    fun saveLastIssue(number: Int?, url: String?) {}
    /** muse-signin-book 名冊快取（離線時用上次抓到的清單）。 */
    fun getCachedMuseIds(): List<String> = emptyList()
    fun saveCachedMuseIds(ids: List<String>) {}
    fun getSelectedAssignee(): String? = null
    fun saveSelectedAssignee(id: String) {}
}

class InMemoryTokenStorage(
    private var token: String = "",
    private var repo: String = DEFAULT_REPO
) : TokenStorage {
    private var lastIssueNumber: Int? = null
    private var lastIssueUrl: String? = null
    private var cachedMuseIds: List<String> = emptyList()
    private var selectedAssignee: String? = null

    override fun getToken(): String = token
    override fun saveToken(token: String) {
        this.token = token.trim()
    }

    override fun getRepo(): String = repo
    override fun saveRepo(repo: String) {
        this.repo = repo.trim()
    }

    override fun getLastIssueNumber(): Int? = lastIssueNumber
    override fun getLastIssueUrl(): String? = lastIssueUrl
    override fun saveLastIssue(number: Int?, url: String?) {
        lastIssueNumber = number
        lastIssueUrl = url
    }

    override fun getCachedMuseIds(): List<String> = cachedMuseIds
    override fun saveCachedMuseIds(ids: List<String>) { cachedMuseIds = ids }
    override fun getSelectedAssignee(): String? = selectedAssignee
    override fun saveSelectedAssignee(id: String) { selectedAssignee = id }
}
