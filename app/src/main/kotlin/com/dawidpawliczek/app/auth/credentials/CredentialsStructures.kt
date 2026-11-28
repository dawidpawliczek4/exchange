package com.dawidpawliczek.app.auth.credentials

import com.dawidpawliczek.app.auth.exception.AuthValidationCodes
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

@Schema(description = "Email and password of the user to create")
data class CredentialsRegisterRequest(
    @field:NotBlank(AuthValidationCodes.EMAIL_REQUIRED)
    @field:Email(AuthValidationCodes.EMAIL_INVALID)
    @field:Schema(description = "Login email; case and surrounding whitespace are ignored", example = "trader@example.com")
    val email: String,
    @field:NotBlank(AuthValidationCodes.PASSWORD_REQUIRED)
    @field:Size(AuthValidationCodes.PASSWORD_LENGTH_INVALID, min = 8, max = 72)
    @field:Schema(description = "Password, 8 to 72 characters", example = "correct-horse-battery")
    val password: String,
) {
    @get:Schema(hidden = true)
    val normalizedEmail: String
        get() = email.lowercase().trim()
}

@Schema(description = "Email and password of an existing user")
data class CredentialsLoginRequest(
    @field:NotBlank(AuthValidationCodes.EMAIL_REQUIRED)
    @field:Email(AuthValidationCodes.EMAIL_INVALID)
    @field:Schema(description = "Login email; case and surrounding whitespace are ignored", example = "trader@example.com")
    val email: String,
    @field:NotBlank(AuthValidationCodes.PASSWORD_REQUIRED)
    @field:Schema(description = "Password", example = "correct-horse-battery")
    val password: String,
) {
    @get:Schema(hidden = true)
    val normalizedEmail: String
        get() = email.lowercase().trim()
}
