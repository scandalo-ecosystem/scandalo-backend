package ar.com.scandalo.comun.config;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Orígenes de la aplicación web que pueden llamar a la API (local y Vercel). */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

	private final List<String> origenes;

	public CorsConfig(@Value("${scandalo.cors.origenes}") List<String> origenes) {
		this.origenes = origenes;
	}

	@Override
	public void addCorsMappings(CorsRegistry registry) {
		registry.addMapping("/**")
			.allowedOrigins(origenes.toArray(String[]::new))
			.allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE")
			.allowedHeaders("Authorization", "Content-Type", "X-Negocio-Id")
			// La web guarda las descargas con el nombre que les puso el backend (RD-4).
			.exposedHeaders("Content-Disposition");
	}

}
