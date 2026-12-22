package ar.com.scandalo.comun.negocio;

import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registra el resolvedor del negocio activo en Spring MVC. El repositorio se pide al resolver, para
 * que las pruebas de controlador que no lo usan no tengan que cargarlo.
 */
@Configuration
public class NegocioActivoConfig implements WebMvcConfigurer {

	private final ObjectProvider<RepositorioMembresias> membresias;

	public NegocioActivoConfig(ObjectProvider<RepositorioMembresias> membresias) {
		this.membresias = membresias;
	}

	@Override
	public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
		resolvers.add(new ResolvedorNegocioActivo(membresias::getObject));
	}

}
