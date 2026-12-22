package ar.com.scandalo.sg.servicio;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios.Usuario;

/** Usuario autenticado (GET /me). */
@Service
public class ServicioUsuarios {

	private final RepositorioUsuarios usuarios;

	private final Clock reloj;

	public ServicioUsuarios(RepositorioUsuarios usuarios, Clock reloj) {
		this.usuarios = usuarios;
		this.reloj = reloj;
	}

	/**
	 * Devuelve el usuario. Si falta la fila (el registro se cortó después de crear la cuenta en Supabase),
	 * la crea con el nombre y el consentimiento que el registro guardó en los metadatos de la cuenta.
	 */
	public Usuario actual(UUID id, String email, Map<String, Object> metadatos) {
		return usuarios.buscar(id).orElseGet(() -> {
			Map<String, Object> m = metadatos == null ? Map.of() : metadatos;
			String correo = email.toLowerCase(Locale.ROOT);
			String nombre = m.get("nombre") instanceof String n && !n.isBlank() ? n : correo.substring(0, correo.indexOf('@'));
			Instant consentimiento = m.get("consentimiento_at") instanceof String c ? Instant.parse(c) : reloj.instant();
			usuarios.insertar(id, correo, nombre, consentimiento);
			// Se vuelve a leer: pudo crearla otra solicitud. Si sigue faltando, el correo es de otra cuenta.
			return usuarios.buscar(id)
				.orElseThrow(() -> new IllegalStateException("El correo de la cuenta " + id + " ya está en otro usuario"));
		});
	}

}
