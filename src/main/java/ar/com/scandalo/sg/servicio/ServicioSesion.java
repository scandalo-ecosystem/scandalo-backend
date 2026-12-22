package ar.com.scandalo.sg.servicio;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.dominio.RegistroIntentos;
import ar.com.scandalo.sg.repositorio.RepositorioIntentosIngreso;
import ar.com.scandalo.sg.servicio.ClienteAuth.Ingreso;
import ar.com.scandalo.sg.servicio.ClienteAuth.Sesion;

/** Ingreso con correo, bloqueo por intentos, renovación y cierre de sesión (CU-02, CU-07, SG-3, SG-9). */
@Service
public class ServicioSesion {

	public static final String CREDENCIALES_INCORRECTAS = "Correo o contraseña incorrectos.";

	public static final String INGRESO_BLOQUEADO = "Por seguridad, el ingreso quedó bloqueado por 15 minutos.";

	public static final String CUENTA_SIN_VERIFICAR = "Tu cuenta todavía no está verificada. Abrí el correo que te enviamos o pedí uno nuevo.";

	/** Código en los detalles de la respuesta 403, para que la web ofrezca el reenvío. */
	public static final String CODIGO_SIN_VERIFICAR = "cuenta_sin_verificar";

	private final ClienteAuth clienteAuth;

	private final RepositorioIntentosIngreso intentos;

	private final Clock reloj;

	public ServicioSesion(ClienteAuth clienteAuth, RepositorioIntentosIngreso intentos, Clock reloj) {
		this.clienteAuth = clienteAuth;
		this.intentos = intentos;
		this.reloj = reloj;
	}

	private static String normalizar(String email) {
		return email.strip().toLowerCase(Locale.ROOT);
	}

	/**
	 * CU-02 con correo: el backend revisa el bloqueo antes de consultar a Supabase Auth (SG-3.1).
	 * @throws ErrorDeNegocio 423 bloqueado (detalles: hora ISO de desbloqueo), 401 datos incorrectos,
	 * 403 cuenta sin verificar
	 */
	@Transactional(noRollbackFor = ErrorDeNegocio.class)
	public Sesion ingresar(String email, String contrasena) {
		String correo = normalizar(email);
		Instant ahora = reloj.instant();
		RegistroIntentos registro = intentos.bloquearFila(correo).vigente(ahora);
		if (registro.bloqueado(ahora)) {
			throw bloqueado(registro);
		}
		Ingreso ingreso = clienteAuth.ingresar(correo, contrasena);
		switch (ingreso.resultado()) {
			case CORRECTO -> {
				intentos.guardar(correo, registro.reiniciar(), ahora);
				return ingreso.sesion();
			}
			case SIN_VERIFICAR -> {
				intentos.guardar(correo, registro, ahora);
				throw new ErrorDeNegocio(403, CUENTA_SIN_VERIFICAR, List.of(CODIGO_SIN_VERIFICAR));
			}
			default -> {
				RegistroIntentos fallo = registro.registrarFallo(ahora);
				intentos.guardar(correo, fallo, ahora);
				throw fallo.bloqueado(ahora) ? bloqueado(fallo) : new ErrorDeNegocio(401, CREDENCIALES_INCORRECTAS);
			}
		}
	}

	private static ErrorDeNegocio bloqueado(RegistroIntentos registro) {
		return new ErrorDeNegocio(423, INGRESO_BLOQUEADO, List.of(registro.bloqueadoHasta().toString()));
	}

	public Sesion renovar(String tokenRenovacion) {
		return clienteAuth.renovar(tokenRenovacion);
	}

	public void reenviarVerificacion(String email) {
		clienteAuth.reenviarVerificacion(normalizar(email));
	}

	public void salir(String tokenAcceso) {
		clienteAuth.salir(tokenAcceso);
	}

}
