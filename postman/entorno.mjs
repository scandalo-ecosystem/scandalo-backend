// Lo que comparten la colección de Postman y la medición: un Supabase simulado, con sus claves
// públicas y Storage, y tokens firmados para usuarios inventados.
import { execFileSync } from 'node:child_process';
import { generateKeyPairSync, randomUUID, sign } from 'node:crypto';
import { createServer } from 'node:http';

export const docker = (args, input) => execFileSync('docker', args, { encoding: 'utf8', input }).trim();
export const espera = (ms) => new Promise((r) => setTimeout(r, ms));

export async function hasta(que, listo) {
  for (let i = 0; i < 180; i++) {
    if (await listo()) return;
    await espera(1000);
  }
  throw new Error(`No arrancó: ${que}`);
}

/** @param host nombre con el que el backend llega a esta computadora */
export async function simularSupabase(host = 'localhost') {
  const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'P-256' });
  const jwks = { keys: [{ ...publicKey.export({ format: 'jwk' }), kid: 'prueba', alg: 'ES256', use: 'sig' }] };
  const servidor = createServer((pedido, respuesta) => {
    pedido.resume().on('end', () => {
      respuesta.setHeader('Content-Type', 'application/json');
      respuesta.end(JSON.stringify(pedido.url.endsWith('/jwks.json') ? jwks : {}));
    });
  });
  await new Promise((r) => servidor.listen(0, r));
  const url = `http://${host}:${servidor.address().port}`;

  function token(id) {
    const parte = (o) => Buffer.from(JSON.stringify(o)).toString('base64url');
    const ahora = Math.floor(Date.now() / 1000);
    const datos = `${parte({ alg: 'ES256', kid: 'prueba', typ: 'JWT' })}.${parte({
      sub: id,
      iss: `${url}/auth/v1`,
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

  return { url, token, cerrar: () => servidor.close() };
}
