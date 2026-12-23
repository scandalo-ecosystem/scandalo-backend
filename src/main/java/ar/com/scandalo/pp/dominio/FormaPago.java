package ar.com.scandalo.pp.dominio;

/** Forma de pago que se le propone al proveedor (PP-3). */
public enum FormaPago {

	EFECTIVO("efectivo"), TRANSFERENCIA("transferencia"), CUENTA_CORRIENTE("cuenta corriente"), OTRA("a convenir");

	private final String nombre;

	FormaPago(String nombre) {
		this.nombre = nombre;
	}

	public String nombre() {
		return nombre;
	}

}
