package ar.com.scandalo.sg.servicio;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import ar.com.scandalo.comun.correo.CanalCorreo;
import ar.com.scandalo.comun.correo.CanalCorreo.Correo;
import ar.com.scandalo.comun.correo.CanalCorreo.CorreoNoEnviado;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.sg.dominio.CorreoInvitacion;
import ar.com.scandalo.sg.dominio.TokenInvitacion;
import ar.com.scandalo.sg.repositorio.RepositorioEquipo;
import ar.com.scandalo.sg.repositorio.RepositorioEquipo.DatosDelNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioEquipo.Invitacion;
import ar.com.scandalo.sg.repositorio.RepositorioEquipo.Persona;

/** Usuarios del negocio: invitaciones, roles y accesos (CU-05, SG-6). */
@Service
public class ServicioEquipo {

	/** Entre personas e invitaciones vigentes. */
	public static final int MAXIMO = 5;

	/** Los correos de invitación comparten el cupo diario de Brevo con el resumen. */
	static final int ENVIOS_POR_DIA = 20;

	public static final String LIMITE = "Ya hay 5 usuarios en el negocio. Para sumar a otra persona, quitale el acceso a alguien o cancelá una invitación.";

	public static final String YA_PERTENECE = "Esa persona ya pertenece al negocio.";

	public static final String YA_INVITADA = "Esa persona ya tiene una invitación pendiente. Podés reenviarla.";

	public static final String ROL_NO_INVITABLE = "Elegí Encargado o Cocinero.";

	public static final String UNICO_DUENO = "El negocio siempre tiene que tener al menos un Dueño. Primero asigná el rol a otra persona.";

	public static final String DEMASIADOS = "Ya se enviaron muchas invitaciones hoy. Probá de nuevo mañana.";

	public static final String NO_DISPONIBLE = "Esta invitación ya no está disponible. Pedile al Dueño que te mande otra.";

	public static final String OTRO_CORREO = "Esta invitación es para otro correo. Ingresá con la cuenta de ";

	private static final Duration VIGENCIA = Duration.ofDays(7);

	private static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	private static final Logger log = LoggerFactory.getLogger(ServicioEquipo.class);

	/** {@code dias} hasta vencer, redondeado para arriba; 0 si ya venció. */
	public record InvitacionDelEquipo(UUID id, String email, Rol rol, long dias) {
	}

	public record PersonaDelEquipo(UUID id, String nombre, String email, Rol rol, boolean vos) {
	}

	public record Equipo(List<PersonaDelEquipo> personas, List<InvitacionDelEquipo> invitaciones, long ocupados,
			int maximo) {
	}

	/** Lo que ve quien abre el enlace, todavía sin identificarse. */
	public record Oferta(String negocio, Rol rol, String correo) {
	}

	private record Envio(String email, UUID quien, Rol rol, String negocio, TokenInvitacion token) {
	}

	private final RepositorioEquipo equipo;

	private final CanalCorreo correo;

	private final Clock reloj;

	private final TransactionTemplate transaccion;

	private final String web;

	private final Map<UUID, Integer> envios = new HashMap<>();

	private LocalDate dia;

	public ServicioEquipo(RepositorioEquipo equipo, CanalCorreo correo, Clock reloj,
			PlatformTransactionManager transacciones, @Value("${scandalo.web.url}") String web) {
		this.equipo = equipo;
		this.correo = correo;
		this.reloj = reloj;
		this.transaccion = new TransactionTemplate(transacciones);
		this.web = web.strip().replaceAll("/+$", "");
	}

	public Equipo ver(NegocioActivo a) {
		exigir(a);
		Instant ahora = reloj.instant();
		List<PersonaDelEquipo> personas = equipo.personas(a.negocioId())
			.stream()
			.map(p -> new PersonaDelEquipo(p.id(), p.nombre(), p.email(), p.rol(), p.id().equals(a.usuarioId())))
			.toList();
		List<InvitacionDelEquipo> invitaciones = equipo.invitaciones(a.negocioId())
			.stream()
			.map(i -> new InvitacionDelEquipo(i.id(), i.email(), i.rol(), dias(ahora, i.vence())))
			.toList();
		return new Equipo(personas, invitaciones,
				personas.size() + invitaciones.stream().filter(i -> i.dias() > 0).count(), MAXIMO);
	}

