package ar.com.scandalo.id.servicio;

/** Servicio que lee los comprobantes de la cola. */
public interface LectorOcr {

	/** Avisa que hay tareas nuevas, sin esperar ni fallar: si no se entera, las encuentra igual en la cola. */
	void despertar();

}
