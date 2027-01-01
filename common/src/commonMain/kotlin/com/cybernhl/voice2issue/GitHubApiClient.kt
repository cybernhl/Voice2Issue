package com.cybernhl.voice2issue

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

class GitHubApiClient(
    private val client: HttpClient = createDefaultHttpClient()
) {
    companion object {
        fun createDefaultHttpClient(): HttpClient {
            return HttpClient {
                install(ContentNegotiation) {
                    json(Json {
                        ignoreUnknownKeys = true
                        coerceInputValues = true
                        encodeDefaults = true
                    })
                }
            }
        }
    }

    suspend fun createIssue(
        repo: String,
        token: String,
        request: GitHubIssueRequest
    ): Result<GitHubIssueResponse> {
        return runCatching {
            val response = client.post("https://api.github.com/repos/$repo/issues") {
                header("Authorization", "Bearer $token")
                header("Accept", "application/vnd.github+json")
                contentType(ContentType.Application.Json)
                setBody(request)
            }
            if (!response.status.isSuccess()) {
                throw Exception("HTTP ${response.status.value}: ${response.body<String>()}")
            }
            response.body<GitHubIssueResponse>()
        }
    }

    suspend fun appendComment(
        repo: String,
        issueNumber: Int,
        token: String,
        request: GitHubCommentRequest
    ): Result<GitHubCommentResponse> {
        return runCatching {
            val response = client.post("https://api.github.com/repos/$repo/issues/$issueNumber/comments") {
                header("Authorization", "Bearer $token")
                header("Accept", "application/vnd.github+json")
                contentType(ContentType.Application.Json)
                setBody(request)
            }
            if (!response.status.isSuccess()) {
                throw Exception("HTTP ${response.status.value}: ${response.body<String>()}")
            }
            response.body<GitHubCommentResponse>()
        }
    }

    /**
     * 從 muse-signin-book 名冊抓指派 ID 清單：muses/<short-id>.md 的檔名。
     * 公開 repo，token 可空（有 token 時帶上，提高 rate limit）。
     */
    suspend fun fetchMuseIds(token: String = ""): Result<List<String>> {
        return runCatching {
            val response = client.get(
                "https://api.github.com/repos/cybernhl/muse-signin-book/contents/muses"
            ) {
                if (token.isNotBlank()) header("Authorization", "Bearer $token")
                header("Accept", "application/vnd.github+json")
            }
            if (!response.status.isSuccess()) {
                throw Exception("HTTP ${response.status.value}: ${response.body<String>()}")
            }
            val idPattern = Regex("^[0-9a-f]{7}$")
            response.body<List<GitHubContentItem>>()
                .filter { it.type == "file" && it.name.endsWith(".md") }
                .map { it.name.removeSuffix(".md") }
                .filter { idPattern.matches(it) }
                .distinct()
                .sorted()
        }
    }

    suspend fun searchExistingIssue(
        repo: String,
        token: String,
        clientUuid: String
    ): Result<GitHubIssueResponse?> {
        return runCatching {
            val query = "repo:$repo \"$clientUuid\""
            val response = client.get("https://api.github.com/search/issues") {
                header("Authorization", "Bearer $token")
                header("Accept", "application/vnd.github+json")
                url {
                    parameters.append("q", query)
                }
            }
            if (!response.status.isSuccess()) {
                throw Exception("HTTP ${response.status.value}: ${response.body<String>()}")
            }
            val searchResult = response.body<GitHubSearchResponse>()
            searchResult.items.firstOrNull()
        }
    }
}