	/** @return false si la invitación quedó guardada pero el correo no salió */
	public boolean invitar(NegocioActivo a, String email, Rol rol) {
		exigir(a);
		String destino = email.strip().toLowerCase(Locale.ROOT);
		return enviar(a.negocioId(), () -> {
			invitable(rol);
			DatosDelNegocio n = bloquear(a);
			List<Persona> personas = equipo.personas(a.negocioId());
			if (personas.stream().anyMatch(p -> p.email().equalsIgnoreCase(destino))) {
				throw new ErrorDeNegocio(409, YA_PERTENECE);
			}
			equipo.invitaciones(a.negocioId())
				.stream()
				.filter(i -> i.email().equalsIgnoreCase(destino))
				.forEach(i -> {
					if (vigente(i)) {
						throw new ErrorDeNegocio(409, YA_INVITADA);
					}
					equipo.cerrar(i.id(), "VENCIDA");
				});
			hayLugar(a.negocioId(), personas.size(), null);
			TokenInvitacion token = TokenInvitacion.nuevo();
			equipo.invitar(a.negocioId(), destino, rol, token.huella(), vence(), a.usuarioId());
			return new Envio(destino, a.usuarioId(), rol, n.nombre(), token);
		});
	}

	/** También sirve para una vencida, si queda lugar (CU-05, E-3). */
	public boolean reenviar(NegocioActivo a, UUID invitacion) {
		exigir(a);
		return enviar(a.negocioId(), () -> {
			DatosDelNegocio n = bloquear(a);
			Invitacion i = buscar(a, invitacion);
			hayLugar(a.negocioId(), equipo.personas(a.negocioId()).size(), invitacion);
			TokenInvitacion token = TokenInvitacion.nuevo();
			equipo.renovar(invitacion, token.huella(), vence());
			return new Envio(i.email(), a.usuarioId(), i.rol(), n.nombre(), token);
		});
	}

	public void cambiarRolOfrecido(NegocioActivo a, UUID invitacion, Rol rol) {
		exigir(a);
		invitable(rol);
		transaccion.executeWithoutResult(t -> {
			bloquear(a);
			equipo.cambiarRolOfrecido(buscar(a, invitacion).id(), rol);
		});
	}

	public void cancelar(NegocioActivo a, UUID invitacion) {
		exigir(a);
		transaccion.executeWithoutResult(t -> {
			bloquear(a);
			equipo.cerrar(buscar(a, invitacion).id(), "CANCELADA");
		});
	}

	public void cambiarRol(NegocioActivo a, UUID usuario, Rol rol) {
		exigir(a);
		transaccion.executeWithoutResult(t -> {
			bloquear(a);
			if (rol == Rol.DUENO) {
				pertenece(equipo.personas(a.negocioId()), usuario);
			}
			else {
				quedaOtroDueno(a.negocioId(), usuario);
			}
			equipo.cambiarRol(a.negocioId(), usuario, rol);
		});
	}

	/** Vale desde la próxima solicitud: la membresía se lee en cada una (S-2). */
	public void quitar(NegocioActivo a, UUID usuario) {
		exigir(a);
		transaccion.executeWithoutResult(t -> {
			bloquear(a);
			quedaOtroDueno(a.negocioId(), usuario);
			equipo.quitar(a.negocioId(), usuario);
		});
	}

	/** Pública: el enlace alcanza para saber de qué negocio es, pero el correo va tapado. */
	public Oferta oferta(String token) {
		Invitacion i = disponible(token);
		DatosDelNegocio n = equipo.negocio(i.negocioId());
		conPlan(n);
		return new Oferta(n.nombre(), i.rol(), tapado(i.email()));
	}

	/** @return el negocio al que se sumó */
	public UUID aceptar(UUID usuario, String email, String token) {
		return transaccion.execute(t -> {
			UUID negocio = disponible(token).negocioId();
			conPlan(equipo.bloquear(negocio).orElseThrow(() -> new ErrorDeNegocio(404, NO_DISPONIBLE)));
			// Se vuelve a leer con el negocio tomado: pudieron cancelarla o aceptarla recién.
			Invitacion i = disponible(token);
			if (!i.email().equalsIgnoreCase(email)) {
				throw new ErrorDeNegocio(403, OTRO_CORREO + tapado(i.email()) + ".");
			}
			List<Persona> personas = equipo.personas(negocio);
			if (personas.size() >= MAXIMO) {
				throw new ErrorDeNegocio(409, NO_DISPONIBLE);
			}
			if (personas.stream().noneMatch(p -> p.id().equals(usuario))) {
				equipo.sumar(negocio, usuario, i.rol());
			}
			equipo.cerrar(i.id(), "ACEPTADA");
			return negocio;
		});
	}

	private static void exigir(NegocioActivo a) {
		a.exigirRol(Rol.DUENO);
		a.exigirPlanAvanzado();
	}

