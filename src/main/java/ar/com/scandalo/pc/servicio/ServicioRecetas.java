package ar.com.scandalo.pc.servicio;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.pc.dominio.Receta;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Filtro;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Orden;
import ar.com.scandalo.pc.repositorio.RepositorioRecetas;
import ar.com.scandalo.pc.repositorio.RepositorioRecetas.Tarjeta;
import ar.com.scandalo.pc.servicio.ServicioPlatos.Consulta;

/** Recetas para la cocina, sin costos ni precios (CU-25, PC-7). */
@Service
public class ServicioRecetas {

	public record Pagina(List<Tarjeta> platos, int total) {
	}

	private final RepositorioRecetas recetas;

	public ServicioRecetas(RepositorioRecetas recetas) {
		this.recetas = recetas;
	}

	/** Solo los platos activos, aunque se pidan otros. */
	@Transactional(readOnly = true)
	public Pagina listar(NegocioActivo negocio, Consulta c) {
		Filtro f = ServicioPlatos.filtro(c);
		if (f.orden() != Orden.NOMBRE) {
			// El orden por margen ya dice algo de los costos.
			negocio.exigirRol(Rol.ENCARGADO);
		}
		return new Pagina(
				recetas.listar(negocio.negocioId(), f.buscar(), f.categoria(), c.tamano(),
						(c.pagina() - 1L) * c.tamano()),
				recetas.contar(negocio.negocioId(), f.buscar(), f.categoria()));
	}

	@Transactional(readOnly = true)
	public Receta ver(NegocioActivo negocio, UUID id) {
		return recetas.buscar(negocio.negocioId(), id).orElseThrow(ServicioPlatos::noExiste);
	}

}
