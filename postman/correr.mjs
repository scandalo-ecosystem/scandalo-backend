// Corre la colección de Postman contra el backend compilado, con una base vacía y un Supabase
// simulado (claves públicas y Storage). No usa cuentas, claves ni datos reales.
//   ./mvnw package -DskipTests && node postman/correr.mjs
import { execFileSync, spawn, spawnSync } from 'node:child_process';
import { generateKeyPairSync, randomUUID, sign } from 'node:crypto';
import { mkdtempSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const aqui = dirname(fileURLToPath(import.meta.url));
const raiz = resolve(aqui, '..');
const PUERTO = 18080;
const url = `http://localhost:${PUERTO}`;
// Fuera del proyecto: así el backend no encuentra .env.secretos ni puede mandar correos.
const carpeta = mkdtempSync(join(tmpdir(), 'scandalo-postman-'));
const contenedor = `scandalo-postman-${randomUUID().slice(0, 8)}`;
const docker = (args, input) => execFileSync('docker', args, { encoding: 'utf8', input }).trim();
const espera = (ms) => new Promise((r) => setTimeout(r, ms));

async function hasta(que, listo) {
  for (let i = 0; i < 120; i++) {
    if (await listo()) return;
    await espera(1000);
  }
  throw new Error(`No arrancó: ${que}`);
}

const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'P-256' });
const jwks = { keys: [{ ...publicKey.export({ format: 'jwk' }), kid: 'prueba', alg: 'ES256', use: 'sig' }] };
const supabase = createServer((pedido, respuesta) => {
  pedido.resume().on('end', () => {
    respuesta.setHeader('Content-Type', 'application/json');
    respuesta.end(JSON.stringify(pedido.url.endsWith('/jwks.json') ? jwks : {}));
  });
});
await new Promise((r) => supabase.listen(0, r));
const urlSupabase = `http://localhost:${supabase.address().port}`;

function token(id) {
  const parte = (o) => Buffer.from(JSON.stringify(o)).toString('base64url');
  const ahora = Math.floor(Date.now() / 1000);
  const datos = `${parte({ alg: 'ES256', kid: 'prueba', typ: 'JWT' })}.${parte({
    sub: id,
    iss: `${urlSupabase}/auth/v1`,
    aud: 'authenticated',
    iat: ahora,
    exp: ahora + 3600,
    email: `${id}@ejemplo.com`,
    session_id: randomUUID(),
    user_metadata: { consentimiento_at: '2026-01-01T00:00:00Z' },
  })}`;
  const firma = sign('sha256', Buffer.from(datos), { key: privateKey, dsaEncoding: 'ieee-p1363' });
  return `${datos}.${firma.toString('base64url')}`;
}

let backend;
let codigo = 1;
try {
  docker(['run', '-d', '--rm', '--name', contenedor, '-e', 'POSTGRES_PASSWORD=local', '-e',
    'POSTGRES_DB=scandalo', '-p', '127.0.0.1::5432', 'postgres:17-alpine']);
  const puertoBase = docker(['port', contenedor, '5432']).split('\n')[0].split(':').pop();
  // La imagen arranca dos veces; por la red solo responde la definitiva.
  await hasta('la base', () => spawnSync('docker', ['exec', contenedor, 'pg_isready', '-h', '127.0.0.1']).status === 0);

  const jar = readdirSync(join(raiz, 'target')).find((f) => /^scandalo-backend.*\.jar$/.test(f));
  if (!jar) throw new Error('Falta compilar: ./mvnw package -DskipTests');
  backend = spawn('java', ['-jar', join(raiz, 'target', jar)], {
    cwd: carpeta,
    stdio: ['ignore', 'pipe', 'pipe'],
    env: {
      PATH: process.env.PATH,
      SystemRoot: process.env.SystemRoot,
      TEMP: carpeta,
      SERVER_PORT: String(PUERTO),
      DB_URL: `jdbc:postgresql://localhost:${puertoBase}/scandalo`,
      DB_USUARIO: 'postgres',
      DB_CONTRASENA: 'local',
      SUPABASE_URL: urlSupabase,
      SUPABASE_CLAVE_PUBLICA: 'publica-de-prueba',
      SUPABASE_CLAVE_SECRETA: 'secreta-de-prueba',
      WEB_URL: 'http://localhost:4200',
    },
  });
  let salida = '';
  for (const flujo of [backend.stdout, backend.stderr]) flujo.on('data', (d) => (salida = (salida + d).slice(-6000)));
  await hasta('el backend', async () => {
    if (backend.exitCode !== null) throw new Error(`El backend se cerró:\n${salida}`);
    return fetch(`${url}/estado`).then((r) => r.ok, () => false);
  });

  const ids = Object.fromEntries(['dueno', 'encargado', 'cocinero', 'ajeno'].map((r) => [r, randomUUID()]));
  const negocio = randomUUID();
  const ajeno = randomUUID();
  docker(['exec', '-i', contenedor, 'psql', '-U', 'postgres', '-d', 'scandalo', '-v', 'ON_ERROR_STOP=1', '-q'], `
    insert into public.usuarios (id, email, nombre, consentimiento_at) values
      ${Object.entries(ids).map(([rol, id]) => `('${id}', '${id}@ejemplo.com', '${rol}', now())`).join(',')};
    insert into public.negocios (id, nombre, tipo_rubro, plan) values
      ('${negocio}', 'Resto', 'RESTAURANTE', 'AVANZADO'), ('${ajeno}', 'Otro', 'BAR', 'BASICO');
    insert into public.usuario_negocios (usuario_id, negocio_id, rol) values
      ('${ids.dueno}', '${negocio}', 'DUENO'), ('${ids.encargado}', '${negocio}', 'ENCARGADO'),
      ('${ids.cocinero}', '${negocio}', 'COCINERO'), ('${ids.ajeno}', '${ajeno}', 'DUENO');`);

  const factura = join(carpeta, 'factura.pdf');
  const documento = join(carpeta, 'documento.docx');
  writeFileSync(factura, '%PDF-1.4\n%%EOF\n');
  writeFileSync(documento, 'PK\u0003\u0004 no es una factura');
  const variables = {
    url, negocio, negocio_ajeno: ajeno, factura, documento,
    ...Object.fromEntries(Object.entries(ids).map(([rol, id]) => [`token_${rol}`, token(id)])),
  };
  const entorno = join(carpeta, 'entorno.json');
  writeFileSync(entorno, JSON.stringify({
    name: 'local', values: Object.entries(variables).map(([key, value]) => ({ key, value, enabled: true })),
  }));
  const newman = spawn(`npx -y newman@6.2.3 run "${join(aqui, 'scandalo.postman_collection.json')}" -e "${entorno}" --color off`,
    { shell: true, stdio: 'inherit' });
  codigo = await new Promise((r) => newman.on('close', r));
} catch (e) {
  console.error(e.message);
} finally {
  if (backend && backend.exitCode === null) {
    backend.kill();
    await new Promise((r) => backend.on('close', r));
  }
  spawnSync('docker', ['stop', '-t', '2', contenedor]);
  supabase.close();
  rmSync(carpeta, { recursive: true, force: true });
}
process.exit(codigo);
