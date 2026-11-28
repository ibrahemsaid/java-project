# Automated testing

The default test run is database-independent:

```powershell
.\mvnw.cmd test
```

JUnit 5 tests are discovered by Maven Surefire. Tests tagged
`database-integration` are excluded from the default run. JavaFX UI test classes
run in separate forked JVMs because JavaFX cannot be restarted after
`Platform.exit()`.

The default test run does not connect to MySQL. Public registration creates
USER accounts only; there is no application ADMIN-creation workflow. ADMIN
accounts are created manually through MySQL only.

The database integration suite is opt-in. Only run it after deliberately
preparing a disposable MySQL database, configuring `config/db.properties` for
that database, and confirming that its schema and fixture records are ready:

```powershell
.\mvnw.cmd -Pdatabase-integration-tests -Dsale.integration.database=inventory_management_test test
```

The integration tests may insert and remove temporary categories, products,
users, sales, and stock movements. Never point them at production or other data
that must be retained. The configured database name must end in `_test` and
match `config/db.properties`. Prepare the disposable database and its fixtures
separately; the profile does not create or migrate a database. The repository
schema script targets `inventory_management`, so do not run it directly for
this profile without a separately approved test-database preparation step.
