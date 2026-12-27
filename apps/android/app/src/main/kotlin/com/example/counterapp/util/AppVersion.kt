package com.example.counterapp.util

import com.example.counterapp.BuildConfig

object AppVersion {
    val versionName: String
        get() = BuildConfig.VERSION_NAME

    val display: String by lazy {
        format(sha = BuildConfig.APP_GIT_SHA, branch = BuildConfig.APP_GIT_BRANCH)
    }

    val fullDisplay: String by lazy {
        "v$versionName ($display)"
    }

    fun format(sha: String?, branch: String?): String {
        val cleanSha = sha?.trim().orEmpty()
        if (cleanSha.isEmpty()) return "unknown"
        val shortSha = cleanSha.take(8)
        val cleanBranch = branch?.trim().orEmpty()
        return if (cleanBranch.isNotEmpty() && cleanBranch != "main" && cleanBranch != "HEAD") {
            "$cleanBranch@$shortSha"
        } else {
            shortSha
        }
    }
}
