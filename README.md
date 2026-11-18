# Cabinet médical - backend

Spring Boot backend of the medical practice management application (lives in `backend/` of the team repository).
**Current state: Phase 0 (approved and verified).** Project foundation, database roles + Flyway, JWT/Argon2 security skeleton,
error handling, OpenAPI and essential tests. No business endpoints yet; they start in Phase 1.

## Prerequisites
* JDK 25 and Maven 3.9+
* Docker (PostgreSQL for development, and **required by the integration tests**)

## First run
```bash
cp .env.example .env         # fill in every empty value (generate secrets: openssl rand -base64 48)
docker compose -f docker-compose.dev.yml --env-file .env up -d
```
Create your personal, git-ignored configuration from the committed template:
```bash
cp config/application-local.example.yml config/application-local.yml   # then edit it with your own values
```
It holds your database URLs/passwords and your JWT secret (at least 32 characters). Spring Boot loads
`config/application-local.yml` automatically when the `local` profile is active **and the working directory is `backend/`**
(in an IDE, set the run configuration's working directory to the `backend` folder).
The file lives outside `src/`, so it is never packaged into the jar or the Docker image. Run with both profiles:
```bash
mvn spring-boot:run -Dspring-boot.run.profiles=dev,local
```
* Health: http://localhost:8080/actuator/health
* Swagger UI (dev profile only): http://localhost:8080/swagger-ui.html

The PostgreSQL role script only runs on an empty data directory. After changing role passwords, recreate the volume:
`docker compose -f docker-compose.dev.yml down -v` (this deletes the dev database). The image is `postgres:18.6`;
PostgreSQL 18 images keep data under `/var/lib/postgresql`, so the compose volume is mounted there.

## Tests
```bash
mvn verify                    # unit tests (Surefire) then integration tests (Failsafe)
mvn test -Dtest='*IT'         # integration tests only (PowerShell: "-Dtest=*IT")
```
* Unit tests (no Docker): `PasswordHashingTest` (2), `JwtTokenServiceTest` (4).
* Integration tests (Docker required, PostgreSQL 18.6 container started with the project's own role script): `FoundationIT` (4), `DatabasePermissionsIT` (4), `JwtSecurityIT` (15).
  They check that Flyway runs as `cabinet_owner`, the application runs as `cabinet_app` (no DDL), `metabase_ro` cannot read application tables,
  the append-only privilege mechanism works, and 401/403/400/404 behaviour and the problem+json format.

## Layout
`common/` shared kernel (config, exceptions, security) · one package per module: `auth user patient doctor scheduling medical notification billing audit consent reporting`
(each with `api/ service/ domain/` as it is implemented). Migrations: `src/main/resources/db/migration`. Role setup: `docker/postgres/init/01-roles.sh`.

## Docs
`docs/decisions.md` · `docs/auth.md` (JWT, storage, logout, lock behaviour) · `docs/api-conventions.md` (error format and codes) · `docs/external-services.md` (Mailpit, Firebase, encryption key)

## Docker image
`docker build -t cabinet-backend .` - configured only through environment variables (see `.env.example`). The team's Docker Compose file is owned by Member 4.
