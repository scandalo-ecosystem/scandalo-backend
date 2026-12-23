package ar.com.scandalo.sg.dominio;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** Clave del enlace de invitación: la base guarda solo su huella, que no sirve para aceptar (SG-6). */
public final class TokenInvitacion {

	private static final SecureRandom AZAR = new SecureRandom();

	private TokenInvitacion() {
	}

	public static String nuevo() {
		byte[] b = new byte[32];
		AZAR.nextBytes(b);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
	}

	/** SHA-256 en 64 caracteres. */
	public static String huella(String token) {
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

}
