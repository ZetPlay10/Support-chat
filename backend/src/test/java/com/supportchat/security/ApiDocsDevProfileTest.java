package com.supportchat.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

// Cu profilul "dev" documentatia e publica, dar endpoint-urile documentate raman protejate
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class ApiDocsDevProfileTest {

	@Autowired
	MockMvc mvc;

	@Test
	void specificatiaEPublica() throws Exception {
		mvc.perform(get("/v3/api-docs"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.info.title").value("Support Chat API"));
		mvc.perform(get("/v3/api-docs.yaml")).andExpect(status().isOk());
		mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isOk());
	}

	@Test
	void swaggerUiEPublic() throws Exception {
		mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
		mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
	}

	@Test
	void erorileApartInSpecificatie() throws Exception {
		mvc.perform(get("/v3/api-docs"))
				.andExpect(jsonPath("$.paths['/api/conversations/{id}/messages'].post.responses['403']").exists())
				.andExpect(jsonPath("$.paths['/api/conversations/{id}/messages'].post.responses['404']").exists());
	}

	@Test
	void apiulRamaneProtejat() throws Exception {
		mvc.perform(get("/api/conversations")).andExpect(status().isUnauthorized());
	}
}
