package ar.com.scandalo.sg.dominio;

import java.util.UUID;

import ar.com.scandalo.comun.dominio.Plan;

/** Evento: el negocio cambió de plan, dentro de la misma transacción (SG-8). */
public record PlanCambiado(UUID negocioId, Plan plan) {
}
