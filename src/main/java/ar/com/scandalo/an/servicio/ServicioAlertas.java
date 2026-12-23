package ar.com.scandalo.an.servicio;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.an.dominio.Alerta;
import ar.com.scandalo.an.dominio.Severidad;
import ar.com.scandalo.an.dominio.TipoAlerta;
import ar.com.scandalo.an.repositorio.RepositorioAlertas;
import ar.com.scandalo.an.repositorio.RepositorioAlertas.Cantidades;
import ar.com.scandalo.an.repositorio.RepositorioAlertas.Filtro;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;

/** Bandeja de alertas: el Encargado no ve las de margen y el Cocinero, ninguna (CU-27, AN-2, AN-5). */
@Service
public class ServicioAlertas {

	public static final int TAMANO_MAXIMO = 100;

	/** Filtros tal como llegan de la web; vacíos o null no filtran. */
	public record Consulta(String tipo, String severidad, Boolean leida, boolean resuelta, int pagina, int tamano) {
	}

	/** {@code cantidades} cuenta las que no están resueltas, del tipo pedido. */
	public record Bandeja(List<Alerta> alertas, int total, Cantidades cantidades) {
	}

	private final RepositorioAlertas alertas;

	public ServicioAlertas(RepositorioAlertas alertas) {
		this.alertas = alertas;
	}

	@Transactional(readOnly = true)
	public Bandeja listar(NegocioActivo negocio, Consulta c) {
		List<TipoAlerta> visibles = visibles(negocio);
		if (c.pagina() < 1 || c.tamano() < 1 || c.tamano() > TAMANO_MAXIMO) {
			throw invalido("pagina");
		}
		TipoAlerta tipo = valor(TipoAlerta.class, c.tipo(), "tipo");
		List<TipoAlerta> tipos = tipo == null ? visibles : visibles.stream().filter(t -> t == tipo).toList();
		if (tipos.isEmpty()) {
			return new Bandeja(List.of(), 0, new Cantidades(0, 0, 0, 0, 0));
		}
		UUID n = negocio.negocioId();
		Filtro filtro = new Filtro(tipos, valor(Severidad.class, c.severidad(), "severidad"), c.leida(), c.resuelta());
		return new Bandeja(alertas.listar(n, filtro, c.tamano(), (c.pagina() - 1L) * c.tamano()),
				alertas.contar(n, filtro), alertas.cantidades(n, tipos));
	}

	@Transactional(readOnly = true)
	public int sinLeer(NegocioActivo negocio) {
		return alertas.cantidades(negocio.negocioId(), visibles(negocio)).sinLeer();
	}

	/**
	 * Marca una alerta como leída o, si {@code resuelta}, también como resuelta.
	 * @throws ErrorDeNegocio 404 no existe para este negocio y este rol
	 */
	@Transactional
	public void marcar(NegocioActivo negocio, UUID id, boolean resuelta) {
		if (!alertas.marcar(negocio.negocioId(), visibles(negocio), id, resuelta)) {
			throw new ErrorDeNegocio(404, "No existe.");
		}
	}

	@Transactional
	public void marcarLeidas(NegocioActivo negocio) {
		alertas.marcarLeidas(negocio.negocioId(), visibles(negocio));
	}

	private static List<TipoAlerta> visibles(NegocioActivo negocio) {
		negocio.exigirRol(Rol.ENCARGADO);
		return TipoAlerta.visibles(negocio.rol());
	}

	/** null si no se pidió ninguno. */
	private static <E extends Enum<E>> E valor(Class<E> tipo, String texto, String campo) {
		if (texto == null || texto.isBlank()) {
			return null;
		}
		return Arrays.stream(tipo.getEnumConstants())
			.filter(e -> e.name().equals(texto))
			.findFirst()
			.orElseThrow(() -> invalido(campo));
	}

	private static ErrorDeNegocio invalido(String campo) {
		return new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, List.of(campo));
	}

}
