package com.dawidpawliczek.app.auth.credentials

import com.dawidpawliczek.app.auth.AuthTokens
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.security.SecurityRequirements
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/auth/credentials")
@Tag(name = "Credentials", description = "Registration and login with an email and a password")
@SecurityRequirements
class CredentialsController(
    private val credentialsService: CredentialsService,
) {
    @PostMapping("/register")
    @Operation(
        summary = "Register a new user",
        description = "Creates a user with the given email and password and opens a session for them.",
    )
    @ApiResponse(responseCode = "200", description = "User created; access and refresh tokens issued")
    @ApiResponse(
        responseCode = "400",
        description = "Email or password fails validation; the errors property lists each rejected field",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    @ApiResponse(
        responseCode = "409",
        description = "Email already taken",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    fun register(
        @Valid @RequestBody request: CredentialsRegisterRequest,
    ): AuthTokens = credentialsService.register(request)

    @PostMapping("/login")
    @Operation(
        summary = "Log in with email and password",
        description = "Opens a new session for an existing user.",
    )
    @ApiResponse(responseCode = "200", description = "Credentials accepted; access and refresh tokens issued")
    @ApiResponse(
        responseCode = "400",
        description = "Email or password fails validation; the errors property lists each rejected field",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    @ApiResponse(
        responseCode = "401",
        description = "Unknown email or wrong password",
        content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemDetail::class))],
    )
    fun login(
        @Valid @RequestBody request: CredentialsLoginRequest,
    ): AuthTokens = credentialsService.login(request)
}
