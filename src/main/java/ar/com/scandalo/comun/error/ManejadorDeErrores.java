package ar.com.scandalo.comun.error;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import jakarta.servlet.http.HttpServletRequest;

/** Convierte los errores en respuestas con el formato {mensaje, detalles}. */
@RestControllerAdvice
public class ManejadorDeErrores {

	public static final String DATOS_INVALIDOS = "Revisá los datos ingresados.";

	/** Mismo texto que ID-1.1, para lo que Tomcat corta antes de llegar al servicio. */
	public static final String ARCHIVO_MUY_GRANDE = "El archivo debe ser JPG, PNG o PDF de hasta 10 MB.";

	/** PC-1. */
	public static final String FOTO_MUY_GRANDE = "La foto debe ser JPG o PNG de hasta 10 MB.";

	public record RespuestaError(String mensaje, List<String> detalles) {
	}

	@ExceptionHandler(ErrorDeNegocio.class)
	ResponseEntity<RespuestaError> deNegocio(ErrorDeNegocio e) {
		return ResponseEntity.status(e.estado()).body(new RespuestaError(e.getMessage(), e.detalles()));
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<RespuestaError> invalidos(MethodArgumentNotValidException e) {
		List<String> campos = e.getBindingResult().getFieldErrors().stream().map(f -> f.getField()).sorted().toList();
		return ResponseEntity.badRequest().body(new RespuestaError(DATOS_INVALIDOS, campos));
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<RespuestaError> ilegible(HttpMessageNotReadableException e) {
		return ResponseEntity.badRequest().body(new RespuestaError(DATOS_INVALIDOS, List.of()));
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	ResponseEntity<RespuestaError> muyGrande(MaxUploadSizeExceededException e,
			HttpServletRequest pedido) {
		String mensaje = pedido.getRequestURI().endsWith("/foto") ? FOTO_MUY_GRANDE : ARCHIVO_MUY_GRANDE;
		return ResponseEntity.badRequest().body(new RespuestaError(mensaje, List.of()));
	}

}
