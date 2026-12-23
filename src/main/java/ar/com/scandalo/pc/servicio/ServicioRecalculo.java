package ar.com.scandalo.pc.servicio;

import java.util.List;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.CostosCambiados;
import ar.com.scandalo.pc.dominio.MargenesCambiados;
import ar.com.scandalo.pc.dominio.Plato;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Afectados;

/** Mantiene los platos al día cuando cambia el costo de un insumo (CU-22, PC-4). */
@Service
public class ServicioRecalculo {

	/** Platos que nombra el aviso antes de confirmar. */
	static final int NOMBRADOS = 5;

	private final RepositorioPlatos platos;

	private final ApplicationEventPublisher eventos;

	public ServicioRecalculo(RepositorioPlatos platos, ApplicationEventPublisher eventos) {
		this.platos = platos;
		this.eventos = eventos;
	}

	/**
	 * Recalcula los platos que usan esos insumos en la transacción que cambió los costos. La cantidad de
	 * consultas no depende de cuántos sean.
	 * @throws ErrorDeNegocio 400 con el costo nuevo, el de un plato no entra en su columna
	 */
	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void recalcular(CostosCambiados evento) {
		List<Plato> afectados = platos.bloquearLosQueUsan(evento.negocioId(), evento.insumos());
		afectados.stream().filter(p -> !ServicioPlatos.entra(p.escandallo())).findFirst().ifPresent(p -> {
			throw new ErrorDeNegocio(400,
					"Con ese precio, el costo de «" + p.nombre() + "» es demasiado grande. Revisá el precio.");
		});
		platos.actualizarCostos(evento.negocioId(), afectados);
		platos.registrarHistorial(evento.negocioId(), afectados);
		if (!afectados.isEmpty()) {
			eventos.publishEvent(new MargenesCambiados(evento.negocioId(), afectados));
		}
	}

	/** Cuántos platos usan esos insumos y los primeros por nombre. */
	@Transactional(readOnly = true)
	public Afectados afectados(NegocioActivo negocio, List<UUID> insumos) {
		negocio.exigirRol(Rol.ENCARGADO);
		return platos.losQueUsan(negocio.negocioId(), insumos == null ? List.of() : insumos, NOMBRADOS);
	}

}
