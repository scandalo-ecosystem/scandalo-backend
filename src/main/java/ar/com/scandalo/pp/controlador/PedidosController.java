package ar.com.scandalo.pp.controlador;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.pp.dominio.CanalEnvio;
import ar.com.scandalo.pp.repositorio.RepositorioPedidos.Pendiente;
import ar.com.scandalo.pp.repositorio.RepositorioPedidos.Resumen;
import ar.com.scandalo.pp.servicio.ServicioPedidos;
import ar.com.scandalo.pp.servicio.ServicioPedidos.Calculo;
import ar.com.scandalo.pp.servicio.ServicioPedidos.DatosPedido;
import ar.com.scandalo.pp.servicio.ServicioPedidos.Detalle;
import ar.com.scandalo.pp.servicio.ServicioPedidos.Sugerencia;
import ar.com.scandalo.pp.servicio.ServicioRecepcion;

/** Pantalla Nuevo pedido (CU-14, CU-15, PP-3, PP-4). */
@RestController
public class PedidosController {

	/** Desde un proveedor, desde un insumo con stock bajo o los dos. */
	public record PedidoDeSugerencia(UUID proveedorId, UUID ingredienteId) {
	}

	public record Creado(UUID id) {
	}

	/** {@code mensaje}: el que se vio en pantalla. */
	public record DatosEnvio(CanalEnvio canal, String mensaje) {
	}

	/** {@code enlace} es null si salió por correo. */
	public record Enviado(String enlace) {
	}

	private final ServicioPedidos pedidos;

	private final ServicioRecepcion recepcion;

	public PedidosController(ServicioPedidos pedidos, ServicioRecepcion recepcion) {
		this.pedidos = pedidos;
		this.recepcion = recepcion;
	}

	@PostMapping("/pedidos/sugerido")
	public Sugerencia sugerir(NegocioActivo negocio, @RequestBody PedidoDeSugerencia d) {
		return pedidos.sugerir(negocio, d.proveedorId(), d.ingredienteId());
	}

	@PostMapping("/pedidos/calculo")
	public Calculo calcular(NegocioActivo negocio, @RequestBody DatosPedido datos) {
		return pedidos.calcular(negocio, datos);
	}

	@GetMapping("/pedidos")
	public List<Resumen> ultimos(NegocioActivo negocio, @RequestParam UUID proveedorId) {
		return pedidos.ultimos(negocio, proveedorId);
	}

	/** Enviados que todavía no llegaron, para elegir al revisar un comprobante (PP-5). */
	@GetMapping("/pedidos/pendientes")
	public List<Pendiente> pendientes(NegocioActivo negocio, @RequestParam UUID proveedorId) {
		return recepcion.pendientes(negocio, proveedorId);
	}

	@PostMapping("/pedidos")
	@ResponseStatus(HttpStatus.CREATED)
	public Creado crear(NegocioActivo negocio, @RequestBody DatosPedido datos) {
		return new Creado(pedidos.crear(negocio, datos));
	}

	@GetMapping("/pedidos/{id}")
	public Detalle ver(NegocioActivo negocio, @PathVariable UUID id) {
		return pedidos.ver(negocio, id);
	}

	@PutMapping("/pedidos/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void modificar(NegocioActivo negocio, @PathVariable UUID id, @RequestBody DatosPedido datos) {
		pedidos.modificar(negocio, id, datos);
	}

	@DeleteMapping("/pedidos/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void eliminar(NegocioActivo negocio, @PathVariable UUID id) {
		pedidos.eliminar(negocio, id);
	}

	@PostMapping("/pedidos/{id}/enviar")
	public Enviado enviar(NegocioActivo negocio, @PathVariable UUID id, @RequestBody DatosEnvio datos) {
		return new Enviado(pedidos.enviar(negocio, id, datos.canal(), datos.mensaje()));
	}

	/** «No lo mandé»: vuelve a borrador. */
	@PostMapping("/pedidos/{id}/reabrir")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void reabrir(NegocioActivo negocio, @PathVariable UUID id) {
		pedidos.reabrir(negocio, id);
	}

}
