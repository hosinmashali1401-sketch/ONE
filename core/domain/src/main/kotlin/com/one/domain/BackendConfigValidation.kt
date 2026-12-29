package com.one.domain

import java.net.URI
import java.net.URISyntaxException

fun BackendConfig.validationError(): String? {
    if (model.isBlank()) return "Enter a model name."
    if (backendAccessToken.length > MAX_TOKEN_LENGTH ||
        backendAccessToken.any { it.isWhitespace() || it.code !in MIN_TOKEN_CHAR..MAX_TOKEN_CHAR }
    ) {
        return "The backend token must be printable ASCII without whitespace and at most 4096 characters."
    }

    val uri = try {
        URI(baseUrl.trim())
    } catch (_: URISyntaxException) {
        return "Enter a valid HTTPS backend URL."
    }

    if (uri.scheme != "https" || uri.host.isNullOrBlank()) {
        return "The backend URL must use HTTPS and include a host."
    }
    if (uri.userInfo != null || uri.query != null || uri.fragment != null) {
        return "The backend URL must not contain credentials, a query, or a fragment."
    }
    return null
}

private const val MAX_TOKEN_LENGTH = 4096
private const val MIN_TOKEN_CHAR = 0x21
private const val MAX_TOKEN_CHAR = 0x7E
