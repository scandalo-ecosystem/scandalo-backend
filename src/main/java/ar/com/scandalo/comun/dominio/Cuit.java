package ar.com.scandalo.comun.dominio;

/**
 * CUIT validado con su dígito verificador (SG-2, PP-1). Acepta los 11 números con o sin guiones y espacios
 * y se guarda como XX-XXXXXXXX-X, que entra en varchar(13).
 */
public record Cuit(String valor) {

	public static final String INVALIDO = "El CUIT no es válido. Revisá los 11 números.";

	private static final int[] PESOS = { 5, 4, 3, 2, 7, 6, 5, 4, 3, 2 };

	public Cuit {
		if (!esValido(valor)) {
			throw new IllegalArgumentException("CUIT inválido");
		}
		String n = numeros(valor);
		valor = n.substring(0, 2) + "-" + n.substring(2, 10) + "-" + n.substring(10);
	}

	public static boolean esValido(String texto) {
		if (texto == null || !texto.matches("[0-9\\-\\s]+")) {
			return false;
		}
		String n = numeros(texto);
		if (n.length() != 11) {
			return false;
		}
		int suma = 0;
		for (int i = 0; i < 10; i++) {
			suma += (n.charAt(i) - '0') * PESOS[i];
		}
		int resto = 11 - suma % 11;
		int digito = resto == 11 ? 0 : resto;
		return resto != 10 && digito == n.charAt(10) - '0';
	}

	private static String numeros(String texto) {
		return texto.replaceAll("\\D", "");
	}

}
