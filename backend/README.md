# Orbit workforce app

The app is a Tomcat 9 (Servlet 4 / `javax.servlet`) WAR backed by PostgreSQL.
It includes employee sign-up/sign-in, session logout, attendance clock-in/out,
monthly payroll status, and admin salary management.

## Database setup

Create a PostgreSQL database and user, then apply the schema:

```sh
psql "$DATABASE_URL" -f src/main/resources/db/schema.sql
```

Set these environment variables for Tomcat:

```text
DATABASE_URL=jdbc:postgresql://localhost:5432/orbit
DATABASE_USER=orbit
DATABASE_PASSWORD=...
ADMIN_BOOTSTRAP_TOKEN=...
```

Build `target/orbit.war` with `mvn package` and deploy it to Tomcat 9. Use
HTTPS in production and configure the Tomcat session cookie's `Secure` and
`SameSite=Lax` attributes at the container or reverse proxy.

The first account registered after schema setup must provide
`ADMIN_BOOTSTRAP_TOKEN` and becomes the administrator; later registrations
become employees. Generate a strong, one-time setup value and do not expose
the app publicly until the initial administrator account is created.
Administrators assign fixed monthly
salaries and mark monthly payroll entries as paid. Employees can view their
own salary and payroll status and record their own attendance sessions.

Password hashes use PBKDF2-HMAC-SHA256 with a random per-account salt. Payroll
records are tracking data only; marking a record paid does not initiate a bank
transfer or calculate tax, deductions, overtime, or prorated salary.
