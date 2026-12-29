# Testing Guide

This guide lists the verification commands for the current Phase 1 foundation and security core.

## Backend unit and security integration tests

Run from the `backend` directory:

```powershell
mvn test
```

These tests use the project's configured H2 PostgreSQL compatibility mode and Flyway migrations.

## PostgreSQL container integration test

Docker must be available. Run from the `backend` directory:

```powershell
mvn verify -Dit.test=PostgresFlywayMigrationIT
```

This runs the PostgreSQL/Testcontainers migration integration test.

## Frontend build and unit tests

Run from the `frontend` directory:

```powershell
npm install
npm run build
npm test
```

The production build checks TypeScript and bundles the Vite application. The test command runs the frontend unit tests.

## Before opening a pull request

- Run the checks relevant to the files you changed.
- Include or update tests when changing application behavior.
- In the pull request description, list the commands you ran and whether they passed.
- If a check could not be run, state why rather than reporting it as passed.

For the full local setup, see the [README](../README.md). For contribution workflow and project scope, see [CONTRIBUTING.md](CONTRIBUTING.md).
