package ar.com.scandalo.comun.seguridad;

import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Un token emitido antes de la baja sigue siendo válido hasta que vence: toda solicitud con sesión
 * comprueba que la cuenta no esté eliminada y responde 401 (SG-7). También exige la aceptación de los
 * documentos legales, con 403, salvo para aceptarlos, cancelar o cerrar la sesión (SG-1).
 */
@Configuration
public class CuentaVigenteConfig implements WebMvcConfigurer {

	public static final String CUENTA_ELIMINADA = "Esta cuenta fue eliminada.";

	private static final Set<String> SIN_CONSENTIMIENTO = Set.of("/me/consentimiento", "/auth/salir");

	private final ObjectProvider<RepositorioControles> controles;

	/** Con ObjectProvider, las pruebas de controlador no tienen que cargar el repositorio. */
	public CuentaVigenteConfig(ObjectProvider<RepositorioControles> controles) {
		this.controles = controles;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registro) {
		registro.addInterceptor(new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
				Authentication a = SecurityContextHolder.getContext().getAuthentication();
				if (a != null && a.getPrincipal() instanceof Jwt jwt) {
					controles.ifAvailable(r -> {
						Controles c = Controles.de(req, jwt, r);
						if (c.eliminada()) {
							throw new ErrorDeNegocio(401, CUENTA_ELIMINADA);
						}
						if (!SIN_CONSENTIMIENTO.contains(req.getRequestURI())
								&& Consentimientos.pendiente(jwt, c::existe)) {
							throw new ErrorDeNegocio(403, Consentimientos.MENSAJE, List.of(Consentimientos.FALTA));
						}
					});
				}
				return true;
			}
		});
	}

}
