package nl.carebridge.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;

import nl.carebridge.account.encryption.DataProtection;
import nl.carebridge.account.gateway.GatewayFilter;
import nl.carebridge.account.repository.AccountRepository;

/**
 * Sign-up, sign-in and the published key together, against a real PostgreSQL with the Flyway schema.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@Import(AccountServiceIntegrationTest.ThroughTheWebsite.class)
@Tag("integration")
class AccountServiceIntegrationTest {

	/** Every request carries the header the website's nginx adds, as in real use; GatewayFilterTest covers the refusal. */
	@TestConfiguration
	static class ThroughTheWebsite {

		@Bean
		MockMvcBuilderCustomizer websiteHeader() {
			return builder -> builder.defaultRequest(get("/").header(GatewayFilter.HEADER, "test-gateway-secret"));
		}
	}

	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private AccountRepository repository;

	@Autowired
	private DataProtection protection;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private nl.carebridge.account.service.UnconfirmedAccountCleaner cleaner;

	/** Catches the emails, so the test can read the code like a user would. */
	@MockitoBean
	private JavaMailSender mailSender;

	@Test
	void signUpThenSignInGivesATokenThatThePublishedKeyVerifies() throws Exception {
		mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Bram\", \"email\": \"Bram@Example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isCreated());
		mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Bram again\", \"email\": \"bram@example.COM\", \"password\": \"Secret12\"}"))
				.andExpect(status().isConflict());

		String login = mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"bram@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		String jwks = mockMvc.perform(get("/.well-known/jwks.json")).andReturn().getResponse().getContentAsString();

		RSAKey publicKey = (RSAKey) JWKSet.parse(jwks).getKeys().getFirst();
		Jwt jwt = NimbusJwtDecoder.withPublicKey(publicKey.toRSAPublicKey()).build().decode(JsonPath.read(login, "$.token"));
		assertThat(jwt.getClaimAsString("email")).isEqualTo("bram@example.com");
		assertThat(repository.findByEmailHash(protection.hash("bram@example.com"))).get()
				.satisfies(account -> assertThat(account.getPasswordHash()).doesNotContain("Secret12"));

		Map<String, Object> row = jdbc.queryForMap("SELECT email, name, email_hash, password_hash FROM account WHERE email_hash = ?",
				protection.hash("bram@example.com"));
		assertThat(row.values()).allSatisfy(column -> assertThat(column.toString()).doesNotContain("bram", "Bram", "Secret12"));
		assertThat(row.get("password_hash").toString()).startsWith("$2a$");
	}

	@Test
	void theEmailedCodeVerifiesTheAccountAndOnlyItsHashIsStored() throws Exception {
		mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Cleo\", \"email\": \"cleo@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isCreated());
		org.mockito.ArgumentCaptor<SimpleMailMessage> mail = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
		verify(mailSender).send(mail.capture());
		Matcher code = Pattern.compile("\\b(\\d{6})\\b").matcher(mail.getValue().getText());
		assertThat(code.find()).isTrue();
		assertThat(jdbc.queryForObject("SELECT verification_code_hash FROM account WHERE email_hash = ?", String.class,
				protection.hash("cleo@example.com"))).isNotNull().doesNotContain(code.group(1));

		String verified = mockMvc.perform(post("/accounts/verify").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"cleo@example.com\", \"code\": \"" + code.group(1) + "\"}"))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		String jwks = mockMvc.perform(get("/.well-known/jwks.json")).andReturn().getResponse().getContentAsString();
		RSAKey publicKey = (RSAKey) JWKSet.parse(jwks).getKeys().getFirst();
		Jwt jwt = NimbusJwtDecoder.withPublicKey(publicKey.toRSAPublicKey()).build().decode(JsonPath.read(verified, "$.token"));
		assertThat(jwt.getClaimAsBoolean("email_verified")).isTrue();
	}

	@Test
	void anAccountCanReadAndDeleteItselfAndIsThenGone() throws Exception {
		mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Dana\", \"email\": \"dana@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isCreated());
		String token = JsonPath.read(mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"dana@example.com\", \"password\": \"Secret12\"}"))
				.andReturn().getResponse().getContentAsString(), "$.token");

		mockMvc.perform(get("/accounts/me").header("Authorization", "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.name").value("Dana"));
		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/accounts/me")
						.header("Authorization", "Bearer " + token))
				.andExpect(status().isNoContent());

		mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"dana@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isUnauthorized());
		assertThat(repository.findByEmailHash(protection.hash("dana@example.com"))).isEmpty();
	}

	/**
	 * User story nr 11 AC2 AC3 AC5 TAC1 TAC2: the code goes to the new address, the old address keeps working until
	 * the code is typed, and afterwards the account is found and signs in only by the new address, stored encrypted.
	 */
	@Test
	void changingTheEmailAddressWorksOnlyWithTheCodeFromTheNewAddress() throws Exception {
		mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Fay\", \"email\": \"fay@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isCreated());
		// Verified straight after signing up: the sign-up code does not hold back the code for a new address.
		jdbc.update("UPDATE account SET email_verified = true WHERE email_hash = ?", protection.hash("fay@example.com"));
		String token = JsonPath.read(mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"fay@example.com\", \"password\": \"Secret12\"}"))
				.andReturn().getResponse().getContentAsString(), "$.token");
		org.mockito.Mockito.clearInvocations(mailSender);

		mockMvc.perform(post("/accounts/me/email").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"Fay.New@Example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isAccepted());
		org.mockito.ArgumentCaptor<SimpleMailMessage> mail = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
		verify(mailSender).send(mail.capture());
		assertThat(mail.getValue().getTo()).containsExactly("fay.new@example.com");
		Matcher code = Pattern.compile("\\b(\\d{6})\\b").matcher(mail.getValue().getText());
		assertThat(code.find()).isTrue();
		// Nothing changed yet: the old address still signs in.
		mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"fay@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isOk());

		String changed = JsonPath.read(mockMvc.perform(post("/accounts/me/email/confirm").header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON).content("{\"code\": \"" + code.group(1) + "\"}"))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");

		assertThat(com.nimbusds.jwt.SignedJWT.parse(changed).getJWTClaimsSet().getStringClaim("email")).isEqualTo("fay.new@example.com");
		mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"fay@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"fay.new@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isOk());
		String stored = jdbc.queryForObject("SELECT email FROM account WHERE email_hash = ?", String.class, protection.hash("fay.new@example.com"));
		assertThat(stored).doesNotContain("fay");
		org.mockito.Mockito.verify(mailSender, org.mockito.Mockito.times(2)).send(mail.capture());
		assertThat(mail.getAllValues().getLast().getTo()).containsExactly("fay@example.com");
	}

	/** User story nr 12 AC3 AC5 TAC2: the emailed code sets a new password against the real database; the old one stops working. */
	@Test
	void aForgottenPasswordIsReplacedWithTheEmailedCode() throws Exception {
		mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Gus\", \"email\": \"gus@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isCreated());
		jdbc.update("UPDATE account SET last_code_sent_at = NULL WHERE email_hash = ?", protection.hash("gus@example.com"));
		org.mockito.Mockito.clearInvocations(mailSender);

		mockMvc.perform(post("/accounts/password/forgot").contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"Gus@Example.com\"}"))
				.andExpect(status().isAccepted());
		org.mockito.ArgumentCaptor<SimpleMailMessage> mail = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
		verify(mailSender).send(mail.capture());
		Matcher code = Pattern.compile("\\b(\\d{6})\\b").matcher(mail.getValue().getText());
		assertThat(code.find()).isTrue();
		assertThat(jdbc.queryForObject("SELECT password_reset_code_hash FROM account WHERE email_hash = ?", String.class,
				protection.hash("gus@example.com"))).isNotEqualTo(code.group(1));

		mockMvc.perform(post("/accounts/password/reset").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"gus@example.com\", \"code\": \"" + code.group(1) + "\", \"password\": \"NewSecret2\"}"))
				.andExpect(status().isOk());

		mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"gus@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"gus@example.com\", \"password\": \"NewSecret2\"}"))
				.andExpect(status().isOk());
	}

	@Test
	void unconfirmedAccountsOlderThanADayAreDeletedButConfirmedAndNewOnesStay() throws Exception {
		for (String who : new String[] {"old-unconfirmed", "new-unconfirmed", "old-confirmed"}) {
			mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
							.content("{\"name\": \"Eve\", \"email\": \"" + who + "@example.com\", \"password\": \"Secret12\"}"))
					.andExpect(status().isCreated());
		}
		jdbc.update("UPDATE account SET created_at = now() - interval '25 hours' WHERE email_hash IN (?, ?)",
				protection.hash("old-unconfirmed@example.com"), protection.hash("old-confirmed@example.com"));
		jdbc.update("UPDATE account SET email_verified = true WHERE email_hash = ?", protection.hash("old-confirmed@example.com"));

		assertThat(cleaner.cleanUp()).isEqualTo(1);

		assertThat(repository.findByEmailHash(protection.hash("old-unconfirmed@example.com"))).isEmpty();
		assertThat(repository.findByEmailHash(protection.hash("new-unconfirmed@example.com"))).isPresent();
		assertThat(repository.findByEmailHash(protection.hash("old-confirmed@example.com"))).isPresent();
		mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Eve again\", \"email\": \"old-unconfirmed@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isCreated());
	}

	@Test
	void healthIsUp() throws Exception {
		mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
	}
}
