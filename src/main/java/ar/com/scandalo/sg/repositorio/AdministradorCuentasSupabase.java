package ar.com.scandalo.sg.repositorio;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.servicio.AdministradorCuentas;
import ar.com.scandalo.sg.servicio.ServicioPerfil;

/**
 * Borrado de cuentas en Supabase Auth. Es el único uso de la clave secreta, que nunca se escribe en el
 * log. Sin la clave cargada el backend arranca igual y la baja responde 503.
 */
@Component
public class AdministradorCuentasSupabase implements AdministradorCuentas {

	private static final Logger log = LoggerFactory.getLogger(AdministradorCuentasSupabase.class);

	private final RestClient http;

	private final String url;

	private final String claveSecreta;

	public AdministradorCuentasSupabase(RestClient.Builder builder, @Value("${scandalo.supabase.url}") String url,
			@Value("${scandalo.supabase.clave-secreta}") String claveSecreta) {
		this.http = builder.build();
		this.url = url.replaceAll("/+$", "");
		this.claveSecreta = claveSecreta.strip();
	}

	@Override
	public void eliminar(UUID usuarioId) {
		if (claveSecreta.isEmpty()) {
			log.error("Falta SUPABASE_CLAVE_SECRETA: no se pueden eliminar cuentas");
			throw new ErrorDeNegocio(503, ServicioPerfil.BAJA_NO_DISPONIBLE);
		}
		try {
			http.delete()
				.uri(url + "/auth/v1/admin/users/{id}", usuarioId)
				.header("apikey", claveSecreta)
				.header("Authorization", "Bearer " + claveSecreta)
				.retrieve()
				.onStatus(HttpStatusCode::isError, (req, res) -> {
					if (res.getStatusCode().value() != 404) {
						log.warn("Supabase Auth respondió {} al eliminar la cuenta {}", res.getStatusCode().value(),
								usuarioId);
						throw new ErrorDeNegocio(503, ServicioPerfil.BAJA_NO_DISPONIBLE);
					}
				})
				.toBodilessEntity();
		}
		catch (RestClientException e) {
			log.warn("Supabase Auth no respondió al eliminar la cuenta {}", usuarioId, e);
			throw new ErrorDeNegocio(503, ServicioPerfil.BAJA_NO_DISPONIBLE);
		}
	}

}
