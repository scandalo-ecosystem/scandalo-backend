package ar.com.scandalo.comun.monitor;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MonitorMemoriaTest {

	@Test
	void leeLaMemoriaResidenteDeLinux(@TempDir Path dir) throws IOException {
		Path status = dir.resolve("status");
		Files.writeString(status, "Name:\tjava\nVmRSS:\t  262144 kB\nThreads:\t30\n");

		MonitorMemoria monitor = new MonitorMemoria(status);

		assertThat(monitor.residenteMb()).contains(256L);
		assertThat(monitor.linea()).contains("residente 256 MB");
		monitor.registrar();
	}

	@Test
	void sinArchivoNoFalla(@TempDir Path dir) {
		assertThat(new MonitorMemoria(dir.resolve("no-existe")).linea()).contains("residente no disponible");
	}

}
