# Contributing

Thanks for your interest in improving the University Assessment Platform.

## Before you start

- Read the project scope and setup instructions in the [README](../README.md).
- This repository currently contains the Phase 1 foundation and security core. Courses, chapters, assessments, Excel imports, and AI question generation are planned for later phases.
- Keep changes focused and avoid committing secrets, local `.env` files, credentials, or real student data.

## Development checks

Run the relevant checks before opening a pull request:

### Backend

```powershell
cd backend
mvn test
```

For the PostgreSQL container integration test (Docker required):

```powershell
mvn verify -Dit.test=PostgresFlywayMigrationIT
```

### Frontend

```powershell
cd frontend
npm install
npm run build
npm test
```

## Pull request process

1. Create a branch for your change.
2. Make a focused change and include tests when appropriate.
3. Run the relevant checks above.
4. Open a pull request describing the problem, the change, and how it was verified.
5. Address review feedback before merging.

Please do not include passwords, API keys, access tokens, private keys, or personal student information in commits or issues.
