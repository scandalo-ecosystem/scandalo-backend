package ar.com.scandalo.rd.servicio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;

/**
 * Archivo de Excel de un reporte (RD-4): la hoja «Resumen» y, si hay filas, la hoja «Detalle». Los números, los
 * porcentajes y las fechas van como tales; los textos, siempre como texto, aunque empiecen con «=».
 */
record Planilla(List<List<String>> encabezado, Tabla resumen, Tabla detalle) {

	static final String SIN_DATOS = "No hay datos en este período.";

	enum Tipo {

		TEXTO(null, 32), ETIQUETA(null, 12), FECHA("dd/mm/yyyy hh:mm", 18), IMPORTE("#,##0.00", 20),
		CANTIDAD("#,##0.###", 14),
		PORCENTAJE("0.0%", 20), PUNTOS("0.0", 20);

		private final String formato;

		private final int ancho;

		Tipo(String formato, int ancho) {
			this.formato = formato;
			this.ancho = ancho;
		}

	}

	record Columna(String titulo, Tipo tipo) {
	}

	/** Cada fila tiene un valor por columna: String, Number, LocalDateTime o null, que deja la celda vacía. */
	record Tabla(List<Columna> columnas, List<List<Object>> filas) {
	}

	byte[] escribir() {
		ByteArrayOutputStream salida = new ByteArrayOutputStream();
		try (Workbook libro = new Workbook(salida, "Scandalo", "1.0")) {
			// Pesa un poco más, pero tarda menos: el servidor tiene poco procesador.
			libro.setCompressionLevel(1);
			Worksheet hoja = libro.newWorksheet("Resumen");
			for (int f = 0; f < encabezado.size(); f++) {
				for (int c = 0; c < encabezado.get(f).size(); c++) {
					hoja.value(f, c, encabezado.get(f).get(c));
				}
				hoja.style(f, 0).bold().set();
			}
			int inicio = encabezado.size() + 1;
			if (resumen.filas().isEmpty()) {
				hoja.width(0, Tipo.TEXTO.ancho);
				hoja.value(inicio, 0, SIN_DATOS);
			}
			else {
				tabla(hoja, inicio, resumen);
				Worksheet otra = libro.newWorksheet("Detalle");
				tabla(otra, 0, detalle);
				otra.freezePane(0, 1);
				otra.setAutoFilter(0, 0, detalle.filas().size(), detalle.columnas().size() - 1);
			}
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return salida.toByteArray();
	}

	private static void tabla(Worksheet hoja, int inicio, Tabla tabla) {
		for (int c = 0; c < tabla.columnas().size(); c++) {
			Columna columna = tabla.columnas().get(c);
			hoja.width(c, columna.tipo().ancho);
			hoja.value(inicio, c, columna.titulo());
			hoja.style(inicio, c).bold().horizontalAlignment(columna.tipo().formato == null ? "left" : "right").set();
			for (int f = 0; f < tabla.filas().size(); f++) {
				celda(hoja, inicio + 1 + f, c, tabla.filas().get(f).get(c), columna.tipo());
			}
			// Una vez por columna: con un año de datos es más rápido que celda por celda.
			if (columna.tipo().formato != null) {
				hoja.range(inicio + 1, c, inicio + tabla.filas().size(), c)
					.style()
					.format(columna.tipo().formato)
					.set();
			}
		}
	}

	private static void celda(Worksheet hoja, int fila, int columna, Object valor, Tipo tipo) {
		switch (valor) {
			case null -> {
			}
			case String texto -> hoja.value(fila, columna, texto);
			case LocalDateTime fecha -> hoja.value(fila, columna, fecha);
			// Los porcentajes de Scandalo van de 0 a 100; Excel los guarda de 0 a 1.
			case BigDecimal n when tipo == Tipo.PORCENTAJE -> hoja.value(fila, columna, n.movePointLeft(2));
			case Number n -> hoja.value(fila, columna, n);
			default -> throw new IllegalArgumentException("Valor sin formato: " + valor.getClass());
		}
	}

}
