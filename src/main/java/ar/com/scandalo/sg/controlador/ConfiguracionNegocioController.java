package ar.com.scandalo.sg.controlador;

import java.util.Set;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.sg.servicio.ServicioConfiguracionNegocio;
import ar.com.scandalo.sg.servicio.ServicioNegocios.DatosNegocio;

/** Configuración del negocio (SG-2, SG-7, SG-8). */
@RestController
public class ConfiguracionNegocioController {

	/** La moneda es obligatoria: el valor por defecto del alta cambiaría la de un negocio en dólares. */
	public record SolicitudDatos(String nombre, String rubro, String cuit, @NotBlank String moneda) {
	}

	/** {@code quitar}: personas e invitaciones que se avisó que pierden el acceso. */
	public record SolicitudPlan(@NotNull Plan plan, @Size(max = 100) Set<@NotNull UUID> quitar) {
	}

	public record SolicitudEliminar(@NotBlank @Size(max = 200) String nombre) {
	}

	private final ServicioConfiguracionNegocio configuracion;

	public ConfiguracionNegocioController(ServicioConfiguracionNegocio configuracion) {
		this.configuracion = configuracion;
	}

	@PutMapping("/negocios/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void modificar(NegocioActivo activo, @PathVariable UUID id, @Valid @RequestBody SolicitudDatos s) {
		configuracion.modificar(activo.exigirMismo(id), new DatosNegocio(s.nombre(), s.rubro(), s.cuit(), s.moneda(), null));
	}

	@PutMapping("/negocios/{id}/plan")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void cambiarPlan(NegocioActivo activo, @PathVariable UUID id, @Valid @RequestBody SolicitudPlan s) {
		configuracion.cambiarPlan(activo.exigirMismo(id), s.plan(), s.quitar() == null ? Set.of() : s.quitar());
	}

	@GetMapping("/negocios/{id}/descarga")
	public ResponseEntity<byte[]> descargar(NegocioActivo activo, @PathVariable UUID id) {
		return ResponseEntity.ok()
			.header(HttpHeaders.CONTENT_TYPE, "application/zip")
			.header(HttpHeaders.CACHE_CONTROL, "no-store")
			.body(configuracion.descargar(activo.exigirMismo(id)));
	}

	@DeleteMapping("/negocios/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void eliminar(NegocioActivo activo, @PathVariable UUID id, @Valid @RequestBody SolicitudEliminar s) {
		configuracion.eliminar(activo.exigirMismo(id), s.nombre());
	}

}
