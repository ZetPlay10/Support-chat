package com.supportchat.controller;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.supportchat.dto.LoginRequest;
import com.supportchat.dto.RegisterRequest;
import com.supportchat.dto.TokenResponse;
import com.supportchat.dto.UserDto;
import com.supportchat.security.TokenService;
import com.supportchat.security.UserPrincipal;
import com.supportchat.service.AuthService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@Tag(name = "Autentificare", description = "Inregistrare, login (JWT) si utilizatorul curent")
@RestController
@RequestMapping("/api/auth")
public class AuthController {

	private final AuthService auth;
	private final AuthenticationManager authenticationManager;
	private final TokenService tokens;

	public AuthController(AuthService auth, AuthenticationManager authenticationManager, TokenService tokens) {
		this.auth = auth;
		this.authenticationManager = authenticationManager;
		this.tokens = tokens;
	}

	// POST /api/auth/register  {username, email, password, displayName}
	@Operation(summary = "Inregistreaza un utilizator nou (rol USER)")
	@SecurityRequirements // public, fara token
	@PostMapping("/register")
	@ResponseStatus(HttpStatus.CREATED)
	public UserDto register(@Valid @RequestBody RegisterRequest request) {
		return auth.register(request);
	}

	// POST /api/auth/login  {username, password}  ->  {accessToken, tokenType, expiresIn, user}
	@Operation(summary = "Login: intoarce token-ul JWT si utilizatorul")
	@SecurityRequirements // public, fara token
	@PostMapping("/login")
	public TokenResponse login(@Valid @RequestBody LoginRequest request) {
		// DbUserDetailsService incarca utilizatorul, BCrypt compara parola
		Authentication authentication = authenticationManager.authenticate(
				UsernamePasswordAuthenticationToken.unauthenticated(request.username(), request.password()));
		UserPrincipal user = (UserPrincipal) authentication.getPrincipal();
		return new TokenResponse(tokens.generate(user), "Bearer", tokens.validitySeconds(), auth.me(user.getId()));
	}

	// GET /api/auth/me — utilizatorul curent (React il foloseste ca sa verifice login-ul)
	@Operation(summary = "Utilizatorul autentificat curent")
	@GetMapping("/me")
	public UserDto me(@AuthenticationPrincipal UserPrincipal user) {
		return auth.me(user.getId());
	}
}
