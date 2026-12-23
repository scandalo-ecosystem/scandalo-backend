package ar.com.scandalo.pp.dominio;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import ar.com.scandalo.in.dominio.Unidad;

/** Texto que recibe el proveedor, igual por los dos canales y sin precios (PP-4). */
public final class MensajePedido {

	private static final Locale ARGENTINA = Locale.of("es", "AR");

	private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("EEEE dd/MM", ARGENTINA);

	private MensajePedido() {
	}

	public static String de(String proveedor, String negocio, List<Pedido.Renglon> renglones, LocalDate entrega,
			FormaPago pago, String observaciones) {
		StringBuilder t = new StringBuilder("Hola, ").append(proveedor)
			.append(proveedor.endsWith(".") ? "" : ".")
			.append(" Les hacemos el siguiente pedido para ")
			.append(negocio)
			.append(":\n\n");
		renglones.forEach(r -> t.append("• ")
			.append(r.nombre())
			.append(": ")
			.append(cantidad(r.cantidad(), r.unidad()))
			.append('\n'));
		if (entrega != null || pago != null || observaciones != null) {
			t.append('\n');
		}
		if (entrega != null) {
			t.append("Entrega: ").append(DIA.format(entrega)).append(".\n");
		}
		if (pago != null) {
			t.append("Pago: ").append(pago.nombre()).append(".\n");
		}
		if (observaciones != null) {
			t.append("Observaciones: ").append(observaciones).append('\n');
		}
		return t.append("\n¡Gracias!").toString();
	}

	private static String cantidad(BigDecimal valor, Unidad unidad) {
		String numero = new DecimalFormat("#,##0.###", DecimalFormatSymbols.getInstance(ARGENTINA)).format(valor);
		return numero + " " + switch (unidad) {
			case KG -> "kg";
			case G -> "g";
			case L -> "L";
			case ML -> "ml";
			case UNIDAD -> valor.compareTo(BigDecimal.ONE) == 0 ? "unidad" : "unidades";
		};
	}

}
