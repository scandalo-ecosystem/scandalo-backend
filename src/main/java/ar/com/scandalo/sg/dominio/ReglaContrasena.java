package ar.com.scandalo.sg.dominio;

import java.util.ArrayList;
import java.util.List;

/** Contraseña de al menos 8 caracteres, con letras y números (SG-1, CU-01 E-2). */
public final class ReglaContrasena {

	public static final int LARGO_MINIMO = 8;

	public static final String FALTA_LARGO = "Tiene que tener al menos 8 caracteres.";

	public static final String FALTA_LETRA = "Falta al menos una letra.";

	public static final String FALTA_NUMERO = "Falta al menos un número.";

	private ReglaContrasena() {
	}

	/** Lo que le falta a la contraseña para cumplir la regla; vacía si la cumple. */
	public static List<String> faltantes(String contrasena) {
		String c = contrasena == null ? "" : contrasena;
		List<String> faltan = new ArrayList<>();
		if (c.codePointCount(0, c.length()) < LARGO_MINIMO) {
			faltan.add(FALTA_LARGO);
		}
		if (c.codePoints().noneMatch(Character::isLetter)) {
			faltan.add(FALTA_LETRA);
		}
		if (c.codePoints().noneMatch(Character::isDigit)) {
			faltan.add(FALTA_NUMERO);
		}
		return List.copyOf(faltan);
	}

}
