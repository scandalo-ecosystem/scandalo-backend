// Mide las pantallas (RNF-01) y 200 locales a la vez (RNF-10) con el servidor de producción que fija
// Arquitectura, 0,5 CPU y 512 MB, y con la demora de red que hay entre Render y Supabase.
//   ./mvnw package -DskipTests && node medicion/medir.mjs            (usa la base si ya está cargada)
//   node medicion/medir.mjs --limpiar                                (borra la base de la medición)
// Opciones: --conexiones=10  --demora=120  --segundos=60  --pausa=10
import { spawnSync } from 'node:child_process';
import { readdirSync, readFileSync } from 'node:fs';
import { createServer, connect } from 'node:net';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { docker, espera, hasta, simularSupabase } from '../postman/entorno.mjs';

const aqui = dirname(fileURLToPath(import.meta.url));
const raiz = resolve(aqui, '..');
const opcion = (n, v) => process.argv.find((a) => a.startsWith(`--${n}=`))?.split('=')[1] ?? v;
const CONEXIONES = opcion('conexiones', '');
const DEMORA = Number(opcion('demora', 120));
const SEGUNDOS = Number(opcion('segundos', 60));
const PAUSA = Number(opcion('pausa', 10));
const BASE = 'scandalo-medicion-pg';
const SERVIDOR = 'scandalo-medicion-backend';
const psql = (sql) => docker(['exec', '-i', BASE, 'psql', '-U', 'postgres', '-d', 'scandalo', '-Atq', '-v', 'ON_ERROR_STOP=1'], sql);

if (process.argv.includes('--limpiar')) {
  spawnSync('docker', ['rm', '-f', '-v', SERVIDOR, BASE]);
  process.exit(0);
}

if (spawnSync('docker', ['start', BASE]).status !== 0) {
  docker(['run', '-d', '--name', BASE, '-e', 'POSTGRES_PASSWORD=local', '-e', 'POSTGRES_DB=scandalo', '-p',
    '127.0.0.1::5432', 'postgres:17-alpine', '-c', 'fsync=off', '-c', 'max_wal_size=4GB']);
  await hasta('la base', () => spawnSync('docker', ['exec', BASE, 'pg_isready', '-h', '127.0.0.1']).status === 0);
  const carpeta = join(raiz, 'src/main/resources/db/migration');
  const version = (f) => Number(f.match(/^V(\d+)/)[1]);
  for (const f of readdirSync(carpeta).sort((a, b) => version(a) - version(b))) psql(readFileSync(join(carpeta, f), 'utf8'));
  console.log('Cargando 200 locales con un año de datos (unos minutos)…');
  psql(readFileSync(join(aqui, 'datos.sql'), 'utf8'));
}
await hasta('la base', () => spawnSync('docker', ['exec', BASE, 'pg_isready', '-h', '127.0.0.1']).status === 0);
const puertoBase = docker(['port', BASE, '5432']).split('\n')[0].split(':').pop();

// La base «lejos»: cada paquete llega la mitad de la demora después, sin frenar a los que siguen.
let demora = 0;
const lejos = createServer((a) => {
  const b = connect(puertoBase, '127.0.0.1');
  for (const [x, y] of [[a, b], [b, a]]) {
    x.setNoDelay(true);
    x.on('data', (d) => (demora ? setTimeout(() => y.writable && y.write(d), demora / 2) : y.write(d)));
    x.on('close', () => y.destroy());
    x.on('error', () => y.destroy());
  }
});
await new Promise((r) => lejos.listen(0, r));
const supabase = await simularSupabase('host.docker.internal');

const lista = (sql) => psql(sql).split('\n').map((l) => l.trim().split('|'));
const locales = lista(`select l.usuario, l.negocio, (select id from ins where n = l.n and k = 0),
    (select id from pl where n = l.n and k = 0), (select id from prov where n = l.n and k = 0),
    (select id from comprobantes where negocio_id = l.negocio limit 1)
  from locales l order by n`)
  .map(([usuario, negocio, insumo, plato, proveedor, comprobante]) => ({
    cabeceras: { Authorization: `Bearer ${supabase.token(usuario)}`, 'X-Negocio-Id': negocio },
    insumo, plato, proveedor, comprobante,
  }));

