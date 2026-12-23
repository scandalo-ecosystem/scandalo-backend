package ar.com.scandalo.sg.dominio;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

/** Planilla que abre Excel en español: punto y coma, coma decimal y UTF-8 con marca de orden (SG-7). */
public final class Csv {

	private static final String MARCA = "\uFEFF";

	private Csv() {
	}

	public static String de(List<String> encabezados, List<List<Object>> filas) {
		StringBuilder csv = new StringBuilder(MARCA).append(renglon(encabezados));
		filas.forEach(f -> csv.append(renglon(f)));
		return csv.toString();
	}

	private static String renglon(List<?> celdas) {
		return celdas.stream().map(Csv::celda).collect(Collectors.joining(";", "", "\r\n"));
	}

	static String celda(Object valor) {
		if (valor == null) {
			return "";
		}
		if (valor instanceof BigDecimal n) {
			return n.toPlainString().replace('.', ',');
		}
		if (valor instanceof Number n) {
			return n.toString();
		}
		String texto = valor.toString();
		// Un texto que empieza así, Excel lo ejecuta como fórmula: puede venir del renglón de una factura ajena.
		if (!texto.isEmpty() && "=+-@\t\r\n".indexOf(texto.charAt(0)) >= 0) {
			texto = "'" + texto;
		}
		return texto.matches("(?s).*[;\"\r\n].*") ? '"' + texto.replace("\"", "\"\"") + '"' : texto;
	}

}
