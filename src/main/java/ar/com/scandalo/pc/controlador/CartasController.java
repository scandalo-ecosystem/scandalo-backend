package ar.com.scandalo.pc.controlador;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.pc.dominio.Carta.Estado;
import ar.com.scandalo.pc.dominio.Carta.Leido;
import ar.com.scandalo.pc.servicio.ServicioCartas;
import ar.com.scandalo.pc.servicio.ServicioCartas.DatosRevisado;

/** Importación de la carta desde un menú (CU-24, PC-6). */
@RestController
public class CartasController {

	public record Importada(UUID id) {
	}

	/** {@code motivo}, solo si no se pudo leer. */
	public record CartaEnCurso(UUID id, Estado estado, String motivo, Instant cargada, List<Leido> platos) {
	}

	public record Revision(List<DatosRevisado> platos) {
	}

	public record Creados(int creados) {
	}

	private final ServicioCartas cartas;

	public CartasController(ServicioCartas cartas) {
		this.cartas = cartas;
	}

	@PostMapping(path = "/cartas/importar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.ACCEPTED)
	public Importada importar(NegocioActivo negocio, @RequestParam MultipartFile archivo) {
		return new Importada(cartas.importar(negocio, archivo.getResource()));
	}

	/** 204 si no hay ninguna. */
	@GetMapping("/cartas/actual")
	public ResponseEntity<CartaEnCurso> actual(NegocioActivo negocio) {
		return cartas.actual(negocio)
			.map(c -> ResponseEntity.ok(new CartaEnCurso(c.id(), c.estado(), c.motivo(), c.cargada(), c.platos())))
			.orElseGet(() -> ResponseEntity.noContent().build());
	}

	@PostMapping("/cartas/{id}/confirmar")
	public Creados confirmar(NegocioActivo negocio, @PathVariable UUID id, @RequestBody Revision revision) {
		return new Creados(cartas.confirmar(negocio, id, revision.platos()));
	}

	@DeleteMapping("/cartas/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void descartar(NegocioActivo negocio, @PathVariable UUID id) {
		cartas.descartar(negocio, id);
	}

}
