package ar.com.scandalo.pp.dominio;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Teléfono argentino (PP-1). Acepta el número con o sin +54, 9, 0 y 15, y lo guarda como
 * «+54 11 5555-1234». Si no se separó el código de área y no es 11, queda sin separar, porque los
 * códigos de 3 y 4 números se superponen.
 */
public final class Telefono {

	private static final int LARGO = 10;

	private static final Pattern PERMITIDO = Pattern.compile("[0-9\\s()+./-]+");

	/** Prefijos antes del código de área, que es 11 o empieza con 2 o 3. */
	private static final Pattern PREFIJO = Pattern.compile("^\\D*(?:(?:00)?54)?\\D*9?\\D*0?\\D*(?=11|[23])");

	private static final Pattern PRIMER_GRUPO = Pattern.compile("^\\d+");

	private Telefono() {
	}

	/** El número con el formato en que se guarda, o vacío si no es válido. */
	public static Optional<String> normalizar(String texto) {
		if (!PERMITIDO.matcher(texto).matches()) {
			return Optional.empty();
		}
		Matcher prefijo = PREFIJO.matcher(texto);
		if (!prefijo.find()) {
			return Optional.empty();
		}
		String resto = texto.substring(prefijo.end());
		String numeros = resto.replaceAll("\\D", "");
		int area = largoDelArea(resto, numeros);
		if (numeros.length() == LARGO + 2) {
			int quince = area > 0 ? area : dondeEstaEl15(numeros);
			if (quince < 0 || !numeros.startsWith("15", quince)) {
				return Optional.empty();
			}
			numeros = numeros.substring(0, quince) + numeros.substring(quince + 2);
			area = quince;
		}
		if (numeros.length() != LARGO) {
			return Optional.empty();
		}
		if (area == 0) {
			return Optional.of("+54 " + numeros);
		}
		return Optional.of("+54 " + numeros.substring(0, area) + " " + numeros.substring(area, LARGO - 4) + "-"
				+ numeros.substring(LARGO - 4));
	}

	/** Solo números y con el 9 de los celulares argentinos, como lo pide wa.me: «5491155551234». */
	public static String paraWhatsApp(String guardado) {
		return guardado.replaceAll("\\D", "").replaceFirst("^54", "549");
	}

	/** 2 para el 11; si no, los 3 o 4 números que se escribieron separados. 0 si no se sabe. */
	private static int largoDelArea(String resto, String numeros) {
		if (numeros.startsWith("11")) {
			return 2;
		}
		Matcher grupo = PRIMER_GRUPO.matcher(resto);
		int largo = grupo.find() ? grupo.end() : 0;
		return largo == 3 || largo == 4 ? largo : 0;
	}

	/** Posición del 15 en un número escrito sin separar, o -1 si no está o hay dos posibles. */
	private static int dondeEstaEl15(String numeros) {
		boolean tras3 = numeros.startsWith("15", 3);
		boolean tras4 = numeros.startsWith("15", 4);
		return tras3 == tras4 ? -1 : tras3 ? 3 : 4;
	}

}