	/** El rol y el plan se vuelven a mirar con el negocio tomado: otro Dueño pudo cambiarlos mientras esta solicitud esperaba. */
	private DatosDelNegocio bloquear(NegocioActivo a) {
		DatosDelNegocio n = equipo.bloquearComoDueno(a.negocioId(), a.usuarioId())
			.orElseThrow(() -> new ErrorDeNegocio(403, NegocioActivo.ROL_INSUFICIENTE));
		if (n.plan() != Plan.AVANZADO) {
			throw new ErrorDeNegocio(403, NegocioActivo.PLAN_AVANZADO);
		}
		return n;
	}

	private static void invitable(Rol rol) {
		if (rol == Rol.DUENO) {
			throw new ErrorDeNegocio(400, ROL_NO_INVITABLE, List.of("rol"));
		}
	}

	private void hayLugar(UUID negocio, int personas, UUID excepto) {
		long pendientes = equipo.invitaciones(negocio)
			.stream()
			.filter(i -> vigente(i) && !i.id().equals(excepto))
			.count();
		if (personas + pendientes >= MAXIMO) {
			throw new ErrorDeNegocio(409, LIMITE);
		}
	}

	private void quedaOtroDueno(UUID negocio, UUID usuario) {
		List<Persona> personas = equipo.personas(negocio);
		pertenece(personas, usuario);
		if (personas.stream().noneMatch(p -> p.rol() == Rol.DUENO && !p.id().equals(usuario))) {
			throw new ErrorDeNegocio(409, UNICO_DUENO);
		}
	}

	private static void pertenece(List<Persona> personas, UUID usuario) {
		if (personas.stream().noneMatch(p -> p.id().equals(usuario))) {
			throw new ErrorDeNegocio(404, "No existe.");
		}
	}

	private Invitacion buscar(NegocioActivo a, UUID invitacion) {
		return equipo.invitaciones(a.negocioId())
			.stream()
			.filter(i -> i.id().equals(invitacion))
			.findFirst()
			.orElseThrow(() -> new ErrorDeNegocio(404, "No existe."));
	}

	private Invitacion disponible(String token) {
		return equipo.porHuella(new TokenInvitacion(token).huella())
			.filter(this::vigente)
			.orElseThrow(() -> new ErrorDeNegocio(404, NO_DISPONIBLE));
	}

	private static void conPlan(DatosDelNegocio n) {
		if (n.plan() != Plan.AVANZADO) {
			throw new ErrorDeNegocio(404, NO_DISPONIBLE);
		}
	}

	private boolean vigente(Invitacion i) {
		return i.vence().isAfter(reloj.instant());
	}

	private Instant vence() {
		return reloj.instant().plus(VIGENCIA);
	}

	static long dias(Instant ahora, Instant vence) {
		return Math.max(0, Math.ceilDiv(Duration.between(ahora, vence).toMillis(), Duration.ofDays(1).toMillis()));
	}

	/** «pablo.sosa@correo.com» queda «pa•••@correo.com»: alcanza para reconocer el propio. */
	static String tapado(String email) {
		int arroba = email.lastIndexOf('@');
		return email.substring(0, Math.min(2, arroba)) + "•••" + email.substring(arroba);
	}

	/** El correo sale con la transacción cerrada: si falla, la invitación queda y se puede reenviar. */
	private boolean enviar(UUID negocio, Supplier<Envio> preparar) {
		Envio e = transaccion.execute(t -> {
			Envio listo = preparar.get();
			contar(negocio);
			return listo;
		});
		if (!correo.configurado()) {
			return false;
		}
		String invita = equipo.personas(negocio)
			.stream()
			.filter(p -> p.id().equals(e.quien()))
			.map(Persona::nombre)
			.findFirst()
			.orElse("El Dueño");
		CorreoInvitacion c = CorreoInvitacion.de(invita, e.negocio(), e.rol(), web, e.token());
		try {
			correo.enviar(new Correo(e.email(), e.email(), c.asunto(), c.html(), c.texto(),
					"invitacion-" + e.token().huella()));
			return true;
		}
		catch (CorreoNoEnviado f) {
			log.warn("Invitación del negocio {}: {}", negocio, f.getMessage());
			return false;
		}
	}

	private synchronized void contar(UUID negocio) {
		LocalDate hoy = LocalDate.ofInstant(reloj.instant(), ZONA);
		if (!hoy.equals(dia)) {
			dia = hoy;
			envios.clear();
		}
		if (envios.merge(negocio, 1, Integer::sum) > ENVIOS_POR_DIA) {
			throw new ErrorDeNegocio(429, DEMASIADOS);
		}
	}

}
