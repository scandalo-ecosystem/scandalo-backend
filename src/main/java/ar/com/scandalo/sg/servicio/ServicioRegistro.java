package ar.com.scandalo.sg.servicio;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.dominio.ReglaContrasena;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Registro con correo y contraseña (CU-01 S-1, SG-1, SG-1.1, SG-1.3). */
@Service
public class ServicioRegistro {

	public static final String CORREO_REGISTRADO = "Ya existe una cuenta con ese correo. Iniciá sesión o recuperá tu contraseña.";

	public static final String FALTA_ACEPTACION = "Para crear la cuenta tenés que aceptar los Términos y Condiciones y la Política de Privacidad.";

	public static final String CONTRASENA_INVALIDA = "La contraseña no cumple las reglas.";

	private final ClienteAuth clienteAuth;

	private final RepositorioUsuarios usuarios;

	private final Clock reloj;

	public ServicioRegistro(ClienteAuth clienteAuth, RepositorioUsuarios usuarios, Clock reloj) {
		this.clienteAuth = clienteAuth;
		this.usuarios = usuarios;
		this.reloj = reloj;
	}

	/** Crea la cuenta en Supabase Auth y el usuario con la fecha y hora del consentimiento. */
	public void registrar(String email, String contrasena, String nombre, boolean aceptaDocumentos) {
		if (!aceptaDocumentos) {
			throw new ErrorDeNegocio(400, FALTA_ACEPTACION);
		}
		List<String> faltan = ReglaContrasena.faltantes(contrasena);
		if (!faltan.isEmpty()) {
			throw new ErrorDeNegocio(400, CONTRASENA_INVALIDA, faltan);
		}
		String correo = email.strip().toLowerCase(Locale.ROOT);
		String nombreLimpio = nombre.strip();
		if (usuarios.existeCorreo(correo)) {
			throw new ErrorDeNegocio(409, CORREO_REGISTRADO);
		}
		java.time.Instant ahora = reloj.instant();
		UUID id = clienteAuth.registrar(correo, contrasena, nombreLimpio, ahora);
		usuarios.insertar(id, correo, nombreLimpio, ahora);
	}

}
