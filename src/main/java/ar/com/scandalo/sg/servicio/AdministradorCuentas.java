package ar.com.scandalo.sg.servicio;

import java.util.UUID;

/** Operaciones sobre cuentas que piden la clave secreta del servicio de autenticación. */
public interface AdministradorCuentas {

	/**
	 * Borra la cuenta. Si ya no existe, no hace nada, para que reintentar una baja funcione.
	 * @throws ar.com.scandalo.comun.error.ErrorDeNegocio 503 si no se pudo borrar
	 */
	void eliminar(UUID usuarioId);

}
