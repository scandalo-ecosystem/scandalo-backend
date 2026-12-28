package ar.com.scandalo.sg.controlador;

import java.lang.reflect.Type;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import ar.com.scandalo.comun.seguridad.Controles;
import ar.com.scandalo.comun.seguridad.RepositorioControles;
import ar.com.scandalo.sg.servicio.ServicioDesarrolladores;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Aplica la lista de desarrolladores en el servidor, porque la pantalla de la web se puede saltear: a
 * las solicitudes públicas con correo ({@link ConCorreo}) y a toda solicitud con sesión, salvo cerrarla.
 */
@RestControllerAdvice
public class ControlDesarrolladores extends RequestBodyAdviceAdapter implements WebMvcConfigurer {

	private final ObjectProvider<ServicioDesarrolladores> desarrolladores;

	private final ObjectProvider<RepositorioControles> controles;

	/** Con ObjectProvider, las pruebas de controlador no tienen que cargar el servicio. */
	public ControlDesarrolladores(ObjectProvider<ServicioDesarrolladores> desarrolladores,
			ObjectProvider<RepositorioControles> controles) {
		this.desarrolladores = desarrolladores;
		this.controles = controles;
	}

	@Override
	public boolean supports(MethodParameter parametro, Type tipo, Class<? extends HttpMessageConverter<?>> conversor) {
		return tipo instanceof Class<?> c && ConCorreo.class.isAssignableFrom(c);
	}

	@Override
	public Object afterBodyRead(Object cuerpo, HttpInputMessage entrada, MethodParameter parametro, Type tipo,
			Class<? extends HttpMessageConverter<?>> conversor) {
		String email = ((ConCorreo) cuerpo).email();
		// Sin correo, responde la validación del controlador.
		if (email != null && !email.isBlank()) {
			String navegador = entrada.getHeaders().getFirst(HttpHeaders.USER_AGENT);
			desarrolladores.ifAvailable(d -> d.controlarCorreo(email, navegador));
		}
		return cuerpo;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registro) {
		registro.addInterceptor(new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
				Authentication a = SecurityContextHolder.getContext().getAuthentication();
				if (a != null && a.getPrincipal() instanceof Jwt jwt) {
					desarrolladores.ifAvailable(d -> d.controlarSesion(jwt.getClaimAsString("email"),
							Controles.de(req, jwt, controles.getObject()).desarrollador(),
							sesionId(jwt.getClaimAsString("session_id")), req.getHeader(HttpHeaders.USER_AGENT)));
				}
				return true;
			}
		}).excludePathPatterns("/auth/salir");
	}

	private static UUID sesionId(String valor) {
		return valor == null ? null : UUID.fromString(valor);
	}

}
