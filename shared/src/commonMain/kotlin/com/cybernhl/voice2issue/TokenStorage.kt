package com.cybernhl.voice2issue

interface TokenStorage {
    fun getToken(): String
    fun saveToken(token: String)
    fun getRepo(): String
    fun saveRepo(repo: String)
}

class InMemoryTokenStorage(
    private var token: String = "",
    private var repo: String = DEFAULT_REPO
) : TokenStorage {
    override fun getToken(): String = token
    override fun saveToken(token: String) {
        this.token = token.trim()
    }

    override fun getRepo(): String = repo
    override fun saveRepo(repo: String) {
        this.repo = repo.trim()
    }
}
