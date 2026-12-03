# Restaurant Database Commands

## Copy the project to your own directory

This copies the complete restaurant database project, including hidden files,
into a new folder in your home directory. It stops rather than merging with a
destination folder that already exists:

```bash
test ! -e "$HOME/CSC_478-copy" || {
  printf 'Destination already exists: %s\n' "$HOME/CSC_478-copy" >&2
  exit 1
}
cp -a /home/grace/CSC_478 "$HOME/CSC_478-copy"
```

To choose a different destination, replace both occurrences of
`$HOME/CSC_478-copy` with the directory you want. This is a full copy, including
the Git repository metadata and the generated `out` folder if present.

## Java source files ZIP

The [restaurant-java-sources.zip](./restaurant-java-sources.zip) archive in
this directory contains the Java source files from this project and the
provided `restaurantapptest.zip`. It includes `.java` source files only, not
compiled `.class` files.

## Start the database and web app

From the project directory, build and start both services:

```bash
docker compose up --build -d --wait
```

Open the web app at <http://localhost:8080/>. PostgreSQL is exposed for database
clients on `localhost:5433`; it is not an HTTP website. The local demo
credentials are database `restaurant_db`, user `postgres`, and password
`postgres_password`. Do not use the demo password outside local development.

The manager override is disabled unless `RESTAURANT_MANAGER_OVERRIDE_PASSWORD`
is set in the environment before Compose starts. Enter it without echoing it to
the terminal, then start the services:

```bash
read -rsp "Manager override secret: " RESTAURANT_MANAGER_OVERRIDE_PASSWORD
printf '\n'
export RESTAURANT_MANAGER_OVERRIDE_PASSWORD
docker compose up --build -d --wait
unset RESTAURANT_MANAGER_OVERRIDE_PASSWORD
```

Staff workspaces require an account configured with a role-specific password.
The default usernames are `manager`, `owner`, `admin`, `chef`, `waiter`, and
`host`; set the corresponding `RESTAURANT_AUTH_<ROLE>_PASSWORD` environment
variable before starting Compose. For example:

```bash
read -rsp "Manager account password: " RESTAURANT_AUTH_MANAGER_PASSWORD
printf '\n'
export RESTAURANT_AUTH_MANAGER_PASSWORD
docker compose up --build -d --wait
unset RESTAURANT_AUTH_MANAGER_PASSWORD
```

Override a username with `RESTAURANT_AUTH_<ROLE>_USERNAME`. Bootstrap account
passwords are BCrypt-hashed in memory when the app starts. A role with no
password configured has no enabled bootstrap login. Manager override
authorization remains a separate shared secret; its username must match the
name of an active manager in the `worker` table.

Waiters can view orders assigned to their own staff profile. Accounts created
through signup or staff management are linked automatically. To use the
configured bootstrap waiter login, also set `RESTAURANT_AUTH_WAITER_WORKER_ID`
to that waiter's `worker_id` from the `worker` table.

To enable the separate Owner login, use the default username `owner` and set an
Owner password before starting the app:

```bash
read -rsp "Owner account password: " RESTAURANT_AUTH_OWNER_PASSWORD
printf '\n'
export RESTAURANT_AUTH_OWNER_PASSWORD
docker compose up --build -d --wait java_app
unset RESTAURANT_AUTH_OWNER_PASSWORD
```

Sign in at `/login.html` with username `owner` and the password you entered.
The Owner login is separate from staff self-signup and is not stored in the
employee-account table.

If no Owner login is configured, the sign-in page offers one-time first-Owner
setup. Open the Owner sign-in page, choose **Set up first Owner account**, and
enter the owner name, username, and password. The first-Owner form has no setup
code; anyone who can reach the app before the first Owner is created can claim
Owner access. Do not expose the app to an untrusted network until the first
Owner account is created. Setup becomes unavailable after that first account.

Managers and owners can create staff accounts from the manager workspace.
New employee records and their BCrypt-hashed passwords are saved in the
database. Managers can create chef, waiter, and host accounts; only owners can
create manager, admin, or owner accounts. New passwords must be at least 12
characters long.

Staff can sign themselves up as a chef, waiter, or host without an invitation
code. Anyone who can reach the site can create one of these accounts, so do not
expose the app to an untrusted network. Self-signup cannot create manager,
admin, or owner accounts.

On the first start with a new PostgreSQL data volume, Compose initializes the
restaurant schema and demo data from `src/main/resources/Restaurant_Database.sql`.
Flyway applies versioned application migrations at startup. Existing non-empty
databases are baselined at version 0, then receive any pending migrations; this
preserves the existing restaurant data while creating the staff-account table.
Do not run `Restaurant_Database.sql` against a populated database: it drops and
recreates the restaurant tables.

To start only PostgreSQL:

