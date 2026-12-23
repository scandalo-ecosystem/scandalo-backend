package ar.com.scandalo.an.servicio;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.an.dominio.AlertaNueva;
import ar.com.scandalo.an.dominio.TipoAlerta;
import ar.com.scandalo.an.repositorio.RepositorioAlertas;
import ar.com.scandalo.an.repositorio.RepositorioAlertas.Configuracion;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.id.dominio.ComprobanteEliminado;
import ar.com.scandalo.id.dominio.ComprobanteResuelto;
import ar.com.scandalo.in.dominio.CostosCambiados;
import ar.com.scandalo.in.dominio.CostosCambiados.Cambio;
import ar.com.scandalo.in.dominio.CostosCambiados.Motivo;
import ar.com.scandalo.in.dominio.InsumoEliminado;
import ar.com.scandalo.in.dominio.StockCambiado;
import ar.com.scandalo.pc.dominio.MargenesCambiados;
import ar.com.scandalo.pc.dominio.Plato;
import ar.com.scandalo.pc.dominio.PlatoEliminado;
import ar.com.scandalo.sg.dominio.PlanCambiado;

/**
 * Crea, actualiza y cierra alertas cuando cambia un costo, un margen o el stock, en la misma transacción (Observador,
 * CU-26, AN-1).
 */
@Service
public class GeneradorAlertas {

	private final RepositorioAlertas alertas;

	public GeneradorAlertas(RepositorioAlertas alertas) {
		this.alertas = alertas;
	}

	/** Una baja, una anulación o quedarse sin precio cierran la alerta; un aumento chico la deja como está. */
	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void revisarAumentos(CostosCambiados evento) {
		UUID n = evento.negocioId();
		List<Cambio> suben = evento.motivo() == Motivo.ANULACION ? List.of()
				: evento.cambios().stream().filter(GeneradorAlertas::sube).toList();
		alertas.cerrar(n, TipoAlerta.AUMENTO_PRECIO,
				evento.cambios().stream().filter(c -> !suben.contains(c)).map(Cambio::insumoId).toList());
		Configuracion configuracion = alertas.configuracion(n);
		if (suben.isEmpty() || !configuracion.precio()) {
			return;
		}
		Map<UUID, Integer> platos = alertas.platosPorInsumo(n, suben.stream().map(Cambio::insumoId).toList());
		String proveedor = evento.comprobanteId() == null ? null : alertas.proveedor(n, evento.comprobanteId());
		alertas.guardar(n,
				suben.stream()
					.flatMap(c -> AlertaNueva
						.porAumento(c, configuracion.umbral(), proveedor, platos.getOrDefault(c.insumoId(), 0))
						.stream())
					.toList(),
				true);
	}

	private static boolean sube(Cambio c) {
		return c.nuevo() != null && (c.anterior() == null || c.nuevo().compareTo(c.anterior()) > 0);
	}

	/** Un plato que vuelve a su margen, o que ya no se puede medir, cierra su alerta. */
	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void revisarMargenes(MargenesCambiados evento) {
		List<AlertaNueva> enRiesgo = new ArrayList<>();
		List<UUID> bien = new ArrayList<>();
		for (Plato plato : evento.platos()) {
			AlertaNueva.porMargen(plato).ifPresentOrElse(enRiesgo::add, () -> bien.add(plato.id()));
		}
		alertas.cerrar(evento.negocioId(), TipoAlerta.MARGEN_EN_RIESGO, bien);
		if (!enRiesgo.isEmpty() && alertas.configuracion(evento.negocioId()).margen()) {
			alertas.guardar(evento.negocioId(), enRiesgo, false);
		}
	}

	/** Al llegar al mínimo se cierra; si sigue bajo, se actualiza sin volver a avisar. */
	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void revisarStock(StockCambiado evento) {
		UUID n = evento.negocioId();
		alertas.cerrar(n, TipoAlerta.STOCK_BAJO,
				evento.insumos().stream().filter(e -> !e.bajo()).map(StockCambiado.Estado::insumoId).toList());
		List<AlertaNueva> bajos = evento.insumos().stream().flatMap(e -> AlertaNueva.porStock(e).stream()).toList();
		if (!bajos.isEmpty() && alertas.configuracion(n).stock()) {
			alertas.guardar(n, bajos, false);
		}
	}

	/** El stock es del plan avanzado: en el básico no queda nada que atender (SG-8). */
	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void cerrarStock(PlanCambiado evento) {
		if (evento.plan() == Plan.BASICO) {
			alertas.cerrarTodas(evento.negocioId(), TipoAlerta.STOCK_BAJO);
		}
	}

	/** La alerta de un comprobante la crea el servicio OCR al terminar de leerlo (CU-09); acá se cierra. */
	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void cerrar(ComprobanteResuelto evento) {
		alertas.cerrar(evento.negocioId(), TipoAlerta.OCR_PENDIENTE, List.of(evento.comprobanteId()));
	}

	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void olvidar(ComprobanteEliminado evento) {
		alertas.eliminarDe(evento.negocioId(), evento.comprobanteId());
	}

	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void olvidar(InsumoEliminado evento) {
		alertas.eliminarDe(evento.negocioId(), evento.insumoId());
	}

	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void olvidar(PlatoEliminado evento) {
		alertas.eliminarDe(evento.negocioId(), evento.platoId());
	}

}
