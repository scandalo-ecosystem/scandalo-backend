package ar.com.scandalo.pp.servicio;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import org.springframework.stereotype.Component;

import ar.com.scandalo.pp.dominio.CanalEnvio;
import ar.com.scandalo.pp.dominio.Proveedor;
import ar.com.scandalo.pp.dominio.Telefono;

/** Enlace wa.me con el mensaje escrito: lo manda el usuario desde su cuenta (PP-4, T-07). */
@Component
class MensajeriaWhatsApp implements CanalMensajeria {

	@Override
	public CanalEnvio canal() {
		return CanalEnvio.WHATSAPP;
	}

	@Override
	public String contacto(Proveedor proveedor) {
		return proveedor.telefono();
	}

	@Override
	public String enviar(Envio e) {
		return "https://wa.me/" + Telefono.paraWhatsApp(e.proveedor().telefono()) + "?text="
				+ URLEncoder.encode(e.mensaje(), StandardCharsets.UTF_8).replace("+", "%20");
	}

}
