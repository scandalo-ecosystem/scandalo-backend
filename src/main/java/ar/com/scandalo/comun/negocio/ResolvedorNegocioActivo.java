package ar.com.scandalo.comun.negocio;

import java.util.List;
import java.util.function.Supplier;

import org.springframework.core.MethodParameter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.seguridad.Controles;
import ar.com.scandalo.comun.seguridad.RepositorioControles;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Arma el {@link NegocioActivo} con la cabecera X-Negocio-Id y el usuario del JWT. Sin cabecera
 * válida → 400; negocio al que el usuario no pertenece → 403 (CP-12.2).
 */
public class ResolvedorNegocioActivo implements HandlerMethodArgumentResolver {

	public static final String SIN_NEGOCIO = "Elegí con qué negocio querés trabajar.";

	public static final String NEGOCIO_AJENO = "No tenés acceso a este negocio.";

	/** Detalle del 403: la web vuelve a pedir la lista de negocios (CU-05, S-2). */
	public static final String SIN_ACCESO = "sin_acceso";

	private final Supplier<RepositorioControles> controles;

	public ResolvedorNegocioActivo(Supplier<RepositorioControles> controles) {
		this.controles = controles;
	}

	@Override
	public boolean supportsParameter(MethodParameter parametro) {
		return parametro.getParameterType() == NegocioActivo.class;
	}

	@Override
	public NegocioActivo resolveArgument(MethodParameter parametro, ModelAndViewContainer mav,
			NativeWebRequest solicitud, WebDataBinderFactory binder) {
		HttpServletRequest pedido = solicitud.getNativeRequest(HttpServletRequest.class);
		if (Controles.negocio(pedido) == null) {
			throw new ErrorDeNegocio(400, SIN_NEGOCIO);
		}
		Jwt jwt = (Jwt) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
		NegocioActivo negocio = Controles.de(pedido, jwt, controles.get()).negocio();
		if (negocio == null) {
			throw new ErrorDeNegocio(403, NEGOCIO_AJENO, List.of(SIN_ACCESO));
		}
		return negocio;
	}

}
