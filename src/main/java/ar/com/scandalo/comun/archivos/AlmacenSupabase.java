package ar.com.scandalo.comun.archivos;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;


/**
 * Buckets de Supabase Storage. Usa la clave secreta, que nunca sale del backend. Las
 * rutas las arma el servicio con identificadores: no llevan caracteres que haya que escapar.
 */
@Component
public class AlmacenSupabase implements AlmacenArchivos {

	private static final int SEGUNDOS_ENLACE = 60;

	private static final int SEGUNDOS_IMAGENES = 3600;

	private record Firma(String signedURL) {
	}

	private record FirmaDeRuta(String path, String signedURL) {
	}

	private final RestClient http;

	private final String url;

	private final String claveSecreta;

	public AlmacenSupabase(RestClient.Builder builder, @Value("${scandalo.supabase.url}") String url,
			@Value("${scandalo.supabase.clave-secreta}") String claveSecreta) {
		this.http = builder.build();
		this.url = url.replaceAll("/+$", "") + "/storage/v1";
		this.claveSecreta = claveSecreta.strip();
	}

	@Override
	public void guardar(Bucket bucket, String ruta, Resource contenido, TipoArchivo tipo) {
		intentar("guardar", () -> pedir(HttpMethod.POST, "/object/" + bucket.nombre() + "/" + ruta)
			.contentType(MediaType.parseMediaType(tipo.mime()))
			.body(contenido)
			.retrieve()
			.toBodilessEntity());
	}

	@Override
	public void borrar(Bucket bucket, List<String> rutas) {
		intentar("borrar", () -> pedir(HttpMethod.DELETE, "/object/" + bucket.nombre())
			.contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("prefixes", rutas))
			.retrieve()
			.toBodilessEntity());
	}

	@Override
	public String enlace(Bucket bucket, String ruta) {
		Firma firma = intentar("firmar", () -> pedir(HttpMethod.POST, "/object/sign/" + bucket.nombre() + "/" + ruta)
			.contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("expiresIn", SEGUNDOS_ENLACE))
			.retrieve()
			.body(Firma.class));
		if (firma == null || firma.signedURL() == null) {
			throw new NoDisponible("Storage no devolvió el enlace", null);
		}
		return url + firma.signedURL();
	}

	@Override
	public Map<String, String> enlaces(Bucket bucket, Collection<String> rutas) {
		if (rutas.isEmpty()) {
			return Map.of();
		}
		FirmaDeRuta[] firmas = intentar("firmar", () -> pedir(HttpMethod.POST, "/object/sign/" + bucket.nombre())
			.contentType(MediaType.APPLICATION_JSON)
			.body(Map.of("expiresIn", SEGUNDOS_IMAGENES, "paths", rutas))
			.retrieve()
			.body(FirmaDeRuta[].class));
		if (firmas == null) {
			throw new NoDisponible("Storage no devolvió los enlaces", null);
		}
		return Arrays.stream(firmas)
			.filter(f -> f.signedURL() != null)
			.collect(Collectors.toMap(FirmaDeRuta::path, f -> url + f.signedURL(), (a, b) -> a));
	}

	private RestClient.RequestBodySpec pedir(HttpMethod metodo, String camino) {
		return http.method(metodo)
			.uri(url + camino)
			.header("apikey", claveSecreta)
			.header("Authorization", "Bearer " + claveSecreta);
	}

	private <T> T intentar(String accion, Supplier<T> pedido) {
		if (claveSecreta.isEmpty()) {
			throw new NoDisponible("Falta SUPABASE_CLAVE_SECRETA: no se puede " + accion + " archivos", null);
		}
		try {
			return pedido.get();
		}
		catch (RestClientException e) {
			throw new NoDisponible("Storage no pudo " + accion + " el archivo", e);
		}
	}

}
