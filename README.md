# scandalo-backend

Backend Core de **Scandalo**: API REST en Java 25 con Spring Boot y JDBC (sin JPA), sobre PostgreSQL de Supabase. Se publica en Render como imagen Docker.

La especificación está en el repositorio [Desarrollo](https://github.com/scandalo-ecosystem/Desarrollo), en `docs/especificacion/`.

## Requisitos

- Java 25 (Temurin). Maven no hace falta: se usa `./mvnw`.
- Docker, para las pruebas de integración con Testcontainers.

## Uso

| Qué | Comando |
|---|---|
| Pruebas, cobertura (mínimo 80% en dominio y servicios) | `./mvnw verify` |
| Medición con 200 locales y un año de datos (pide Docker y Node; ocupa 1,2 GB hasta `--limpiar`) | `./mvnw package -DskipTests` y `node medicion/medir.mjs --conexiones=30` |
| Colección de Postman por rol, contra una base vacía (pide Docker y Node) | `./mvnw package -DskipTests` y `node postman/correr.mjs` |
| Correr en local con una base PostgreSQL en contenedor | `./mvnw spring-boot:test-run` |
| Correr contra una base propia | completar `.env` a partir de `.env.example` y `./mvnw spring-boot:run` |
| Imagen Docker | `docker build -t scandalo-backend .` |

`GET /estado` responde `{"servicio", "version", "estado"}` sin consultar la base: lo usan Render y la página de estado de la web.

## Paquetes

`ar.com.scandalo.<módulo>.{controlador, servicio, dominio, repositorio}`, con los módulos `sg`, `id`, `pp`, `in`, `pc`, `an` y `rd` (los códigos de Dominio). Lo compartido va en `ar.com.scandalo.comun`.
