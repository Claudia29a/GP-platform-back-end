package nl.carebridge.messaging.security;

import java.util.Map;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Every request except the health checks needs a valid token: from Google (ADR-006) or from the
 * CareBridge Account Service (ADR-010).
 */
@Configuration
@EnableConfigurationProperties(SecurityProperties.class)
public class SecurityConfig {

	static final String GOOGLE_JWK_SET_URI = "https://www.googleapis.com/oauth2/v3/certs";

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http, CurrentUserResolver currentUserResolver) throws Exception {
		JwtAuthenticationConverter authenticationConverter = new JwtAuthenticationConverter();
		authenticationConverter.setJwtGrantedAuthoritiesConverter(currentUserResolver::authorities);

		return http
				.authorizeHttpRequests(auth -> auth
						.requestMatchers("/actuator/health/**").permitAll()
						// Only the GP answers questions; assistants prepare the queue.
						.requestMatchers(HttpMethod.POST, "/questions/*/replies").hasRole(Role.GP.name())
						.requestMatchers("/me/replies").hasRole(Role.PATIENT.name())
						// User story nr 10 and 13: patients book; patients and staff cancel; staff move and see the list of a day.
						.requestMatchers(HttpMethod.GET, "/appointments/free").hasAnyRole(Role.PATIENT.name(), Role.GP_ASSISTANT.name(), Role.GP.name())
						.requestMatchers(HttpMethod.POST, "/replies/*/appointment").hasRole(Role.PATIENT.name())
						.requestMatchers(HttpMethod.DELETE, "/appointments/*").hasAnyRole(Role.PATIENT.name(), Role.GP_ASSISTANT.name(), Role.GP.name())
						.requestMatchers(HttpMethod.PUT, "/appointments/*").hasAnyRole(Role.GP_ASSISTANT.name(), Role.GP.name())
						.requestMatchers(HttpMethod.GET, "/appointments").hasAnyRole(Role.GP_ASSISTANT.name(), Role.GP.name())
						// User story nr 13: only a proven address may be copied onto the patient's appointments.
						.requestMatchers(HttpMethod.PUT, "/me/appointments/email").access(AuthorizationManagers.allOf(
								AuthorityAuthorizationManager.hasRole(Role.PATIENT.name()),
								AuthorityAuthorizationManager.hasAuthority(CurrentUserResolver.EMAIL_VERIFIED)))
						.anyRequest().authenticated())
				.oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.jwtAuthenticationConverter(authenticationConverter)))
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				// The token travels in the Authorization header, which a browser never adds by itself, so CSRF does not apply.
				.csrf(csrf -> csrf.disable())
				.build();
	}

	/**
	 * Two kinds of sign-in, one decoder: a Google ID token (ADR-006) or a token from the CareBridge
	 * Account Service (ADR-010). Each is checked with its own issuer's public keys and rules.
	 */
	@Bean
	JwtDecoder jwtDecoder(SecurityProperties properties) {
		NimbusJwtDecoder google = NimbusJwtDecoder.withJwkSetUri(GOOGLE_JWK_SET_URI).build();
		google.setJwtValidator(GoogleTokenValidators.forClient(properties.googleClientId()));

		NimbusJwtDecoder account = NimbusJwtDecoder.withJwkSetUri(properties.accountJwkSetUri()).build();
		account.setJwtValidator(AccountTokenValidators.forIssuer(properties.accountIssuer()));

		return new IssuerRoutingJwtDecoder(Map.of(
				"https://accounts.google.com", google,
				"accounts.google.com", google,
				properties.accountIssuer(), account));
	}
}
