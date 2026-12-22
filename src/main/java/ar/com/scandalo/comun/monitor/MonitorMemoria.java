package ar.com.scandalo.comun.monitor;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Escribe en el log la memoria del proceso cada 10 minutos, para medir el backend en Render Free
 * (512 MB), que no muestra métricas sin plan pago. Consulta de la iteración 0.
 */
@Component
@EnableScheduling
public class MonitorMemoria {

	private static final Logger log = LoggerFactory.getLogger(MonitorMemoria.class);

	private final Path estadoProceso;

	public MonitorMemoria() {
		this(Path.of("/proc/self/status"));
	}

	MonitorMemoria(Path estadoProceso) {
		this.estadoProceso = estadoProceso;
	}

	@Scheduled(initialDelay = 60_000, fixedDelay = 600_000)
	public void registrar() {
		log.info(linea());
	}

	String linea() {
		long heapMb = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed() / (1024 * 1024);
		return "Memoria: heap usado " + heapMb + " MB; residente " + residenteMb().map(m -> m + " MB").orElse("no disponible");
	}

	/** VmRSS de Linux, en MB; vacío fuera de Linux. */
	Optional<Long> residenteMb() {
		try {
			if (!Files.isReadable(estadoProceso)) {
				return Optional.empty();
			}
			return Files.readAllLines(estadoProceso)
				.stream()
				.filter(l -> l.startsWith("VmRSS:"))
				.findFirst()
				.map(l -> Long.parseLong(l.replaceAll("\\D+", "")) / 1024);
		}
		catch (IOException | NumberFormatException e) {
			return Optional.empty();
		}
	}

}
