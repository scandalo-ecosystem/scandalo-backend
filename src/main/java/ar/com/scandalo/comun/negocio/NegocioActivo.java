package ar.com.scandalo.comun.negocio;

import java.util.UUID;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;

/**
 * Negocio con el que trabaja el usuario en esta solicitud, ya validado contra su membresía (RNF-05,
 * CP-12.2). El rol y el plan salen de la base, nunca de la web. Un controlador lo recibe como
 * parámetro y se lo pasa al servicio; cada repositorio filtra por {@link #negocioId()}.
 */
public record NegocioActivo(UUID negocioId, UUID usuarioId, Rol rol, Plan plan) {

	public static final String CABECERA = "X-Negocio-Id";

}
