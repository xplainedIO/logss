# Contributing to logss

Thanks for your interest. Bug reports, ideas and pull requests are all welcome.

## Reporting a bug

Open an issue and include:

- What you did, what you expected and what happened.
- Your Java version, the OpenTelemetry Java agent version and your framework (e.g. Spring Boot 3.3, Hibernate 6).
- If you can, the span tree or SQL from the request. **Remove any real data first**: traces can contain values
  from your database.

## Suggesting a feature

Open an issue describing the problem you want solved before writing code, so we can agree on the approach.

## Pull requests

1. Fork the repository and create a branch from `main`.
2. Build and run the tests:

   ```bash
   ./mvnw verify
   ```

3. Keep the change focused: one fix or feature per pull request.
4. Add or update tests for analysis changes (see `src/test/java/com/logss/main/analysis/`).
5. Update `README.md` if the change affects how logss is used or configured.

### Code style

- Java: 4 spaces; comments say why, not what.
- UI: React function components in `frontend/src/components/`, styles in SCSS under `frontend/src/styles/`.

### Working on the UI

Start logss on port 4318, then run the Vite dev server, which proxies `/api` to it:

```bash
cd frontend
npm install
npm run dev
```

## License

By contributing, you agree that your contributions are licensed under the [MIT License](LICENSE).
