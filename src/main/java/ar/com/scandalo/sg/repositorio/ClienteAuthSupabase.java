package ar.com.scandalo.sg.repositorio;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.seguridad.Consentimientos;
import ar.com.scandalo.sg.servicio.ClienteAuth;
import ar.com.scandalo.sg.servicio.ServicioRecuperacion;
import ar.com.scandalo.sg.servicio.ServicioRegistro;

/**
 * Adaptador de Supabase Auth con la clave publicable (Arquitectura, seguridad): alta, ingreso con
 * contraseña, renovación, reenvío del correo de verificación, recuperación de la contraseña y cierre de
 * sesión. Los correos llevan
 * el enlace a {web}/ingresar?verificada=1 (SG-1.1).
 */
@Component
public class ClienteAuthSupabase implements ClienteAuth {

	static final String SERVICIO_NO_DISPONIBLE = "No pudimos crear la cuenta. Intentá nuevamente en unos minutos.";

	static final String INGRESO_NO_DISPONIBLE = "No pudimos iniciar la sesión. Intentá nuevamente en unos minutos.";

	static final String SESION_VENCIDA = "La sesión venció. Ingresá de nuevo.";

	private static final Logger log = LoggerFactory.getLogger(ClienteAuthSupabase.class);

	private final RestClient http;

	private final String url;

	private final String clavePublica;

	private final String destinoVerificacion;

	private final String destinoRecuperacion;

	public ClienteAuthSupabase(RestClient.Builder builder, @Value("${scandalo.supabase.url}") String url,
			@Value("${scandalo.supabase.clave-publica}") String clavePublica,
			@Value("${scandalo.web.url}") String webUrl) {
		this.http = builder.build();
		this.url = url.replaceAll("/+$", "");
		this.clavePublica = clavePublica;
		this.destinoVerificacion = webUrl.replaceAll("/+$", "") + "/ingresar?verificada=1";
		this.destinoRecuperacion = webUrl.replaceAll("/+$", "") + "/nueva-contrasena";
	}

	private URI uri(String ruta, String parametro, String valor) {
		UriComponentsBuilder b = UriComponentsBuilder.fromUriString(url + ruta);
		if (parametro != null) {
			b.queryParam(parametro, valor);
		}
		return b.encode().build().toUri();
	}

