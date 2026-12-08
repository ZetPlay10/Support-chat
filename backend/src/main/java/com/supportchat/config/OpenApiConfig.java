package com.supportchat.config;

import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;

// Documentatia OpenAPI: specificatia JSON la /v3/api-docs, Swagger UI la /swagger-ui.html.
// Schema "bearerAuth" se aplica implicit tuturor endpoint-urilor; cele publice
// (login, register) o anuleaza cu @SecurityRequirements() gol.
// In Swagger UI: POST /api/auth/login -> copiezi accessToken -> butonul "Authorize".
@Configuration
@OpenAPIDefinition(
		info = @Info(
				title = "Support Chat API",
				version = "v1",
				description = "API REST pentru aplicatia de suport prin chat (utilizatori, agenti, conversatii, mesaje)."),
		security = @SecurityRequirement(name = OpenApiConfig.BEARER))
@SecurityScheme(
		name = OpenApiConfig.BEARER,
		type = SecuritySchemeType.HTTP,
		scheme = "bearer",
		bearerFormat = "JWT",
		description = "Token-ul primit la POST /api/auth/login (fara prefixul \"Bearer \")")
public class OpenApiConfig {

	public static final String BEARER = "bearerAuth";
}
