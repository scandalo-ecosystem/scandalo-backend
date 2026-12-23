package ar.com.scandalo.comun.dominio;

/**
 * Rol de una persona en un negocio, de mayor a menor alcance: Dueño ⊃ Encargado ⊃ Cocinero (Dominio
 * 6.3, SG-5).
 */
public enum Rol {

	DUENO("Dueño"), ENCARGADO("Encargado"), COCINERO("Cocinero");

	private final String nombre;

	Rol(String nombre) {
		this.nombre = nombre;
	}

	/** Como lo ve el usuario. */
	public String nombre() {
		return nombre;
	}

	/** Si este rol puede hacer lo que pide {@code minimo}. */
	public boolean alcanza(Rol minimo) {
		return ordinal() <= minimo.ordinal();
	}

}
