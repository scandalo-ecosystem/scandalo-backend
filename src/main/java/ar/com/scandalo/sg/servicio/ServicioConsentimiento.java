package ar.com.scandalo.sg.servicio;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Aceptación de los documentos legales en el primer ingreso con Google (CU-01 S-2, SG-1.2, CP-02.1). */
@Service
public class ServicioConsentimiento {

	public static final String CUENTA_EN_USO = "Esta cuenta ya está en uso. Para eliminarla, entrá a «Mi perfil».";

	private final RepositorioUsuarios usuarios;

	private final ClienteAuth clienteAuth;

	private final AdministradorCuentas cuentas;

	private final Clock reloj;

	public ServicioConsentimiento(RepositorioUsuarios usuarios, ClienteAuth clienteAuth, AdministradorCuentas cuentas,
			Clock reloj) {
		this.usuarios = usuarios;
		this.clienteAuth = clienteAuth;
		this.cuentas = cuentas;
		this.reloj = reloj;
	}

	/**
	 * Guarda la aceptación con la hora del servidor, primero en Supabase y después en la base: si la
	 * base falla, el ingreso siguiente crea el usuario con esa misma fecha.
	 */
	public void aceptar(UUID id, String email, Map<String, Object> metadatos, String tokenAcceso, boolean acepta) {
		if (!acepta) {
			throw new ErrorDeNegocio(400, ServicioRegistro.FALTA_ACEPTACION);
		}
		Instant ahora = reloj.instant();
		clienteAuth.guardarConsentimiento(tokenAcceso, ahora);
		usuarios.guardarConConsentimiento(id, email.toLowerCase(Locale.ROOT), DatosDeGoogle.nombre(metadatos, email),
				DatosDeGoogle.foto(metadatos), ahora);
	}

	/**
	 * Borra la cuenta de quien no aceptó. Le pregunta a Supabase y no al token, que puede ser anterior a
	 * la aceptación: nunca borra una cuenta en uso.
	 */
	@Transactional
	public void cancelar(UUID id, String tokenAcceso) {
		if (clienteAuth.tieneConsentimiento(tokenAcceso)) {
			throw new ErrorDeNegocio(409, CUENTA_EN_USO);
		}
		usuarios.borrarSinUso(id);
		cuentas.eliminar(id);
	}

}
