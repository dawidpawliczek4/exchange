package com.dawidpawliczek.app.auth

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "Token pair of one session")
class AuthTokens(
    @field:Schema(description = "JWT sent as a bearer token on authenticated requests")
    val accessToken: String,
    @field:Schema(description = "Opaque token exchanged for a new pair when the access token expires")
    val refreshToken: String,
)