/** Los pedidos de cada pantalla; van juntos, como en la web. El contador de alertas va en todas. */
const PANTALLAS = {
  Dashboard: () => ['/dashboard'],
  Insumos: () => ['/ingredientes', '/ingredientes/resumen', '/ingredientes/categorias'],
  'Historial de un insumo': (l) => [`/ingredientes/${l.insumo}/historial`],
  'Stock de un insumo': (l) => [`/ingredientes/${l.insumo}/movimientos`],
  Menú: () => ['/platos', '/platos/margenes', '/cartas/actual'],
  Escandallo: (l) => [`/platos/${l.plato}`],
  'Ventas del día': () => ['/ventas'],
  Proveedores: () => ['/proveedores', '/proveedores/compras'],
  'Un proveedor': (l) => [`/proveedores/${l.proveedor}`, `/pedidos?proveedorId=${l.proveedor}`],
  Facturas: () => ['/comprobantes', '/comprobantes/gasto', '/comprobantes/proveedores'],
  'Una factura': (l) => [`/comprobantes/${l.comprobante}/detalle`],
  Alertas: () => ['/alertas', '/alertas/configuracion'],
  'Reporte de platos': () => ['/reportes/costos-margenes?periodo=12-meses'],
  'Reporte de insumos': () => ['/reportes/precios-insumos?periodo=12-meses'],
  'Reporte de compras': () => ['/reportes/compras-proveedor?periodo=12-meses'],
};

let url;
async function abrir(local, pantalla) {
  const inicio = performance.now();
  const fallas = [];
  await Promise.all(['/alertas/sin-leer', ...PANTALLAS[pantalla](local)].map(async (ruta) => {
    try {
      const r = await fetch(url + ruta, { headers: local.cabeceras });
      await r.arrayBuffer();
      if (!r.ok) fallas.push(`${r.status} ${ruta}`);
    } catch (e) {
      fallas.push(`${e.cause?.code ?? e.message} ${ruta}`);
    }
  }));
  return { ms: performance.now() - inicio, fallas };
}
const percentil = (v, p) => Math.round([...v].sort((a, b) => a - b)[Math.max(0, Math.ceil((v.length * p) / 100) - 1)] ?? 0);

