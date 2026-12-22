package ar.com.scandalo.sg.servicio;

import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.dominio.ReglaContrasena;
import ar.com.scandalo.sg.repositorio.RepositorioIntentosIngreso;

/** Recuperación de la contraseña por correo (CU-03, SG-4). */
@Service
public class ServicioRecuperacion {

	public static final String ENLACE_VENCIDO = "El enlace venció o ya se usó. Pedí uno nuevo.";

	public static final String CONTRASENA_REPETIDA = "La contraseña nueva tiene que ser distinta de la anterior.";

	private static final Logger log = LoggerFactory.getLogger(ServicioRecuperacion.class);

	private final ClienteAuth clienteAuth;

	private final RepositorioIntentosIngreso intentos;

	public ServicioRecuperacion(ClienteAuth clienteAuth, RepositorioIntentosIngreso intentos) {
		this.clienteAuth = clienteAuth;
		this.intentos = intentos;
	}

	private static String normalizar(String email) {
		return email.strip().toLowerCase(Locale.ROOT);
	}

	/**
	 * Pide el correo con el enlace. Nunca informa si la cuenta existe ni si Supabase limitó el envío:
	 * cualquier falla queda en el log y la respuesta es la misma.
	 */
	public void recuperar(String email) {
		try {
			clienteAuth.recuperar(normalizar(email));
		}
		catch (ErrorDeNegocio e) {
			log.warn("No se pudo pedir el correo de recuperación: {}", e.getMessage());
		}
	}

	/**
	 * Define la contraseña nueva con el token del enlace, reinicia el bloqueo por intentos del correo y
	 * cierra la sesión de recuperación.
	 * @throws ErrorDeNegocio 400 si no cumple la regla (detalles: lo que falta), 401 si el enlace venció
	 */
	@Transactional
	public void definirContrasena(String tokenAcceso, String contrasena) {
		List<String> faltan = ReglaContrasena.faltantes(contrasena);
		if (!faltan.isEmpty()) {
			throw new ErrorDeNegocio(400, ServicioRegistro.CONTRASENA_INVALIDA, faltan);
		}
		String email = clienteAuth.cambiarContrasena(tokenAcceso, contrasena);
		intentos.reiniciar(normalizar(email));
		clienteAuth.salir(tokenAcceso);
	}

}
