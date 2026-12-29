package com.one.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BackendConfigValidationTest {
    @Test
    fun `accepts an HTTPS backend URL without embedded credentials`() {
        assertNull(
            BackendConfig(
                baseUrl = "https://api.example.com",
                model = "gpt-4.1-mini",
            ).validationError(),
        )
    }

    @Test
    fun `rejects HTTP endpoints so API traffic cannot be sent in clear text`() {
        assertEquals(
            "The backend URL must use HTTPS and include a host.",
            BackendConfig(baseUrl = "http://api.example.com", model = "model").validationError(),
        )
    }

    @Test
    fun `rejects URLs containing credentials`() {
        assertEquals(
            "The backend URL must not contain credentials, a query, or a fragment.",
            BackendConfig(
                baseUrl = "https://user:password@api.example.com",
                model = "model",
            ).validationError(),
        )
    }

    @Test
    fun `requires a model name`() {
        assertEquals(
            "Enter a model name.",
            BackendConfig(baseUrl = "https://api.example.com").validationError(),
        )
    }

    @Test
    fun `rejects backend tokens with header-breaking whitespace`() {
        assertEquals(
            "The backend token must be printable ASCII without whitespace and at most 4096 characters.",
            BackendConfig(
                baseUrl = "https://api.example.com",
                model = "model",
                backendAccessToken = "token\ninjected-header",
            ).validationError(),
        )
    }
}
