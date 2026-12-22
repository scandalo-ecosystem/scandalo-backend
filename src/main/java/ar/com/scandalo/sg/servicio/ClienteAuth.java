package ar.com.scandalo.sg.servicio;

import java.time.Instant;
import java.util.UUID;

/** Servicio de autenticación externo (Supabase Auth). */
public interface ClienteAuth {

	/** Tokens de una sesión iniciada. */
	record Sesion(String tokenAcceso, String tokenRenovacion, Instant vence, UUID usuarioId) {
	}

	/** Resultado de validar correo y contraseña. */
	enum Resultado {
		CORRECTO, CREDENCIALES_INVALIDAS, SIN_VERIFICAR
	}

	record Ingreso(Resultado resultado, Sesion sesion) {
	}

	/**
	 * Crea la cuenta pendiente de verificación y hace enviar el correo con el enlace. Guarda el nombre y
	 * la fecha de consentimiento en los metadatos de la cuenta.
	 * @return el identificador de la cuenta, que es también el id del usuario
	 */
	UUID registrar(String email, String contrasena, String nombre, Instant consentimiento);

	/** Valida correo y contraseña. */
	Ingreso ingresar(String email, String contrasena);

	/** Renueva la sesión con el token de renovación; error 401 si ya no sirve. */
	Sesion renovar(String tokenRenovacion);

	/** Envía otra vez el correo de verificación de una cuenta sin confirmar. */
	void reenviarVerificacion(String email);

	/** Hace enviar el correo con el enlace para definir una contraseña nueva (SG-4). */
	void recuperar(String email);

	/**
	 * Cambia la contraseña con el token de la sesión de recuperación.
	 * @return el correo de la cuenta; error 401 si el token venció o ya se usó
	 */
	String cambiarContrasena(String tokenAcceso, String contrasena);

	/** Guarda la aceptación de los documentos legales en los metadatos de la cuenta (SG-1). */
	void guardarConsentimiento(String tokenAcceso, Instant consentimiento);

	/** Consulta en la cuenta, y no en el token, si la aceptación ya está guardada. */
	boolean tieneConsentimiento(String tokenAcceso);

	/** Revoca la sesión de este dispositivo. */
	void salir(String tokenAcceso);

}