	private static String cuerpo(ClientHttpResponse res) throws IOException {
		return new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8);
	}

	@Override
	@SuppressWarnings("unchecked")
	public UUID registrar(String email, String contrasena, String nombre, Instant consentimiento) {
		Map<String, Object> pedido = Map.of("email", email, "password", contrasena, "data",
				Map.of("nombre", nombre, "consentimiento_at", consentimiento.toString()));
		Map<String, Object> respuesta;
		try {
			respuesta = http.post()
				.uri(uri("/auth/v1/signup", "redirect_to", destinoVerificacion))
				.header("apikey", clavePublica)
				.contentType(MediaType.APPLICATION_JSON)
				.body(pedido)
				.retrieve()
				.onStatus(HttpStatusCode::isError, (req, res) -> {
					String detalle = cuerpo(res);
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

	@Override
	public Ingreso ingresar(String email, String contrasena) {
		Resultado[] fallo = new Resultado[1];
		Map<?, ?> respuesta;
		try {
			respuesta = http.post()
				.uri(uri("/auth/v1/token", "grant_type", "password"))
				.header("apikey", clavePublica)
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("email", email, "password", contrasena))
				.retrieve()
				.onStatus(HttpStatusCode::isError, (req, res) -> {
					String detalle = cuerpo(res);
					if (detalle.contains("email_not_confirmed")) {
						fallo[0] = Resultado.SIN_VERIFICAR;
					}
					else if (detalle.contains("invalid_credentials") || detalle.contains("invalid_grant")) {
						fallo[0] = Resultado.CREDENCIALES_INVALIDAS;
					}
					else {
						log.warn("Supabase Auth rechazó el ingreso: {} {}", res.getStatusCode().value(), detalle);
						throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
					}
				})
				.body(Map.class);
		}
		catch (RestClientException e) {
			log.warn("Supabase Auth no respondió al ingreso", e);
			throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
		}
		if (fallo[0] != null) {
			return new Ingreso(fallo[0], null);
		}
		return new Ingreso(Resultado.CORRECTO, sesion(respuesta, INGRESO_NO_DISPONIBLE, 503));
	}

	@Override
	public Sesion renovar(String tokenRenovacion) {
		Map<?, ?> respuesta;
		try {
			respuesta = http.post()
				.uri(uri("/auth/v1/token", "grant_type", "refresh_token"))
				.header("apikey", clavePublica)
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("refresh_token", tokenRenovacion))
				.retrieve()
				.onStatus(HttpStatusCode::is4xxClientError, (req, res) -> {
					throw new ErrorDeNegocio(401, SESION_VENCIDA);
				})
				.onStatus(HttpStatusCode::is5xxServerError, (req, res) -> {
					throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
				})
				.body(Map.class);
		}
		catch (RestClientException e) {
			log.warn("Supabase Auth no respondió a la renovación", e);
			throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
		}
		return sesion(respuesta, SESION_VENCIDA, 401);
	}

	@Override
	public void reenviarVerificacion(String email) {
		try {
			http.post()
				.uri(uri("/auth/v1/resend", "redirect_to", destinoVerificacion))
				.header("apikey", clavePublica)
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("type", "signup", "email", email))
				.retrieve()
				.onStatus(HttpStatusCode::isError, (req, res) -> {
					log.warn("Supabase Auth rechazó el reenvío: {} {}", res.getStatusCode().value(), cuerpo(res));
					throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
				})
				.toBodilessEntity();
		}
		catch (RestClientException e) {
			log.warn("Supabase Auth no respondió al reenvío", e);
			throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
		}
	}

	@Override
	public void recuperar(String email) {
		try {
			http.post()
				.uri(uri("/auth/v1/recover", "redirect_to", destinoRecuperacion))
				.header("apikey", clavePublica)
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("email", email))
				.retrieve()
				.onStatus(HttpStatusCode::isError, (req, res) -> {
					log.warn("Supabase Auth rechazó la recuperación: {} {}", res.getStatusCode().value(), cuerpo(res));
					throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
				})
				.toBodilessEntity();
		}
		catch (RestClientException e) {
			log.warn("Supabase Auth no respondió a la recuperación", e);
			throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
		}
	}

	@Override
	public String cambiarContrasena(String tokenAcceso, String contrasena) {
		Map<?, ?> usuario;
		try {
			usuario = http.put()
				.uri(uri("/auth/v1/user", null, null))
				.header("apikey", clavePublica)
				.header("Authorization", "Bearer " + tokenAcceso)
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("password", contrasena))
				.retrieve()
				.onStatus(HttpStatusCode::isError, (req, res) -> {
					int estado = res.getStatusCode().value();
					String detalle = cuerpo(res);
					if (detalle.contains("same_password")) {
						throw new ErrorDeNegocio(400, ServicioRecuperacion.CONTRASENA_REPETIDA);
					}
					if (estado == 401 || estado == 403 || detalle.contains("session_not_found")
							|| detalle.contains("bad_jwt")) {
						throw new ErrorDeNegocio(401, ServicioRecuperacion.ENLACE_VENCIDO);
					}
					log.warn("Supabase Auth rechazó el cambio de contraseña: {} {}", estado, detalle);
					throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
				})
				.body(Map.class);
		}
		catch (RestClientException e) {
			log.warn("Supabase Auth no respondió al cambio de contraseña", e);
			throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
		}
		if (usuario == null || usuario.get("email") == null) {
			throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
		}
		return usuario.get("email").toString();
	}

	@Override
	public void guardarConsentimiento(String tokenAcceso, Instant consentimiento) {
		cuenta(HttpMethod.PUT, tokenAcceso, Map.of("data", Map.of(Consentimientos.CLAVE, consentimiento.toString())));
	}

	@Override
	public boolean tieneConsentimiento(String tokenAcceso) {
		Map<?, ?> usuario = cuenta(HttpMethod.GET, tokenAcceso, null);
		return usuario.get("user_metadata") instanceof Map<?, ?> m && m.get(Consentimientos.CLAVE) != null;
	}

	/** Lee o modifica la cuenta de la persona con su propio token. */
	private Map<?, ?> cuenta(HttpMethod metodo, String tokenAcceso, Map<String, Object> cambios) {
		Map<?, ?> usuario;
		try {
			var pedido = http.method(metodo)
				.uri(uri("/auth/v1/user", null, null))
				.header("apikey", clavePublica)
				.header("Authorization", "Bearer " + tokenAcceso);
			if (cambios != null) {
				pedido.contentType(MediaType.APPLICATION_JSON).body(cambios);
			}
			usuario = pedido.retrieve().onStatus(HttpStatusCode::isError, (req, res) -> {
				int estado = res.getStatusCode().value();
				if (estado == 401 || estado == 403) {
					throw new ErrorDeNegocio(401, SESION_VENCIDA);
				}
				log.warn("Supabase Auth rechazó {} de la cuenta: {} {}", metodo, estado, cuerpo(res));
				throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
			}).body(Map.class);
		}
		catch (RestClientException e) {
			log.warn("Supabase Auth no respondió a {} de la cuenta", metodo, e);
			throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
		}
		if (usuario == null) {
			throw new ErrorDeNegocio(503, INGRESO_NO_DISPONIBLE);
		}
		return usuario;
	}

	@Override
	public void salir(String tokenAcceso) {
		try {
			http.post()
				.uri(uri("/auth/v1/logout", "scope", "local"))
				.header("apikey", clavePublica)
				.header("Authorization", "Bearer " + tokenAcceso)
				.retrieve()
				.onStatus(HttpStatusCode::isError, (req, res) -> {
					// Un token ya revocado o vencido no impide cerrar la sesión en el dispositivo.
					log.info("Supabase Auth respondió {} al cierre de sesión", res.getStatusCode().value());
				})
				.toBodilessEntity();
		}
		catch (RestClientException e) {
			log.warn("Supabase Auth no respondió al cierre de sesión", e);
		}
	}

	private static Sesion sesion(Map<?, ?> r, String mensaje, int estado) {
		if (r == null || r.get("access_token") == null || r.get("refresh_token") == null
				|| !(r.get("user") instanceof Map<?, ?> u) || u.get("id") == null) {
			throw new ErrorDeNegocio(estado, mensaje);
		}
		long expira = r.get("expires_at") instanceof Number n ? n.longValue()
				: Instant.now().getEpochSecond() + ((Number) r.get("expires_in")).longValue();
		return new Sesion(r.get("access_token").toString(), r.get("refresh_token").toString(),
				Instant.ofEpochSecond(expira), UUID.fromString(u.get("id").toString()));
	}

}
