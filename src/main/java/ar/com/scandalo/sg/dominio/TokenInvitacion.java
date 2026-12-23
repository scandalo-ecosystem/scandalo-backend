package ar.com.scandalo.sg.dominio;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** Clave del enlace de invitación: la base guarda solo su huella, que no sirve para aceptar (SG-6). */
public record TokenInvitacion(String valor) {

	private static final SecureRandom AZAR = new SecureRandom();

	public static TokenInvitacion nuevo() {
		byte[] b = new byte[32];
		AZAR.nextBytes(b);
		return new TokenInvitacion(Base64.getUrlEncoder().withoutPadding().encodeToString(b));
	}

	/** Después del «#», para que el navegador no la mande a ningún servidor. */
	public String enlace(String web) {
		return web + "/invitacion#" + valor;
	}

	/** SHA-256 en 64 caracteres. */
	public String huella() {
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(valor.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

}
