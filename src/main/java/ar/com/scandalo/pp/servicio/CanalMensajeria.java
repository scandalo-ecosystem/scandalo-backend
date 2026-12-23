package ar.com.scandalo.pp.servicio;

import java.util.UUID;

import ar.com.scandalo.pp.dominio.CanalEnvio;
import ar.com.scandalo.pp.dominio.Proveedor;

/** Cómo le llega un pedido al proveedor. Otro medio solo pide otra implementación (Diseño, R4). */
public interface CanalMensajeria {

	/** {@code quien} lo manda y {@code responderA}, su correo. */
	record Envio(UUID pedidoId, Proveedor proveedor, String negocio, String mensaje, String quien,
			String responderA) {
	}

	CanalEnvio canal();

	/** Dato del proveedor que usa este canal; null si no lo tiene (PP-4.1). */
	String contacto(Proveedor proveedor);

	/**
	 * @return el enlace que tiene que abrir el usuario, o null si el mensaje ya salió
	 * @throws ar.com.scandalo.comun.correo.CanalCorreo.CorreoNoEnviado si no salió
	 */
	String enviar(Envio envio);

}
