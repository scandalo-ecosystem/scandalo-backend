package ar.com.scandalo.pp.dominio;

import java.util.UUID;

/** Proveedor de un negocio (PP-1). Los datos opcionales son null si no se cargaron. */
public record Proveedor(UUID id, String razonSocial, String cuit, String telefono, String email, String rubro,
		String observaciones, boolean activo) {
}
