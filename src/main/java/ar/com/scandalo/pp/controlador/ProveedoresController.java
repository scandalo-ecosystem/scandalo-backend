package ar.com.scandalo.pp.controlador;

import java.time.LocalDate;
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
import ar.com.scandalo.pp.dominio.Proveedor;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.Compras;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.Comprobante;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.InsumoProvisto;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.Opcion;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.Renglon;
import ar.com.scandalo.pp.servicio.ServicioProveedores;
import ar.com.scandalo.pp.servicio.ServicioProveedores.DatosProveedor;
import ar.com.scandalo.pp.servicio.ServicioProveedores.Detalle;
import ar.com.scandalo.pp.servicio.ServicioProveedores.Pagina;

/** Pantalla Proveedores (CU-13, PP-1, PP-2). */
@RestController
public class ProveedoresController {

	public record RenglonProveedor(UUID id, String razonSocial, String cuit, String telefono, String email,
			boolean activo, int insumos, LocalDate ultimaCompra) {
	}

	public record PaginaProveedores(List<RenglonProveedor> proveedores, int encontrados, int total, int activos) {
	}

	public record DetalleProveedor(UUID id, String razonSocial, String cuit, String telefono, String email,
			String rubro, String observaciones, boolean activo, List<InsumoProvisto> insumos,
			List<Comprobante> comprobantes, boolean eliminable) {
	}

	public record Creado(UUID id) {
	}

	public record Estado(boolean activo) {
	}

	private final ServicioProveedores proveedores;

	public ProveedoresController(ServicioProveedores proveedores) {
		this.proveedores = proveedores;
	}

	@GetMapping("/proveedores")
	public PaginaProveedores listar(NegocioActivo negocio, @RequestParam(defaultValue = "") String buscar,
			@RequestParam(defaultValue = "") String estado, @RequestParam(defaultValue = "1") int pagina) {
		Pagina p = proveedores.listar(negocio, buscar, estado, pagina);
		return new PaginaProveedores(p.proveedores().stream().map(ProveedoresController::para).toList(),
				p.encontrados(), p.totales().total(), p.totales().activos());
	}

	@GetMapping("/proveedores/compras")
	public List<Compras> compras(NegocioActivo negocio) {
		return proveedores.compras(negocio);
	}

	@GetMapping("/proveedores/activos")
	public List<Opcion> activos(NegocioActivo negocio) {
		return proveedores.activos(negocio);
	}

	@GetMapping("/proveedores/{id}")
	public DetalleProveedor ver(NegocioActivo negocio, @PathVariable UUID id) {
		Detalle d = proveedores.ver(negocio, id);
		Proveedor p = d.proveedor();
		return new DetalleProveedor(p.id(), p.razonSocial(), p.cuit(), p.telefono(), p.email(), p.rubro(),
				p.observaciones(), p.activo(), d.insumos(), d.comprobantes(), d.eliminable());
	}

	@PostMapping("/proveedores")
	@ResponseStatus(HttpStatus.CREATED)
	public Creado crear(NegocioActivo negocio, @RequestBody DatosProveedor datos) {
		return new Creado(proveedores.crear(negocio, datos));
	}

	@PutMapping("/proveedores/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void modificar(NegocioActivo negocio, @PathVariable UUID id, @RequestBody DatosProveedor datos) {
		proveedores.modificar(negocio, id, datos);
	}

	@PutMapping("/proveedores/{id}/estado")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void cambiarEstado(NegocioActivo negocio, @PathVariable UUID id, @RequestBody Estado estado) {
		proveedores.cambiarEstado(negocio, id, estado.activo());
	}

	@PutMapping("/proveedores/{id}/ingredientes")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void guardarInsumos(NegocioActivo negocio, @PathVariable UUID id, @RequestBody List<UUID> insumos) {
		proveedores.guardarInsumos(negocio, id, insumos);
	}

	@DeleteMapping("/proveedores/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void eliminar(NegocioActivo negocio, @PathVariable UUID id) {
		proveedores.eliminar(negocio, id);
	}

	private static RenglonProveedor para(Renglon r) {
		Proveedor p = r.proveedor();
		return new RenglonProveedor(p.id(), p.razonSocial(), p.cuit(), p.telefono(), p.email(), p.activo(),
				r.insumos(), r.ultimaCompra());
	}

}
