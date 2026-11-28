package com.dawidpawliczek.app.auth.session

import com.dawidpawliczek.app.auth.AuthTokens
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirements
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/auth/session")
@Tag(name = "Session", description = "Renewal and termination of a session through its refresh token")
@SecurityRequirements
class SessionController(
    private val sessionService: SessionService,
) {
    @Schema(description = "Refresh token identifying the session")
    data class RefreshRequest(
        @field:Schema(description = "Refresh token from the most recent token pair of the session")
        val refreshToken: String,
    )

    @PostMapping("/refresh")
    @Operation(
        summary = "Exchange a refresh token for a new token pair",
        description = "Issues a new access and refresh token. The presented refresh token stops working.",
    )
    @ApiResponse(responseCode = "200", description = "New access and refresh tokens issued")
    @ApiResponse(
        responseCode = "400",
        description = "Request body missing or unreadable",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    @ApiResponse(
        responseCode = "401",
        description = "Refresh token unknown, already used or expired",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    fun refresh(
        @RequestBody request: RefreshRequest,
    ): AuthTokens = sessionService.refresh(request.refreshToken)

    @PostMapping("/logout")
    @Operation(
        summary = "End a session",
        description = "Invalidates the refresh token of one session. Other sessions of the user stay open; an unknown token is ignored.",
    )
    @ApiResponse(responseCode = "200", description = "Session ended, or the token matched no session", content = [Content()])
    @ApiResponse(
        responseCode = "400",
        description = "Request body missing or unreadable",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    fun logout(
        @RequestBody request: RefreshRequest,
    ): Unit = sessionService.logout(request.refreshToken)
}
