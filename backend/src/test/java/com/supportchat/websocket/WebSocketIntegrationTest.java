package com.supportchat.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.ConnectionLostException;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.supportchat.model.Role;
import com.supportchat.model.User;
import com.supportchat.repository.UserRepository;
import com.supportchat.security.TokenService;
import com.supportchat.security.UserPrincipal;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// Server pornit pe un port real, clienti STOMP adevarati (ca browserul), token-uri reale.
// Nu putem folosi @Transactional (serverul ruleaza pe alte fire si face commit), deci fiecare test
// isi creeaza utilizatori cu nume unice, iar la final inchidem conversatiile create.
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class WebSocketIntegrationTest {

	static final Duration WAIT = Duration.ofSeconds(5);
	static final Duration QUIET = Duration.ofMillis(700); // cat asteptam ca sa fim siguri ca NU vine nimic

	@LocalServerPort
	int port;

	@Autowired
	JsonMapper json;

	@Autowired
	UserRepository userRepository;

	@Autowired
	PasswordEncoder passwordEncoder;

	@Autowired
	JwtEncoder jwtEncoder;

	final HttpClient http = HttpClient.newHttpClient();
	WebSocketStompClient stomp;
	final List<StompSession> sessions = new ArrayList<>();
	final Map<Long, String> openConversations = new LinkedHashMap<>(); // id -> token-ul clientului

	record Account(Long id, String username, String token) {
	}

	@BeforeEach
	void setUp() {
		stomp = new WebSocketStompClient(new StandardWebSocketClient());
		stomp.setMessageConverter(new JacksonJsonMessageConverter(json));
	}

	@AfterEach
	void tearDown() throws Exception {
		sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
		for (var c : openConversations.entrySet()) {
			rest("POST", "/api/conversations/" + c.getKey() + "/close", c.getValue(), null); // 409 daca e deja
		}
	}

	// ---------- teste ----------

	@Test
	void mesajulAjungeLaAbonatiSiESalvatInIstoric() throws Exception {
		Account client = registerClient();
		Account agent = login("agent", "agent123");
		Long id = openConversation(client, "Nu pot plati");
		assign(agent, id);

		Peer c = connect(client);
		Peer a = connect(agent);
		Inbox clientTopic = c.subscribe(topic(id));
		Inbox agentTopic = a.subscribe(topic(id));
		c.sync();
		a.sync();

		c.send(id, "  Salut, am o problema  ");

		for (Inbox inbox : List.of(clientTopic, agentTopic)) {
			Map<String, Object> event = inbox.next(e -> "MESSAGE_SENT".equals(e.get("type")));
			Map<String, Object> message = payload(event);
			assertThat(message.get("content")).isEqualTo("Salut, am o problema");
			assertThat(number(message.get("senderId"))).isEqualTo(client.id());
			assertThat(number(message.get("conversationId"))).isEqualTo(id);
		}
		JsonNode history = rest("GET", "/api/conversations/" + id + "/messages", agent.token(), null).body;
		assertThat(history.findValuesAsString("content")).containsExactly("Salut, am o problema");

		// agentul citeste: clientul afla pana la ce mesaj (inclusiv)
		Long messageId = history.get(0).get("id").asLong();
		assertThat(rest("POST", "/api/conversations/" + id + "/read", agent.token(), null).status).isEqualTo(200);
		Map<String, Object> read = clientTopic.next(e -> "MESSAGES_READ".equals(e.get("type")));
		assertThat(number(payload(read).get("readerId"))).isEqualTo(agent.id());
		assertThat(number(payload(read).get("upToMessageId"))).isEqualTo(messageId);
	}

	@Test
	void conectareaFaraTokenSauCuTokenInvalidERefuzata() throws Exception {
		Account client = registerClient();
		String tampered = client.token().substring(0, client.token().length() - 2) + "xx";

		// fara header, JWT invalid, semnatura modificata, token fara prefixul "Bearer "
		for (String header : new String[] { null, "Bearer nu-e-un-jwt", "Bearer " + tampered, client.token() }) {
			// ExecutionException (nu TimeoutException): serverul raspunde cu ERROR si inchide imediat
			assertThatThrownBy(() -> connect(header)).as("CONNECT cu %s", header)
					.isInstanceOf(ExecutionException.class)
					.hasCauseInstanceOf(ConnectionLostException.class);
		}
		assertThat(connect("Bearer " + client.token()).session.isConnected()).isTrue();
	}

	@Test
	void unStrainNuPrimesteMesajeleConversatiei() throws Exception {
		Account client = registerClient();
		Account stranger = registerClient();
		Long id = openConversation(client, "Factura gresita");

		Peer s = connect(stranger);
		Inbox strangerTopic = s.subscribe(topic(id)); // ignorata de server
		s.sync();
		Peer c = connect(client);
		Inbox clientTopic = c.subscribe(topic(id));
		c.sync();

		c.send(id, "Mesaj privat");

		clientTopic.next(e -> "MESSAGE_SENT".equals(e.get("type")));
		strangerTopic.assertNothing();
		assertThat(s.session.isConnected()).as("conexiunea strainului ramane deschisa").isTrue();
	}

	@Test
	void clientulNuPrimesteEvenimenteleCozii() throws Exception {
		Account client = registerClient();
		Account agent = login("agent", "agent123");

		Peer c = connect(client);
		Inbox clientQueue = c.subscribe("/topic/queue"); // doar AGENT si ADMIN
		c.sync();
		Peer a = connect(agent);
		Inbox agentQueue = a.subscribe("/topic/queue");
		a.sync();

		Long id = openConversation(client, "Conversatie noua");

		Map<String, Object> event = agentQueue.next(e -> "CONVERSATION_CHANGED".equals(e.get("type"))
				&& number(payload(e).get("id")).equals(id));
		assertThat(payload(event).get("status")).isEqualTo("WAITING");
		clientQueue.assertNothing();
	}

	@Test
	void agentulCarePierdeConversatiaNuMaiPrimesteMesajele() throws Exception {
		Account client = registerClient();
		Account agent = login("agent", "agent123");
		Account otherAgent = createAgent();
		Long id = openConversation(client, "Preluata de altcineva");

		// celalalt agent priveste conversatia cat e in coada (permis), apoi o preia agentul
		Peer other = connect(otherAgent);
		Inbox otherTopic = other.subscribe(topic(id));
		other.sync();
		assign(agent, id);
		otherTopic.next(e -> "CONVERSATION_CHANGED".equals(e.get("type")));

		Peer c = connect(client);
		Inbox clientTopic = c.subscribe(topic(id));
		c.sync();
		c.send(id, "Doar pentru agentul meu");

		clientTopic.next(e -> "MESSAGE_SENT".equals(e.get("type")));
		// serverul a scos abonarea, desi clientul de test nu s-a dezabonat
		otherTopic.assertNothing();
	}

	@Test
	void coadaNuArataDetaliiDupaPreluare() throws Exception {
		Account client = registerClient();
		Account agent = login("agent", "agent123");
		Long id = openConversation(client, "Subiect privat");

		Peer a = connect(agent);
		Inbox queue = a.subscribe("/topic/queue");
		a.sync();
		assign(agent, id);

		Map<String, Object> event = queue.next(e -> number(payload(e).get("id")).equals(id));
		assertThat(payload(event)).containsOnlyKeys("id", "status").containsEntry("status", "ACTIVE");
	}

	@Test
	void adminulPrimesteSchimbarilePeListaLui() throws Exception {
		Account client = registerClient();
		Peer admin = connect(login("admin", "admin123"));
		Inbox list = admin.subscribe("/user/queue/conversations");
		admin.sync();

		Long id = openConversation(client, "Vazuta de admin");

		Map<String, Object> event = list.next(e -> number(payload(e).get("id")).equals(id));
		assertThat(payload(event).get("subject")).isEqualTo("Vazuta de admin");
	}

	@Test
	void sesiuneaSeInchideCandExpiraTokenul() throws Exception {
		Account client = registerClient();
		Long id = openConversation(client, "Token scurt");
		// acelasi token ca la login, dar valabil o secunda
		String shortToken = new TokenService(jwtEncoder, Duration.ofSeconds(1))
				.generate(new UserPrincipal(client.id(), client.username(), null, Role.USER));

		Peer c = connect("Bearer " + shortToken);
		Thread.sleep(1500);
		c.send(id, "Prea tarziu");

		long deadline = System.nanoTime() + WAIT.toNanos();
		while (c.session.isConnected() && System.nanoTime() < deadline) {
			Thread.sleep(50);
		}
		assertThat(c.session.isConnected()).as("conexiune inchisa dupa expirare").isFalse();
		assertThat(rest("GET", "/api/conversations/" + id + "/messages", client.token(), null).body.size()).isZero();
	}

	@Test
	void trimitereaInConversatiaAltcuivaDa403PeCoadaDeErori() throws Exception {
		Account owner = registerClient();
		Account stranger = registerClient();
		Long id = openConversation(owner, "Cont blocat");

		Peer s = connect(stranger);
		s.send(id, "Ma bag in seama");

		Map<String, Object> error = s.errors.next(e -> true);
		assertThat(number(error.get("status"))).isEqualTo(403L);
		assertThat(error.get("title")).isEqualTo("Acces interzis");
		assertThat(rest("GET", "/api/conversations/" + id + "/messages", owner.token(), null).body.size()).isZero();
	}

	@Test
	void adminulNuScrieNiciPeWebSocket() throws Exception {
		Account owner = registerClient();
		Long id = openConversation(owner, "Intrebare");

		Peer admin = connect(login("admin", "admin123"));
		admin.send(id, "Salut");

		// @PreAuthorize din MessageService a vazut utilizatorul sesiunii (beforeHandle)
		assertThat(number(admin.errors.next(e -> true).get("status"))).isEqualTo(403L);
	}

	@Test
	void unMesajGolDa400() throws Exception {
		Account client = registerClient();
		Long id = openConversation(client, "Test validare");

		Peer c = connect(client);
		c.send(id, "   ");

		Map<String, Object> error = c.errors.next(e -> true);
		assertThat(number(error.get("status"))).isEqualTo(400L);
		assertThat(error.get("detail")).isEqualTo("Mesajul nu poate fi gol");
	}

	// ---------- STOMP ----------

	// O conexiune STOMP, abonata mereu la erorile ei
	class Peer {
		final StompSession session;
		final Inbox errors;

		Peer(StompSession session) {
			this.session = session;
			this.errors = subscribe("/user/queue/errors");
		}

		Inbox subscribe(String destination) {
			Inbox inbox = new Inbox();
			session.subscribe(destination, inbox);
			return inbox;
		}

		void send(Long conversationId, String content) {
			session.send("/app/conversations/" + conversationId + "/send", Map.of("content", content));
		}

		// Serverul proceseaza frame-urile unei sesiuni in ordine (setPreserveReceiveOrder), deci cand
		// raspunsul la un mesaj invalid ajunge inapoi, abonarile trimise inainte sunt deja active
		void sync() throws InterruptedException {
			send(0L, "");
			errors.next(e -> number(e.get("status")) == 400L);
		}
	}

	static class Inbox implements StompFrameHandler {
		final BlockingQueue<Map<String, Object>> frames = new LinkedBlockingQueue<>();

		@Override
		public Type getPayloadType(StompHeaders headers) {
			return Map.class;
		}

		@Override
		@SuppressWarnings("unchecked")
		public void handleFrame(StompHeaders headers, Object payload) {
			frames.add((Map<String, Object>) payload);
		}

		Map<String, Object> next(Predicate<Map<String, Object>> match) throws InterruptedException {
			long deadline = System.nanoTime() + WAIT.toNanos();
			while (System.nanoTime() < deadline) {
				Map<String, Object> frame = frames.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
				if (frame != null && match.test(frame)) {
					return frame;
				}
			}
			throw new AssertionError("Nu a sosit mesajul asteptat in " + WAIT);
		}

		void assertNothing() throws InterruptedException {
			assertThat(frames.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).as("mesaj nepermis primit").isNull();
		}
	}

	Peer connect(Account account) throws Exception {
		return connect("Bearer " + account.token());
	}

	Peer connect(String authorization) throws Exception {
		StompHeaders headers = new StompHeaders();
		if (authorization != null) {
			headers.add("Authorization", authorization);
		}
		StompSession session = stomp.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(),
				headers, new StompSessionHandlerAdapter() {
				}).get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
		sessions.add(session);
		return new Peer(session);
	}

	static String topic(Long conversationId) {
		return "/topic/conversations/" + conversationId;
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> payload(Map<String, Object> event) {
		return (Map<String, Object>) event.get("payload");
	}

	static Long number(Object value) {
		return ((Number) value).longValue();
	}

	// ---------- REST ----------

	record Response(int status, JsonNode body) {
	}

	Response rest(String method, String path, String token, String body) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.header("Content-Type", "application/json")
				.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
						: HttpRequest.BodyPublishers.ofString(body));
		if (token != null) {
			request.header("Authorization", "Bearer " + token);
		}
		HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
		JsonNode node = response.body().isBlank() ? null : json.readTree(response.body());
		return new Response(response.statusCode(), node);
	}

	Account login(String username, String password) throws Exception {
		Response r = rest("POST", "/api/auth/login", null,
				json.writeValueAsString(Map.of("username", username, "password", password)));
		assertThat(r.status).isEqualTo(200);
		return new Account(r.body.get("user").get("id").asLong(), username, r.body.get("accessToken").asString());
	}

	Account registerClient() throws Exception {
		String username = "ws_" + UUID.randomUUID().toString().substring(0, 8);
		Response r = rest("POST", "/api/auth/register", null, json.writeValueAsString(Map.of(
				"username", username, "email", username + "@example.com",
				"password", "parola1234", "displayName", "Client " + username)));
		assertThat(r.status).isEqualTo(201);
		return login(username, "parola1234");
	}

	// Agentii nu se pot inregistra prin API; in productie ii creeaza un admin
	Account createAgent() throws Exception {
		String username = "ws_agent_" + UUID.randomUUID().toString().substring(0, 8);
		userRepository.save(new User(username, username + "@example.com", passwordEncoder.encode("parola1234"),
				"Agent " + username, Role.AGENT));
		return login(username, "parola1234");
	}

	Long openConversation(Account client, String subject) throws Exception {
		Response r = rest("POST", "/api/conversations", client.token(),
				json.writeValueAsString(Map.of("subject", subject)));
		assertThat(r.status).isEqualTo(201);
		Long id = r.body.get("id").asLong();
		openConversations.put(id, client.token());
		return id;
	}

	void assign(Account agent, Long id) throws Exception {
		assertThat(rest("POST", "/api/conversations/" + id + "/assign", agent.token(), null).status).isEqualTo(200);
	}
}
