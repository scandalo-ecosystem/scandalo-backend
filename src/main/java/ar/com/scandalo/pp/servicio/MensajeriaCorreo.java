package ar.com.scandalo.pp.servicio;

import static ar.com.scandalo.comun.correo.PlantillaCorreo.seguro;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import ar.com.scandalo.comun.correo.CanalCorreo;
import ar.com.scandalo.comun.correo.CanalCorreo.Correo;
import ar.com.scandalo.comun.correo.CanalCorreo.CorreoNoEnviado;
import ar.com.scandalo.comun.correo.PlantillaCorreo;
import ar.com.scandalo.pp.dominio.CanalEnvio;
import ar.com.scandalo.pp.dominio.Proveedor;

/** Pedido por correo, que sale de Scandalo y se responde a quien lo mandó (PP-4). */
@Component
class MensajeriaCorreo implements CanalMensajeria {

	private final CanalCorreo correo;

	private final String web;

	MensajeriaCorreo(CanalCorreo correo, @Value("${scandalo.web.url}") String web) {
		this.correo = correo;
		this.web = web.strip().replaceAll("/+$", "");
	}

	@Override
	public CanalEnvio canal() {
		return CanalEnvio.EMAIL;
	}

	@Override
	public String contacto(Proveedor proveedor) {
		return proveedor.email();
	}

	@Override
	public String enviar(Envio e) {
		if (!correo.configurado()) {
			throw new CorreoNoEnviado("El correo no está configurado", true);
		}
		String titulo = "Pedido de " + e.negocio();
		String pie = "Lo envió " + e.quien() + " con Scandalo. Si respondés este correo, le llega a esa persona.";
		String html = PlantillaCorreo.html(web, "Para " + e.proveedor().razonSocial(), titulo,
				"<p style=\"margin:16px 0 0;font-size:16px;line-height:26px\">"
						+ seguro(e.mensaje()).replace("\n", "<br>") + "</p>",
				seguro(pie));
		String destino = contacto(e.proveedor());
		// El mismo pedido repetido no sale dos veces; uno corregido, sí.
		String clave = "pedido-" + UUID.nameUUIDFromBytes(
				(e.pedidoId() + destino + e.mensaje()).getBytes(StandardCharsets.UTF_8));
		correo.enviar(new Correo(destino, e.proveedor().razonSocial(), titulo, html, e.mensaje() + "\n\n" + pie + "\n",
				clave, e.responderA()));
		return null;
	}

}
