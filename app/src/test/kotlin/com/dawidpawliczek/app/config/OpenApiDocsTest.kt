package com.dawidpawliczek.app.config

import com.dawidpawliczek.app.TestcontainersConfiguration
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.client.RestTestClient
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class OpenApiDocsTest {
    @Autowired
    lateinit var client: RestTestClient

    @Test
    fun `api docs - served without a token and describe the credentials endpoints`() {
        val docs =
            client
                .get()
                .uri("/v3/api-docs")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody(String::class.java)
                .returnResult()
                .responseBody

        assertNotNull(docs)
        assertTrue(docs.contains("/auth/credentials/register"))
        assertTrue(docs.contains("/auth/credentials/login"))
        assertTrue(docs.contains("bearerAuth"))
        assertFalse(docs.contains("normalizedEmail"))
        listOf("command-controller", "account-controller", "candle-controller", "order-book-controller").forEach {
            assertFalse(docs.contains(it))
        }
    }

    @Test
    fun `swagger ui - served without a token`() {
        client
            .get()
            .uri("/swagger-ui/index.html")
            .exchange()
            .expectStatus()
            .isOk
    }
}
