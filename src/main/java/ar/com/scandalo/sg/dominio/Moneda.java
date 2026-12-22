package ar.com.scandalo.sg.dominio;

/** Monedas que se pueden elegir al dar de alta el negocio; pesos argentinos por defecto (SG-2). */
public enum Moneda {
	ARS, USD;

	public static final Moneda POR_DEFECTO = ARS;
}
