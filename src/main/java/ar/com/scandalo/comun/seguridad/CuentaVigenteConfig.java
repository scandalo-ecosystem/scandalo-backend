package ar.com.scandalo.comun.seguridad;

import java.util.UUID;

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
 * comprueba que la cuenta no esté eliminada y responde 401 (SG-7).
 */
@Configuration
public class CuentaVigenteConfig implements WebMvcConfigurer {

	public static final String CUENTA_ELIMINADA = "Esta cuenta fue eliminada.";

	private final ObjectProvider<CuentasEliminadas> cuentas;

	/** Con ObjectProvider, las pruebas de controlador no tienen que cargar el repositorio. */
	public CuentaVigenteConfig(ObjectProvider<CuentasEliminadas> cuentas) {
		this.cuentas = cuentas;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registro) {
		registro.addInterceptor(new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
				Authentication a = SecurityContextHolder.getContext().getAuthentication();
				if (a != null && a.getPrincipal() instanceof Jwt jwt) {
					cuentas.ifAvailable(c -> {
						if (c.eliminada(UUID.fromString(jwt.getSubject()))) {
							throw new ErrorDeNegocio(401, CUENTA_ELIMINADA);
						}
					});
				}
				return true;
			}
		});
	}

}
