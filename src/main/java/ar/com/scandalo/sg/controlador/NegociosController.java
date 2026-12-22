package ar.com.scandalo.sg.controlador;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NegocioDelUsuario;
import ar.com.scandalo.sg.servicio.ServicioNegocios;
import ar.com.scandalo.sg.servicio.ServicioNegocios.DatosNegocio;
import ar.com.scandalo.sg.servicio.ServicioUsuarios;

/** Alta del negocio, negocios del usuario y negocio activo (CU-04, SG-2, CP-12). */
@RestController
public class NegociosController {

	/** Lo que la web necesita de cada negocio. */
	public record RespuestaNegocio(UUID id, String nombre, String rubro, String cuit, String moneda, Plan plan,
			Rol rol) {
		static RespuestaNegocio de(NegocioDelUsuario n) {
			return new RespuestaNegocio(n.id(), n.nombre(), n.rubro().name(), n.cuit(), n.moneda().name(), n.plan(),
					n.rol());
		}
	}

	private final ServicioNegocios negocios;

	private final ServicioUsuarios usuarios;

	public NegociosController(ServicioNegocios negocios, ServicioUsuarios usuarios) {
		this.negocios = negocios;
		this.usuarios = usuarios;
	}

	@PostMapping("/negocios")
	@ResponseStatus(HttpStatus.CREATED)
	public RespuestaNegocio crear(@AuthenticationPrincipal Jwt jwt, @RequestBody DatosNegocio datos) {
		UUID usuario = UUID.fromString(jwt.getSubject());
		usuarios.actual(usuario, jwt.getClaimAsString("email"), jwt.getClaimAsMap("user_metadata"));
		return RespuestaNegocio.de(negocios.crear(usuario, datos));
	}

	@GetMapping("/me/negocios")
	public List<RespuestaNegocio> delUsuario(@AuthenticationPrincipal Jwt jwt) {
		return negocios.delUsuario(UUID.fromString(jwt.getSubject())).stream().map(RespuestaNegocio::de).toList();
	}

	@GetMapping("/negocios/{id}")
	public RespuestaNegocio uno(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return RespuestaNegocio.de(negocios.buscar(UUID.fromString(jwt.getSubject()), id));
	}

	/** Datos del negocio activo, validado contra la membresía (CP-12.2). */
	@GetMapping("/negocio")
	public RespuestaNegocio activo(NegocioActivo activo) {
		return RespuestaNegocio.de(negocios.buscar(activo.usuarioId(), activo.negocioId()));
	}

}
