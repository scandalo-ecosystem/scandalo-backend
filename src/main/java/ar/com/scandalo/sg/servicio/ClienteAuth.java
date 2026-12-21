package ar.com.scandalo.sg.servicio;

import java.util.UUID;

/** Servicio de autenticación externo (Supabase Auth). */
public interface ClienteAuth {

	/**
	 * Crea la cuenta pendiente de verificación y hace enviar el correo con el enlace.
	 * @return el identificador de la cuenta, que es también el id del usuario
	 * @throws ar.com.scandalo.comun.error.ErrorDeNegocio si el correo ya tiene cuenta o el servicio falla
	 */
	UUID registrar(String email, String contrasena, String nombre);

}
