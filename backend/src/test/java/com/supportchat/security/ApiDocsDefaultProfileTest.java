package com.supportchat.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

// Fara profilul "dev" documentatia OpenAPI e oprita, iar caile ei cer token (401)
@SpringBootTest
@AutoConfigureMockMvc
class ApiDocsDefaultProfileTest {

	@Autowired
	MockMvc mvc;

	@Test
	void documentatiaCereTokenFaraProfilulDev() throws Exception {
		for (String path : new String[] { "/v3/api-docs", "/v3/api-docs.yaml", "/swagger-ui.html" }) {
			mvc.perform(get(path)).andExpect(status().isUnauthorized());
		}
	}
}
