package ar.com.scandalo.comun.seguridad;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Toda solicitud lleva el JWT de Supabase Auth, salvo el estado y el ingreso (Diseño 2.3,
 * Arquitectura, seguridad). Tokens ES256 validados con las claves públicas del proyecto, su emisor y
 * la audiencia «authenticated». Sin sesión de servidor ni cookies.
 */
@Configuration
public class SeguridadConfig {

	static final String[] PUBLICOS = { "/estado", "/auth/registrar", "/auth/ingresar", "/auth/renovar",
			"/auth/reenviar-verificacion", "/auth/recuperar", "/auth/nueva-contrasena",
			"/acceso-desarrolladores", "/invitaciones/ver" };

	@Bean
	SecurityFilterChain seguridad(HttpSecurity http) throws Exception {
		http.csrf(c -> c.disable())
			.cors(Customizer.withDefaults())
			.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(a -> a.requestMatchers(HttpMethod.OPTIONS, "/**")
				.permitAll()
				.requestMatchers(PUBLICOS)
				.permitAll()
				.anyRequest()
				.authenticated())
			.oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()));
		return http.build();
	}

	@Bean
	JwtDecoder jwtDecoder(@Value("${scandalo.supabase.url}") String url) {
		String base = url.replaceAll("/+$", "");
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(base + "/auth/v1/.well-known/jwks.json")
			.jwsAlgorithm(SignatureAlgorithm.ES256)
			.build();
		decoder.setJwtValidator(validador(base + "/auth/v1"));
		return decoder;
	}

	/** Vencimiento, emisor del proyecto y audiencia de usuario autenticado. */
	static OAuth2TokenValidator<Jwt> validador(String emisor) {
		return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(emisor),
				new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains("authenticated")));
	}

}
