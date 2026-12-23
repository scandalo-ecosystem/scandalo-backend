package ar.com.scandalo.comun.correo;

/** Envío de correos. Cambiar de proveedor solo pide otra implementación (Diseño, adaptador de mensajería, R4). */
public interface CanalCorreo {

	/**
	 * {@code clave} identifica el envío, para que el proveedor pueda descartar una repetición; {@code responderA}
	 * es el correo que recibe las respuestas.
	 */
	record Correo(String direccion, String nombre, String asunto, String html, String texto, String clave,
			String responderA) {

		/** Las respuestas van al remitente de Scandalo. */
		public Correo(String direccion, String nombre, String asunto, String html, String texto, String clave) {
			this(direccion, nombre, asunto, html, texto, clave, null);
		}

	}

	/** {@code general}: fallaría con cualquier destinatario, así que no vale la pena seguir con los demás. */
	class CorreoNoEnviado extends RuntimeException {

		private static final long serialVersionUID = 1L;

		private final boolean general;

		public CorreoNoEnviado(String motivo, boolean general) {
			super(motivo);
			this.general = general;
		}

		public boolean general() {
			return general;
		}

	}

	/** false en las PC de desarrollo y en las pruebas, que no mandan correos. */
	boolean configurado();

	/** @throws CorreoNoEnviado si el proveedor no lo aceptó */
	void enviar(Correo correo);

}
