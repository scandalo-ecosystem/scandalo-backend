package ar.com.scandalo.sg.servicio;

import java.net.URI;
import java.util.Map;

/** Nombre y foto que Google comparte a través de los metadatos de la cuenta (SG-1.2). */
final class DatosDeGoogle {

	private static final int LARGO_NOMBRE = 120;

	private DatosDeGoogle() {
	}

	/** Nombre de Google o, si no vino, la parte del correo anterior a la arroba. */
	static String nombre(Map<String, Object> metadatos, String email) {
		String n = primero(metadatos, "full_name", "name");
		String nombre = n != null ? n : email.substring(0, email.indexOf('@'));
		return nombre.length() > LARGO_NOMBRE ? nombre.substring(0, LARGO_NOMBRE).strip() : nombre;
	}

	/** Dirección de la foto, solo si es de Google; la persona puede editar los metadatos. */
	static String foto(Map<String, Object> metadatos) {
		String f = primero(metadatos, "avatar_url", "picture");
		if (f == null) {
			return null;
		}
		try {
			URI uri = URI.create(f);
			String host = uri.getHost();
			return "https".equals(uri.getScheme()) && host != null && host.endsWith(".googleusercontent.com") ? f : null;
		}
		catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static String primero(Map<String, Object> metadatos, String... claves) {
		if (metadatos != null) {
			for (String c : claves) {
				if (metadatos.get(c) instanceof String s && !s.isBlank()) {
					return s.strip();
				}
			}
		}
		return null;
	}

}
