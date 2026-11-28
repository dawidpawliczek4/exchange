package com.dawidpawliczek.app.config

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.media.Content
import io.swagger.v3.oas.models.media.MediaType
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springdoc.core.customizers.OperationCustomizer
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE

@Configuration
@ConditionalOnProperty("exchange.api-docs.enabled")
class OpenApiConfig {
    @Bean
    fun openApi(): OpenAPI =
        OpenAPI()
            .info(
                Info()
                    .title("Exchange gateway API")
                    .description("Authentication, order entry, market data and account views of the exchange.")
                    .version("v1"),
            ).components(
                Components().addSecuritySchemes(
                    BEARER_AUTH,
                    SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT"),
                ),
            ).addSecurityItem(SecurityRequirement().addList(BEARER_AUTH))

    @Bean
    fun unauthorizedResponse(): OperationCustomizer =
        OperationCustomizer { operation, _ ->
            val public = operation.security?.isEmpty() == true
            if (!public) {
                operation.responses.addApiResponse(
                    "401",
                    ApiResponse()
                        .description("Access token missing, invalid or expired")
                        .content(
                            Content().addMediaType(
                                APPLICATION_PROBLEM_JSON_VALUE,
                                MediaType().schema(Schema<Any>().`$ref`("#/components/schemas/ProblemDetail")),
                            ),
                        ),
                )
            }
            operation
        }

    companion object {
        const val BEARER_AUTH = "bearerAuth"
    }
}
