CREATE TABLE IF NOT EXISTS employees (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    full_name VARCHAR(120) NOT NULL,
    email VARCHAR(254) NOT NULL UNIQUE,
    password_salt BYTEA NOT NULL,
    password_hash BYTEA NOT NULL,
    role VARCHAR(16) NOT NULL CHECK (role IN ('admin', 'employee')),
    monthly_salary NUMERIC(12, 2) CHECK (monthly_salary IS NULL OR monthly_salary >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS registration_lock (
    id SMALLINT PRIMARY KEY CHECK (id = 1)
);

INSERT INTO registration_lock (id) VALUES (1) ON CONFLICT (id) DO NOTHING;

CREATE TABLE IF NOT EXISTS attendance_sessions (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    employee_id BIGINT NOT NULL REFERENCES employees(id),
    clock_in TIMESTAMPTZ NOT NULL DEFAULT now(),
    clock_out TIMESTAMPTZ,
    CHECK (clock_out IS NULL OR clock_out > clock_in)
);

CREATE UNIQUE INDEX IF NOT EXISTS one_open_attendance_per_employee
    ON attendance_sessions (employee_id) WHERE clock_out IS NULL;

CREATE INDEX IF NOT EXISTS attendance_employee_clock_in
    ON attendance_sessions (employee_id, clock_in DESC);

CREATE TABLE IF NOT EXISTS payroll_entries (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    employee_id BIGINT NOT NULL REFERENCES employees(id),
    period_start DATE NOT NULL,
    amount NUMERIC(12, 2) NOT NULL CHECK (amount >= 0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('paid')),
    paid_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (employee_id, period_start)
);
