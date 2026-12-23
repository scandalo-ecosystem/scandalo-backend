package ar.com.scandalo.an.servicio;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.an.repositorio.RepositorioAlertas;
import ar.com.scandalo.an.repositorio.RepositorioAlertas.Configuracion;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;

/** Qué avisos recibe el negocio y desde qué aumento; solo la ve y la cambia el Dueño (CU-28, AN-4). */
@Service
public class ServicioConfiguracion {

	public static final String UMBRAL_INVALIDO = "Ingresá un porcentaje entre 1 y 100, con hasta 2 decimales.";

	private static final BigDecimal MAXIMO = BigDecimal.valueOf(100);

	/** Tal como llega de la web. {@code stock} es del plan avanzado: sin él, o en el básico, queda como está. */
	public record Cambio(BigDecimal umbral, Boolean precio, Boolean margen, Boolean stock, Boolean resumen) {
	}

	private final RepositorioAlertas alertas;

	public ServicioConfiguracion(RepositorioAlertas alertas) {
		this.alertas = alertas;
	}

	@Transactional(readOnly = true)
	public Configuracion ver(NegocioActivo negocio) {
		negocio.exigirRol(Rol.DUENO);
		return alertas.configuracion(negocio.negocioId());
	}

	/** Vale desde el próximo cambio de costo o de margen: no crea ni cierra alertas. */
	@Transactional
	public void cambiar(NegocioActivo negocio, Cambio c) {
		negocio.exigirRol(Rol.DUENO);
		if (c.precio() == null || c.margen() == null || c.resumen() == null) {
			throw new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, List.of("precio", "margen", "resumen"));
		}
		// Con 0%, el triple también es 0 y todo aumento sería crítico.
		if (c.umbral() == null || c.umbral().compareTo(BigDecimal.ONE) < 0 || c.umbral().compareTo(MAXIMO) > 0
				|| c.umbral().stripTrailingZeros().scale() > 2) {
			throw new ErrorDeNegocio(400, UMBRAL_INVALIDO, List.of("umbral"));
		}
		boolean stock = c.stock() == null || negocio.plan() == Plan.BASICO
				? alertas.configuracion(negocio.negocioId()).stock() : c.stock();
		alertas.configurar(negocio.negocioId(),
				new Configuracion(c.umbral(), c.precio(), c.margen(), stock, c.resumen()));
	}

}
