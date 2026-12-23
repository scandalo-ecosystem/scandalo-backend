package ar.com.scandalo.an.servicio;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import ar.com.scandalo.an.dominio.Resumen;
import ar.com.scandalo.an.dominio.Resumen.Renglon;
import ar.com.scandalo.an.repositorio.RepositorioResumen;
import ar.com.scandalo.comun.correo.CanalCorreo;
import ar.com.scandalo.comun.correo.CanalCorreo.Correo;
import ar.com.scandalo.comun.correo.CanalCorreo.CorreoNoEnviado;

/**
 * Un correo por persona y por día con las alertas críticas nuevas (CU-26, AN-3). Revisa seguido en vez de tener una
 * hora fija: si el servidor estaba dormido a las 08:00, sale cuando se despierta.
 */
@Service
public class ServicioResumen {

	/** Brevo da 300 por día; el resto queda para otros correos. */
	static final int MAXIMO_DIARIO = 250;

	private static final LocalTime HORA = LocalTime.of(8, 0);

	private static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	/** Lo del último minuto queda para el próximo: puede haber operaciones sin terminar de guardar. */
	private static final Duration MARGEN = Duration.ofMinutes(1);

	private static final Logger log = LoggerFactory.getLogger(ServicioResumen.class);

	private final RepositorioResumen resumenes;

	private final CanalCorreo correo;

	private final Clock reloj;

	private final TransactionTemplate transaccion;

	private final String web;

	private LocalDate dia;

	private int enviados;

	public ServicioResumen(RepositorioResumen resumenes, CanalCorreo correo, Clock reloj,
			PlatformTransactionManager transacciones, @Value("${scandalo.web.url}") String web) {
		this.resumenes = resumenes;
		this.correo = correo;
		this.reloj = reloj;
		this.transaccion = new TransactionTemplate(transacciones);
		this.web = web.strip().replaceAll("/+$", "");
	}

	@Scheduled(initialDelay = 15_000, fixedDelay = 300_000)
	public synchronized void revisar() {
		if (!correo.configurado()) {
			return;
		}
		Instant hasta = reloj.instant().minus(MARGEN);
		LocalDate hoy = LocalDate.ofInstant(hasta, ZONA);
		Instant hora = hoy.atTime(HORA).atZone(ZONA).toInstant();
		if (hasta.isBefore(hora)) {
			return;
		}
		if (!hoy.equals(dia)) {
			dia = hoy;
			enviados = 0;
		}
		int antes = enviados;
		for (UUID id : resumenes.pendientes(hora)) {
			if (enviados >= MAXIMO_DIARIO) {
				log.warn("Resumen diario: se llegó al tope de {} correos", MAXIMO_DIARIO);
				break;
			}
			try {
				if (Boolean.TRUE.equals(transaccion.execute(t -> enviar(id, hora, hasta, hoy)))) {
					enviados++;
				}
			}
			catch (CorreoNoEnviado e) {
				// No se anotó nada: se reintenta en la próxima revisión con las mismas alertas.
				log.warn("Resumen diario de {}: {}", id, e.getMessage());
				if (e.general()) {
					break;
				}
			}
		}
		if (enviados > antes) {
			log.info("Resumen diario: correos enviados: {}", enviados - antes);
		}
	}

	/** false si no le tocaba o no tenía novedades. */
	private boolean enviar(UUID id, Instant hora, Instant hasta, LocalDate hoy) {
		return resumenes.tomar(id, hora).map(d -> {
			Instant desde = d.desde() == null ? hasta.minus(Duration.ofDays(1)) : d.desde();
			List<Renglon> renglones = resumenes.criticas(id, desde, hasta);
			resumenes.anotar(id, hasta);
			if (renglones.isEmpty()) {
				return false;
			}
			Resumen r = Resumen.de(d.nombre(), renglones, web);
			correo.enviar(new Correo(d.email(), d.nombre(), r.asunto(), r.html(), r.texto(), "resumen-" + hoy + "-" + id));
			return true;
		}).orElse(false);
	}

}
