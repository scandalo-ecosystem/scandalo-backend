package ar.com.scandalo.sg.repositorio;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.servicio.ClienteAuth;
import ar.com.scandalo.sg.servicio.ServicioRegistro;

/**
 * Adaptador de Supabase Auth: alta con POST /auth/v1/signup y la clave publicable. Supabase envía el
 * correo de verificación con el enlace a {web}/ingresar?verificada=1 (SG-1.1).
 */
@Component
public class ClienteAuthSupabase implements ClienteAuth {

	static final String SERVICIO_NO_DISPONIBLE = "No pudimos crear la cuenta. Intentá nuevamente en unos minutos.";

	private static final Logger log = LoggerFactory.getLogger(ClienteAuthSupabase.class);

	private final RestClient http;

	private final String url;

	private final String clavePublica;

	private final String webUrl;

	public ClienteAuthSupabase(RestClient.Builder builder, @Value("${scandalo.supabase.url}") String url,
			@Value("${scandalo.supabase.clave-publica}") String clavePublica,
			@Value("${scandalo.web.url}") String webUrl) {
		this.http = builder.build();
		this.url = url.replaceAll("/+$", "");
		this.clavePublica = clavePublica;
		this.webUrl = webUrl.replaceAll("/+$", "");
	}

	@Override
	@SuppressWarnings("unchecked")
	public UUID registrar(String email, String contrasena, String nombre) {
		URI destino = UriComponentsBuilder.fromUriString(url + "/auth/v1/signup")
			.queryParam("redirect_to", webUrl + "/ingresar?verificada=1")
			.encode()
			.build()
			.toUri();
		Map<String, Object> cuerpo = Map.of("email", email, "password", contrasena, "data", Map.of("nombre", nombre));
		Map<String, Object> respuesta;
		try {
			respuesta = http.post()
				.uri(destino)
				.header("apikey", clavePublica)
				.contentType(MediaType.APPLICATION_JSON)
				.body(cuerpo)
				.retrieve()
				.onStatus(HttpStatusCode::isError, (req, res) -> {
					String detalle = new String(res.getBody().readAllBytes());
					if (detalle.contains("user_already_exists")) {
						throw new ErrorDeNegocio(409, ServicioRegistro.CORREO_REGISTRADO);
					}
					log.warn("Supabase Auth rechazó el registro: {} {}", res.getStatusCode().value(), detalle);
					throw new ErrorDeNegocio(503, SERVICIO_NO_DISPONIBLE);
				})
				.body(Map.class);
		}
		catch (RestClientException e) {
			log.warn("Supabase Auth no respondió al registro", e);
			throw new ErrorDeNegocio(503, SERVICIO_NO_DISPONIBLE);
		}
		Map<String, Object> usuario = respuesta != null && respuesta.get("user") instanceof Map<?, ?> u
				? (Map<String, Object>) u : respuesta;
		if (usuario == null || usuario.get("id") == null) {
			throw new ErrorDeNegocio(503, SERVICIO_NO_DISPONIBLE);
		}
		// Supabase oculta los correos ya confirmados devolviendo un usuario sin identidades.
		if (usuario.get("identities") instanceof List<?> identidades && identidades.isEmpty()) {
			throw new ErrorDeNegocio(409, ServicioRegistro.CORREO_REGISTRADO);
		}
		return UUID.fromString(usuario.get("id").toString());
	}

}
