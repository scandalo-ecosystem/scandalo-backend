package ar.com.scandalo.sg.servicio;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.seguridad.Consentimientos;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios.Usuario;

/** Usuario autenticado (GET /me). */
@Service
public class ServicioUsuarios {

	private final RepositorioUsuarios usuarios;

	public ServicioUsuarios(RepositorioUsuarios usuarios) {
		this.usuarios = usuarios;
	}

	/**
	 * Devuelve el usuario y le suma la foto de Google si no tenía. Si falta la fila (el registro se cortó
	 * después de crear la cuenta en Supabase), la crea con el nombre y el consentimiento guardados en los
	 * metadatos de la cuenta; sin ese consentimiento no la crea.
	 */
	public Usuario actual(UUID id, String email, Map<String, Object> metadatos) {
		Usuario u = usuarios.buscar(id).orElseGet(() -> crear(id, email, metadatos == null ? Map.of() : metadatos));
		String foto = u.foto() == null ? DatosDeGoogle.foto(metadatos) : null;
		if (foto == null) {
			return u;
		}
		usuarios.completarFoto(id, foto);
		return new Usuario(u.id(), u.email(), u.nombre(), foto);
	}

	private Usuario crear(UUID id, String email, Map<String, Object> m) {
		if (!(m.get(Consentimientos.CLAVE) instanceof String consentimiento)) {
			throw new ErrorDeNegocio(403, Consentimientos.MENSAJE, List.of(Consentimientos.FALTA));
		}
		String correo = email.toLowerCase(Locale.ROOT);
		String nombre = m.get("nombre") instanceof String n && !n.isBlank() ? n : DatosDeGoogle.nombre(m, correo);
		usuarios.insertar(id, correo, nombre, Instant.parse(consentimiento));
		// Se vuelve a leer: pudo crearla otra solicitud. Si sigue faltando, el correo es de otra cuenta.
		return usuarios.buscar(id)
			.orElseThrow(() -> new IllegalStateException("El correo de la cuenta " + id + " ya está en otro usuario"));
	}

}
