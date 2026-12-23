package ar.com.scandalo.comun.negocio;

import java.util.UUID;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;

/**
 * Negocio con el que trabaja el usuario en esta solicitud, ya validado contra su membresía (RNF-05,
 * CP-12.2). El rol y el plan salen de la base, nunca de la web. Un controlador lo recibe como
 * parámetro y se lo pasa al servicio; cada repositorio filtra por {@link #negocioId()}, y cada
 * servicio exige el rol y el plan que necesita (SG-5, SG-8).
 */
public record NegocioActivo(UUID negocioId, UUID usuarioId, Rol rol, Plan plan) {

	public static final String CABECERA = "X-Negocio-Id";

	public static final String PLAN_AVANZADO = "Esta función es del plan avanzado. El Dueño puede cambiar el plan del negocio.";

	public static final String ROL_INSUFICIENTE = "Tu rol no permite hacer esto.";

	/** 403 si el rol del usuario en este negocio no alcanza (Dueño ⊃ Encargado ⊃ Cocinero). */
	public void exigirRol(Rol minimo) {
		if (!rol.alcanza(minimo)) {
			throw new ErrorDeNegocio(403, ROL_INSUFICIENTE);
		}
	}

	/** 404 si la ruta nombra otro negocio que el activo, que es el único validado (CP-12.1). */
	public NegocioActivo exigirMismo(UUID id) {
		if (!negocioId.equals(id)) {
			throw new ErrorDeNegocio(404, "No existe.");
		}
		return this;
	}

	/** 403 si el negocio no tiene el plan avanzado (SG-8, CP-11.3). */
	public void exigirPlanAvanzado() {
		if (plan != Plan.AVANZADO) {
			throw new ErrorDeNegocio(403, PLAN_AVANZADO);
		}
	}

}
