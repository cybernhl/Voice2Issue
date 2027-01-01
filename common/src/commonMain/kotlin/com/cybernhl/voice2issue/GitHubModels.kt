package com.cybernhl.voice2issue

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class GitHubIssueRequest(
    val title: String,
    val body: String,
    val labels: List<String>? = null,
    val assignees: List<String>? = null
)

@Serializable
data class GitHubCommentRequest(
    val body: String
)

@Serializable
data class GitHubIssueResponse(
    val number: Int,
    val id: Long = 0,
    @SerialName("html_url") val htmlUrl: String = "",
    val title: String? = null,
    val state: String? = null
)

@Serializable
data class GitHubCommentResponse(
    val id: Long = 0,
    @SerialName("html_url") val htmlUrl: String? = null,
    val body: String? = null
)

/** muse-signin-book 的 muses/ 目錄項目（contents API）。 */
@Serializable
data class GitHubContentItem(
    val name: String,
    val type: String = "file"
)

@Serializable
data class GitHubSearchResponse(
    @SerialName("total_count") val totalCount: Int = 0,
    val items: List<GitHubIssueResponse> = emptyList()
)