let codigo = 1;
try {
  const jar = readdirSync(join(raiz, 'target')).find((f) => /^scandalo-backend.*\.jar$/.test(f));
  spawnSync('docker', ['rm', '-f', SERVIDOR]);
  docker(['run', '-d', '--name', SERVIDOR, '--cpus=0.5', '--memory=512m', '--memory-swap=512m',
    '--add-host=host.docker.internal:host-gateway', '-p', '127.0.0.1::8080',
    '-v', `${join(raiz, 'target', jar)}:/app.jar:ro`,
    '-e', 'JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75 -XX:+UseSerialGC',
    '-e', `DB_URL=jdbc:postgresql://host.docker.internal:${lejos.address().port}/scandalo`,
    '-e', 'DB_USUARIO=postgres', '-e', 'DB_CONTRASENA=local', '-e', `SUPABASE_URL=${supabase.url}`,
    '-e', 'SUPABASE_CLAVE_PUBLICA=publica-de-prueba', '-e', 'WEB_URL=http://localhost:4200',
    '-e', 'SPRING_FLYWAY_ENABLED=false',
    ...(CONEXIONES ? ['-e', `DB_CONEXIONES=${CONEXIONES}`] : []),
    'eclipse-temurin:25-jre', 'java', '-jar', '/app.jar']);
  url = `http://${docker(['port', SERVIDOR, '8080']).split('\n')[0]}`;
  await hasta('el backend', () => fetch(`${url}/estado`).then((r) => r.ok, () => false));

  // Java arranca en frío: se calienta sin demora, como un servidor que lleva un rato andando.
  for (let v = 0; v < 6; v++) {
    for (const p of Object.keys(PANTALLAS)) {
      await Promise.all(locales.slice(v * 5, v * 5 + 5).map((l) => abrir(l, p)));
    }
  }
  demora = DEMORA;

  console.log(`\nLocal grande (200 insumos, 200 platos, un año), base a ${DEMORA} ms. Límite: 2000 ms`);
  for (const p of Object.keys(PANTALLAS)) {
    const r = [];
    for (let i = 0; i < 5; i++) r.push(await abrir(locales[0], p));
    console.log(`  ${p.padEnd(24)} ${String(percentil(r.map((x) => x.ms), 50)).padStart(5)} ms ${r.flatMap((x) => x.fallas)[0] ?? ''}`);
  }

  // Recálculo (RNF-01): cambian de precio los 200 insumos del local grande, que tocan sus 200 platos.
  const costoPlatos = () => psql(`select sum(costo_base_calculado) from platos p join locales l on l.negocio = p.negocio_id where l.n = 1`);
  const antes = costoPlatos();
  const cambios = lista('select i.id, round(g.costo_unitario_actual * 1.01, 2) from ins i join ingredientes g on g.id = i.id where i.n = 1')
    .map(([id, precio]) => ({ id, precio: Number(precio) }));
  const comienzo = performance.now();
  const recalculo = await fetch(`${url}/ingredientes/precios`, {
    method: 'PUT',
    headers: { ...locales[0].cabeceras, 'Content-Type': 'application/json' },
    body: JSON.stringify(cambios),
  });
  const tardo = Math.round(performance.now() - comienzo);
  console.log(`\nRecálculo de 200 platos: ${tardo} ms (límite 5000) · respuesta ${recalculo.status} · ${costoPlatos() === antes ? 'NO cambiaron los costos' : 'costos cambiados'}`);

  // La primera va aparte: Java todavía no ejecutó ese camino.
  for (const cuantos of [2, 20]) {
    const tiempos = [];
    const anular = [];
    for (let v = 0; v < 6; v++) {
      const factura = {
        tipo: 'FACTURA', proveedorId: locales[0].proveedor, numero: `M-${cuantos}-${v}-${Date.now()}`, total: 40000,
        yaEntro: false, fecha: psql('select current_date - 1'),
        items: cambios.slice(0, cuantos).map(({ id }, i) => ({ descripcion: `Renglón ${i}`, cantidad: 2, unidad: 'KG',
          precio: 1000 + i + v * 100, subtotal: 2 * (1000 + i + v * 100), dudoso: false, excluido: false, ingredienteId: id })),
      };
      const inicio = performance.now();
      const r = await fetch(`${url}/comprobantes/manuales/confirmar`, {
        method: 'POST',
        headers: { ...locales[0].cabeceras, 'Content-Type': 'application/json' },
        body: JSON.stringify(factura),
      });
      tiempos.push(Math.round(performance.now() - inicio));
      if (!r.ok) throw new Error(`Confirmar: ${r.status} ${await r.text()}`);
      const id = psql(`select id from comprobantes where numero_comprobante = '${factura.numero}'`);
      const desde = performance.now();
      const a = await fetch(`${url}/comprobantes/${id}/anular`, { method: 'POST', headers: locales[0].cabeceras });
      anular.push(Math.round(performance.now() - desde));
      if (!a.ok) throw new Error(`Anular: ${a.status} ${await a.text()}`);
    }
    console.log(`Confirmar una factura de ${cuantos} ítems: ${percentil(tiempos.slice(1), 50)} ms (la primera, ${tiempos[0]} ms)`);
    console.log(`Anularla: ${percentil(anular.slice(1), 50)} ms (la primera, ${anular[0]} ms)`);
  }

  console.log(`\n200 locales a la vez, una pantalla nueva cada ${PAUSA} s, durante ${SEGUNDOS} s`);
  const fin = performance.now() + SEGUNDOS * 1000;
  const nombres = Object.keys(PANTALLAS);
  const todo = [];
  await Promise.all(locales.map(async (l) => {
    await espera(Math.random() * PAUSA * 1000);
    while (performance.now() < fin) {
      const p = nombres[Math.floor(Math.random() * nombres.length)];
      const r = await abrir(l, p);
      todo.push({ p, ...r });
      await espera(PAUSA * 1000 * (0.5 + Math.random()));
    }
  }));
  const ms = todo.map((x) => x.ms);
  const fallas = todo.flatMap((x) => x.fallas);
  console.log(`  ${todo.length} pantallas · mitad ${percentil(ms, 50)} ms · 95% ${percentil(ms, 95)} ms · máximo ${percentil(ms, 100)} ms`);
  console.log(`  en menos de 2 s: ${((100 * ms.filter((x) => x < 2000).length) / ms.length).toFixed(1)}% · fallas: ${fallas.length} ${fallas[0] ?? ''}`);
  console.log(`  ${docker(['stats', '--no-stream', '--format', 'memoria {{.MemUsage}} · CPU {{.CPUPerc}}', SERVIDOR])}`);
  codigo = 0;
} catch (e) {
  console.error(e.message);
  console.error(spawnSync('docker', ['logs', '--tail', '15', SERVIDOR], { encoding: 'utf8' }).stdout);
} finally {
  spawnSync('docker', ['rm', '-f', SERVIDOR]);
  supabase.cerrar();
  lejos.close();
}
process.exit(codigo);
