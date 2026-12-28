package ar.com.scandalo.comun.seguridad;

import java.util.UUID;

/**
 * Cuentas dadas de baja (SG-7). La fila de USUARIOS queda anónima para conservar los registros de los
 * negocios; su correo pasa a {@link #correoAnonimo}, que también sirve para reconocer la baja.
 */
public final class CuentasEliminadas {

	private CuentasEliminadas() {
	}

	/** Dirección que no puede existir: el dominio .invalid está reservado (RFC 2606). */
	public static String correoAnonimo(UUID id) {
		return "eliminada-" + id + "@cuenta.invalid";
	}

}
