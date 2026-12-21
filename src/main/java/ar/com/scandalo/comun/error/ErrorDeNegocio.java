package ar.com.scandalo.comun.error;

import java.util.List;

/**
 * Error que el usuario tiene que ver con el texto exacto del requisito. Lleva el código HTTP con el
 * que responde la API y, si corresponde, la lista de detalles (por ejemplo, qué le falta a la
 * contraseña).
 */
public class ErrorDeNegocio extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final int estado;

	private final List<String> detalles;

	public ErrorDeNegocio(int estado, String mensaje) {
		this(estado, mensaje, List.of());
	}

	public ErrorDeNegocio(int estado, String mensaje, List<String> detalles) {
		super(mensaje);
		this.estado = estado;
		this.detalles = List.copyOf(detalles);
	}

	public int estado() {
		return estado;
	}

	public List<String> detalles() {
		return detalles;
	}

}