```bash
docker compose up -d postgres_db
```

Check running containers:

```bash
docker ps
```

## Test the SQL Script

Recommended command. It finds the running PostgreSQL 16 container, creates a
uniquely named temporary database, checks repeat initialization and the
staff-account migration, and removes the temporary database:

```bash
./test_database.sh
```

To specify the container, PostgreSQL user, and database manually:

```bash
./test_database.sh my_postgres_db myuser mydatabase
```

For a container matching `docker-compose.yaml`:

```bash
./test_database.sh postgres_db postgres app
```

A successful test ends with:

```text
Database initialization and staff-account migration checks passed. Temporary database removed.
```

The notice about the temporary database not existing is harmless:

```text
NOTICE: database "restaurant_schema_test" does not exist, skipping
```

## Run the Complete Test Suite

Use Docker Compose to start a known-good local stack before running browser tests.
This sequence preserves the database volume and rebuilds the application image:

```bash
docker compose up --build -d --wait
./test_database.sh
./mvnw clean test
npm ci
npx playwright install chromium
npm run test:e2e
curl --fail --silent --show-error http://localhost:8080/login.html >/dev/null
```

The final command verifies that the application is serving HTTP successfully.
A clean test run should finish with Maven reporting `BUILD SUCCESS` and Playwright
reporting that all tests passed.

To run the test suite against a fresh database, stop the stack and delete the
PostgreSQL volume before starting it:

```bash
docker compose down -v
docker compose up --build -d --wait
./test_database.sh
./mvnw clean test
npm ci
npx playwright install chromium
npm run test:e2e
```

Warning: `docker compose down -v` deletes all local restaurant data.

The Playwright configuration uses `http://127.0.0.1:8080`, so the browser suite
must be run while `java_app` is healthy on port 8080. To start only the services
needed for a test rerun:

```bash
docker compose up -d postgres_db
docker compose up --build -d --wait java_app
npm run test:e2e
```

## Open PostgreSQL

Connect to PostgreSQL from a terminal:

```bash
docker exec -it postgres_db psql -U postgres -d restaurant_db
```

Inside `psql`, list tables:

```sql
\dt
```

View table structure:

```sql
\d worker
```

Run a query:

```sql
SELECT * FROM worker;
```

Exit `psql`:

```sql
\q
```

## Git and GitHub Commands

### Check status

```bash
git status
```

### Stage changes

```bash
git add .
```

### Commit changes

```bash
git commit -m "Describe your changes here"
```

### Push to GitHub

```bash
git push
```

### Set upstream for the current branch

This is required when Git says the current branch has no upstream branch:

```bash
git push --set-upstream origin main
```

If you are on a different branch, use:

```bash
git push --set-upstream origin HEAD
```

### Push a new branch to GitHub

```bash
git push -u origin <branch-name>
```

### When the remote has newer commits

This happens when Git rejects the push because the remote branch has changes you do not have locally:

```bash
git fetch origin
git pull --rebase origin main
git push --set-upstream origin main
```

If you are on a different branch, replace `main` with the current branch name or use `HEAD`:

```bash
git fetch origin
git pull --rebase origin HEAD
git push --set-upstream origin HEAD
```

### Commit and push in one flow

```bash
git add .
git commit -m "Describe your changes here"
git push
```

### Full safe workflow for a repo that is already connected to GitHub

```bash
git status
git add .
git commit -m "Describe your changes here"
git pull --rebase origin main
git push --set-upstream origin main
```

### If you are using VS Code Git UI

1. Open the Source Control panel in VS Code.
2. Review the changed files.
3. Click the plus button to stage files, or use the command palette for staging.
4. Enter a commit message.
5. Click Commit.
6. If Git asks for a rebase or shows remote changes, resolve the conflicts in VS Code.
7. Then click Sync Changes or run `git push` from the terminal.

### Helpful verification commands

Check tracking status:

```bash
git branch -vv
```

Check the remote and branch setup:

```bash
git remote -v
git status
```

## Run the web app without Docker

Keep PostgreSQL running and do not run the Docker app on port 8080 at the same
time. To keep the Docker app available, start Maven on a different port:

```bash
docker compose up -d --wait postgres_db
./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=8081
```

Open <http://localhost:8081/>. Alternatively, stop only the Docker app
container, keep PostgreSQL running, and use the default Maven port:

```bash
docker compose stop java_app
docker compose up -d --wait postgres_db
./mvnw spring-boot:run
```

The default local database connection matches the Compose settings. Override
`SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and
`SPRING_DATASOURCE_PASSWORD` if your database uses different credentials.

## Stop the services

Stop the containers without deleting database data:

```bash
docker compose down
```

Do not use `docker compose down -v` unless you intentionally want to delete the PostgreSQL volume and all stored data.