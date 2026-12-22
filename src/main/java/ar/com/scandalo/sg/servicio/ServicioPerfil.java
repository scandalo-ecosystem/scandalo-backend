package ar.com.scandalo.sg.servicio;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.dominio.ReglaContrasena;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioPerfil;
import ar.com.scandalo.sg.repositorio.RepositorioPerfil.DatosUsuario;
import ar.com.scandalo.sg.servicio.ClienteAuth.Sesion;

/** Perfil, contraseña, datos personales y baja de la cuenta (CU-06, SG-7). */
@Service
public class ServicioPerfil {

	public static final String FALTA_NOMBRE = "Escribí tu nombre.";

	public static final String CONTRASENA_ACTUAL_INCORRECTA = "La contraseña actual no es correcta.";

	public static final String SESION_VENCIDA = "La sesión venció. Ingresá de nuevo.";

	public static final String CORREO_NO_COINCIDE = "El correo no coincide con el de tu cuenta.";

	public static final String BAJA_NO_DISPONIBLE = "No pudimos eliminar la cuenta. Intentá nuevamente en unos minutos.";

	public record NegocioDelPerfil(UUID id, String nombre, Rol rol) {
	}

	/**
	 * Lo que muestra «Mi perfil»; unicoDuenoDe trae los negocios que bloquean la baja, y conGoogle y
	 * conContrasena, las formas de ingreso.
	 */
	public record Perfil(String nombre, String email, String foto, boolean conGoogle, boolean conContrasena,
			boolean recibeResumen, List<NegocioDelPerfil> negocios, List<String> unicoDuenoDe) {
	}

	public record NegocioDescargado(String nombre, String rol) {
	}

	/** Copia de los datos personales (Ley 25.326, art. 14). */
	public record DatosPersonales(String nombre, String correo, String foto, Instant fechaDeAlta,
			Instant fechaDeConsentimiento, boolean recibeResumenDiario, List<NegocioDescargado> negocios) {
	}

	private final RepositorioPerfil perfiles;

	private final RepositorioNegocios negocios;

	private final ServicioSesion sesiones;

	private final ClienteAuth clienteAuth;

	private final AdministradorCuentas cuentas;

	public ServicioPerfil(RepositorioPerfil perfiles, RepositorioNegocios negocios, ServicioSesion sesiones,
			ClienteAuth clienteAuth, AdministradorCuentas cuentas) {
		this.perfiles = perfiles;
		this.negocios = negocios;
		this.sesiones = sesiones;
		this.clienteAuth = clienteAuth;
		this.cuentas = cuentas;
	}

	/** @param formasDeIngreso proveedores del token; sin ese dato se toma que ingresa con contraseña */
	public Perfil perfil(UUID usuarioId, List<String> formasDeIngreso) {
		DatosUsuario u = perfiles.buscar(usuarioId);
		boolean conGoogle = formasDeIngreso.contains("google");
		return new Perfil(u.nombre(), u.email(), u.fotoUrl(), conGoogle,
				!conGoogle || formasDeIngreso.contains("email"), u.recibeResumen(),
				negocios.delUsuario(usuarioId)
					.stream()
					.map(n -> new NegocioDelPerfil(n.id(), n.nombre(), n.rol()))
					.toList(),
				perfiles.negociosComoUnicoDueno(usuarioId));
	}

	/** Cambia solo lo que viene; null deja el valor como está. */
	@Transactional
	public void modificar(UUID usuarioId, String nombre, Boolean recibeResumen) {
		if (nombre != null) {
			String limpio = nombre.strip();
			if (limpio.isEmpty()) {
				throw new ErrorDeNegocio(400, FALTA_NOMBRE, List.of("nombre"));
			}
			if (limpio.length() > 120) {
				throw new ErrorDeNegocio(400, ServicioNegocios.NOMBRE_LARGO, List.of("nombre"));
			}
			perfiles.cambiarNombre(usuarioId, limpio);
		}
		if (recibeResumen != null) {
			perfiles.cambiarResumen(usuarioId, recibeResumen);
		}
	}

	/**
	 * Verifica la contraseña actual con el mismo camino del ingreso, que cuenta los intentos y bloquea
	 * (SG-3.1), y la cambia con el token de la persona. Sin transacción propia: los intentos fallidos
	 * tienen que quedar guardados.
	 * @throws ErrorDeNegocio 400 regla o contraseña actual incorrecta, 423 bloqueado
	 */
	public void cambiarContrasena(UUID usuarioId, String tokenAcceso, String actual, String nueva) {
		List<String> faltan = ReglaContrasena.faltantes(nueva);
		if (!faltan.isEmpty()) {
			throw new ErrorDeNegocio(400, ServicioRegistro.CONTRASENA_INVALIDA, faltan);
		}
		Sesion verificacion;
		try {
			verificacion = sesiones.ingresar(perfiles.buscar(usuarioId).email(), actual);
		}
		catch (ErrorDeNegocio e) {
			// 400 y no 401: un 401 haría que la web renueve la sesión y repita el intento.
			throw e.estado() == 401 ? new ErrorDeNegocio(400, CONTRASENA_ACTUAL_INCORRECTA) : e;
		}
		sesiones.salir(verificacion.tokenAcceso());
		try {
			clienteAuth.cambiarContrasena(tokenAcceso, nueva);
		}
		catch (ErrorDeNegocio e) {
			throw e.estado() == 401 ? new ErrorDeNegocio(401, SESION_VENCIDA) : e;
		}
	}

	public DatosPersonales datos(UUID usuarioId) {
		DatosUsuario u = perfiles.buscar(usuarioId);
		return new DatosPersonales(u.nombre(), u.email(), u.fotoUrl(), u.alta(), u.consentimiento(), u.recibeResumen(),
				negocios.delUsuario(usuarioId)
					.stream()
					.map(n -> new NegocioDescargado(n.nombre(), nombreDelRol(n.rol())))
					.toList());
	}

	private static String nombreDelRol(Rol rol) {
		return switch (rol) {
			case DUENO -> "Dueño";
			case ENCARGADO -> "Encargado";
			case COCINERO -> "Cocinero";
		};
	}

	/**
	 * Baja de la cuenta. Supabase va al final: si falla, la transacción se deshace y no queda una baja a
	 * medias en la base.
	 * @throws ErrorDeNegocio 400 el correo no coincide, 409 único Dueño, 503 Supabase no respondió
	 */
	@Transactional
	public void eliminar(UUID usuarioId, String emailDeConfirmacion) {
		String email = perfiles.buscar(usuarioId).email();
		if (!email.equalsIgnoreCase(emailDeConfirmacion.strip())) {
			throw new ErrorDeNegocio(400, CORREO_NO_COINCIDE);
		}
		perfiles.bloquearDuenos(usuarioId);
		List<String> bloqueantes = perfiles.negociosComoUnicoDueno(usuarioId);
		if (!bloqueantes.isEmpty()) {
			throw new ErrorDeNegocio(409, avisoUnicoDueno(bloqueantes), bloqueantes);
		}
		perfiles.anonimizar(usuarioId, email);
		cuentas.eliminar(usuarioId);
	}

	/** Texto de la pantalla «Mi perfil» (Figma 14). */
	static String avisoUnicoDueno(List<String> n) {
		String lista = n.size() == 1 ? n.getFirst()
				: String.join(", ", n.subList(0, n.size() - 1)) + " y " + n.getLast();
		return "Sos el único Dueño de " + lista + ". Antes de eliminar la cuenta, asigná otro Dueño o eliminá "
				+ (n.size() == 1 ? "ese negocio." : "esos negocios.");
	}

}
