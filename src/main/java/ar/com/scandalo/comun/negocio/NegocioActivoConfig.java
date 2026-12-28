package ar.com.scandalo.comun.negocio;

import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import ar.com.scandalo.comun.seguridad.RepositorioControles;

/**
 * Registra el resolvedor del negocio activo en Spring MVC. El repositorio se pide al resolver, para
 * que las pruebas de controlador que no lo usan no tengan que cargarlo.
 */
@Configuration
public class NegocioActivoConfig implements WebMvcConfigurer {

	private final ObjectProvider<RepositorioControles> controles;

	public NegocioActivoConfig(ObjectProvider<RepositorioControles> controles) {
		this.controles = controles;
	}

	@Override
	public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
		resolvers.add(new ResolvedorNegocioActivo(controles::getObject));
	}

}
