package ar.com.scandalo.comun.seguridad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/** Validación del JWT de Supabase (ES256, emisor, audiencia y vencimiento). Diseño 2.3, RNF-05. */
class ValidacionTokenTest {

	private static final String EMISOR = "https://proyecto.supabase.co/auth/v1";

	private static KeyPair claves;

	private static NimbusJwtDecoder decoder;

	@BeforeAll
	static void preparar() throws Exception {
		KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
		g.initialize(new ECGenParameterSpec("secp256r1"));
		claves = g.generateKeyPair();
		ECKey publica = new ECKey.Builder(Curve.P_256, (ECPublicKey) claves.getPublic()).keyID("clave").build();
		decoder = NimbusJwtDecoder.withJwkSource(new ImmutableJWKSet<SecurityContext>(new JWKSet(publica)))
			.jwsAlgorithm(org.springframework.security.oauth2.jose.jws.SignatureAlgorithm.ES256)
			.build();
		decoder.setJwtValidator(SeguridadConfig.validador(EMISOR));
	}

	private static String token(String emisor, String audiencia, Instant vence) throws Exception {
		JWTClaimsSet claims = new JWTClaimsSet.Builder().subject("6f1c2b0e-1d2a-4c55-9a77-0b6a9c1e2f30")
			.issuer(emisor)
			.audience(List.of(audiencia))
			.issueTime(Date.from(vence.minusSeconds(3600)))
			.expirationTime(Date.from(vence))
			.build();
		SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID("clave").build(), claims);
		jwt.sign(new ECDSASigner((java.security.interfaces.ECPrivateKey) claves.getPrivate()));
		return jwt.serialize();
	}

	@Test
	void aceptaUnTokenValido() throws Exception {
		assertThat(decoder.decode(token(EMISOR, "authenticated", Instant.now().plusSeconds(600))).getSubject())
			.isEqualTo("6f1c2b0e-1d2a-4c55-9a77-0b6a9c1e2f30");
	}

	@Test
	void rechazaUnTokenVencido() throws Exception {
		String vencido = token(EMISOR, "authenticated", Instant.now().minusSeconds(600));
		assertThatThrownBy(() -> decoder.decode(vencido)).isInstanceOf(JwtValidationException.class);
	}

	@Test
	void rechazaOtroEmisor() throws Exception {
		String otro = token("https://otro.supabase.co/auth/v1", "authenticated", Instant.now().plusSeconds(600));
		assertThatThrownBy(() -> decoder.decode(otro)).isInstanceOf(JwtValidationException.class);
	}

	@Test
	void rechazaOtraAudiencia() throws Exception {
		String anonimo = token(EMISOR, "anon", Instant.now().plusSeconds(600));
		assertThatThrownBy(() -> decoder.decode(anonimo)).isInstanceOf(JwtValidationException.class);
	}

}
