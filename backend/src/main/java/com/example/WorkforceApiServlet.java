package com.example;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.Locale;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

@WebServlet("/api/*")
public class WorkforceApiServlet extends HttpServlet {
    private static final int SESSION_TIMEOUT_SECONDS = 8 * 60 * 60;

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        try {
            String path = path(request);
            if ("/session".equals(path)) {
                sessionInfo(request, response);
                return;
            }

            User user = requireUser(request);
            if (user == null) {
                error(response, HttpServletResponse.SC_UNAUTHORIZED, "Sign in to continue.");
                return;
            }

            switch (path) {
                case "/attendance":
                    attendance(user, response);
                    break;
                case "/payroll":
                    payroll(user, request, response);
                    break;
                case "/employees":
                    requireAdmin(user, response);
                    if (response.getStatus() != HttpServletResponse.SC_FORBIDDEN) {
                        employees(response);
                    }
                    break;
                default:
                    error(response, HttpServletResponse.SC_NOT_FOUND, "Endpoint not found.");
            }
        } catch (SQLException exception) {
            serverError(response, exception);
        }
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        try {
            String path = path(request);
            switch (path) {
                case "/auth/register":
                    register(request, response);
                    return;
                case "/auth/login":
                    login(request, response);
                    return;
                case "/auth/logout":
                    logout(request, response);
                    return;
                default:
                    break;
            }

            User user = requireUser(request);
            if (user == null) {
                error(response, HttpServletResponse.SC_UNAUTHORIZED, "Sign in to continue.");
                return;
            }
            if (!validCsrf(request, user)) {
                error(response, HttpServletResponse.SC_FORBIDDEN, "Refresh the page and try again.");
                return;
            }

            switch (path) {
                case "/attendance/clock-in":
                    clockIn(user, response);
                    break;
                case "/attendance/clock-out":
                    clockOut(user, response);
                    break;
                case "/employees/salary":
                    requireAdmin(user, response);
                    if (response.getStatus() != HttpServletResponse.SC_FORBIDDEN) {
                        setSalary(request, response);
                    }
                    break;
                case "/payroll/paid":
                    requireAdmin(user, response);
                    if (response.getStatus() != HttpServletResponse.SC_FORBIDDEN) {
                        markPaid(request, response);
                    }
                    break;
                default:
                    error(response, HttpServletResponse.SC_NOT_FOUND, "Endpoint not found.");
            }
        } catch (SQLException exception) {
            serverError(response, exception);
        }
    }

    private void register(HttpServletRequest request, HttpServletResponse response)
            throws IOException, SQLException {
        String name = trim(request.getParameter("name"));
        String email = trim(request.getParameter("email")).toLowerCase(Locale.ROOT);
        String password = request.getParameter("password");
        String adminToken = request.getParameter("adminToken");
        if (name.isEmpty() || name.length() > 120 || !validEmail(email)
                || password == null || password.length() < 12 || password.length() > 256) {
            error(response, HttpServletResponse.SC_BAD_REQUEST,
                    "Enter a name, valid email, and password with at least 12 characters.");
            return;
        }

        byte[] salt = PasswordHasher.newSalt();
        byte[] hash;
        char[] passwordChars = password.toCharArray();
        try {
            hash = PasswordHasher.hash(passwordChars, salt);
        } catch (GeneralSecurityException exception) {
            throw new SQLException("Password hashing failed.", exception);
        } finally {
            Arrays.fill(passwordChars, '\0');
        }

        try (Connection connection = Database.connection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement lock = connection.prepareStatement(
                        "SELECT id FROM registration_lock WHERE id = 1 FOR UPDATE")) {
                    lock.executeQuery().close();
                }
                String role;
                try (Statement statement = connection.createStatement();
                     ResultSet result = statement.executeQuery("SELECT count(*) FROM employees")) {
                    result.next();
                    role = result.getLong(1) == 0 ? "admin" : "employee";
                }
                if ("admin".equals(role) && !validAdminToken(adminToken)) {
                    connection.rollback();
                    error(response, HttpServletResponse.SC_FORBIDDEN,
                            "A valid admin setup code is required to create the first account.");
                    return;
                }

                long id;
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO employees (full_name, email, password_salt, password_hash, role) "
                                + "VALUES (?, ?, ?, ?, ?) RETURNING id")) {
                    insert.setString(1, name);
                    insert.setString(2, email);
                    insert.setBytes(3, salt);
                    insert.setBytes(4, hash);
                    insert.setString(5, role);
                    try (ResultSet result = insert.executeQuery()) {
                        result.next();
                        id = result.getLong(1);
                    }
                }
                connection.commit();
                User user = new User(id, name, email, role);
                startSession(request, response, user);
                json(response, HttpServletResponse.SC_CREATED,
                        "{\"user\":" + userJson(user) + ",\"csrfToken\":"
                                + quote(csrf(request.getSession(false))) + "}");
            } catch (SQLException exception) {
                connection.rollback();
                if ("23505".equals(exception.getSQLState())) {
                    error(response, HttpServletResponse.SC_CONFLICT, "That email is already registered.");
                    return;
                }
                throw exception;
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }

    private void login(HttpServletRequest request, HttpServletResponse response)
            throws IOException, SQLException {
        String email = trim(request.getParameter("email")).toLowerCase(Locale.ROOT);
        String password = request.getParameter("password");
        if (!validEmail(email) || password == null || password.isEmpty()) {
            error(response, HttpServletResponse.SC_UNAUTHORIZED, "Email or password is incorrect.");
            return;
        }

        try (Connection connection = Database.connection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT id, full_name, email, password_salt, password_hash, role "
                             + "FROM employees WHERE email = ?")) {
            statement.setString(1, email);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    error(response, HttpServletResponse.SC_UNAUTHORIZED, "Email or password is incorrect.");
                    return;
                }
                boolean matches;
                char[] passwordChars = password.toCharArray();
                try {
                    matches = PasswordHasher.verify(passwordChars,
                            result.getBytes("password_salt"), result.getBytes("password_hash"));
                } catch (GeneralSecurityException exception) {
                    throw new SQLException("Password verification failed.", exception);
                } finally {
                    Arrays.fill(passwordChars, '\0');
                }
                if (!matches) {
                    error(response, HttpServletResponse.SC_UNAUTHORIZED, "Email or password is incorrect.");
                    return;
                }
                User user = new User(result.getLong("id"), result.getString("full_name"),
                        result.getString("email"), result.getString("role"));
                startSession(request, response, user);
                json(response, HttpServletResponse.SC_OK,
                        "{\"user\":" + userJson(user) + ",\"csrfToken\":"
                                + quote(csrf(request.getSession(false))) + "}");
            }
        }
    }

    private void logout(HttpServletRequest request, HttpServletResponse response) throws IOException {
        User user = requireUser(request);
        if (user == null) {
            error(response, HttpServletResponse.SC_UNAUTHORIZED, "You are already signed out.");
            return;
        }
        if (!validCsrf(request, user)) {
            error(response, HttpServletResponse.SC_FORBIDDEN, "Refresh the page and try again.");
            return;
        }
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        json(response, HttpServletResponse.SC_OK, "{\"ok\":true}");
    }

    private void sessionInfo(HttpServletRequest request, HttpServletResponse response) throws IOException {
        User user = requireUser(request);
        if (user == null) {
            json(response, HttpServletResponse.SC_OK, "{\"authenticated\":false}");
            return;
        }
        json(response, HttpServletResponse.SC_OK,
                "{\"authenticated\":true,\"user\":" + userJson(user) + ",\"csrfToken\":"
                        + quote(csrf(request.getSession(false))) + "}");
    }

    private void attendance(User user, HttpServletResponse response) throws SQLException, IOException {
        StringBuilder rows = new StringBuilder("[");
        boolean first = true;
        try (Connection connection = Database.connection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT id, clock_in, clock_out FROM attendance_sessions "
                             + "WHERE employee_id = ? AND (clock_in >= date_trunc('month', now()) "
                             + "OR clock_out IS NULL) "
                             + "ORDER BY clock_in DESC LIMIT 100")) {
            statement.setLong(1, user.id);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    if (!first) rows.append(',');
                    first = false;
                    rows.append("{\"id\":").append(result.getLong("id"))
                            .append(",\"clockIn\":").append(quote(result.getTimestamp("clock_in").toInstant().toString()))
                            .append(",\"clockOut\":").append(quote(result.getTimestamp("clock_out") == null
                                    ? null : result.getTimestamp("clock_out").toInstant().toString()))
                            .append('}');
                }
            }
        }
        rows.append(']');
        json(response, HttpServletResponse.SC_OK, "{\"sessions\":" + rows
                + ",\"clockedIn\":" + isClockedIn(user.id) + "}");
    }

    private void clockIn(User user, HttpServletResponse response) throws SQLException, IOException {
        try (Connection connection = Database.connection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO attendance_sessions (employee_id) VALUES (?) RETURNING clock_in")) {
            statement.setLong(1, user.id);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                json(response, HttpServletResponse.SC_CREATED,
                        "{\"clockIn\":" + quote(result.getTimestamp(1).toInstant().toString()) + "}");
            }
        } catch (SQLException exception) {
            if ("23505".equals(exception.getSQLState())) {
                error(response, HttpServletResponse.SC_CONFLICT, "You are already clocked in.");
                return;
            }
            throw exception;
        }
    }

    private void clockOut(User user, HttpServletResponse response) throws SQLException, IOException {
        try (Connection connection = Database.connection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE attendance_sessions SET clock_out = now() "
                             + "WHERE employee_id = ? AND clock_out IS NULL RETURNING clock_out")) {
            statement.setLong(1, user.id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    error(response, HttpServletResponse.SC_CONFLICT, "You are not currently clocked in.");
                    return;
                }
                json(response, HttpServletResponse.SC_OK,
                        "{\"clockOut\":" + quote(result.getTimestamp(1).toInstant().toString()) + "}");
            }
        }
    }

    private void payroll(User user, HttpServletRequest request, HttpServletResponse response)
            throws SQLException, IOException {
        YearMonth month;
        try {
            String value = request.getParameter("month");
            month = value == null ? YearMonth.now() : YearMonth.parse(value);
        } catch (RuntimeException exception) {
            error(response, HttpServletResponse.SC_BAD_REQUEST, "Month must use YYYY-MM format.");
            return;
        }
        LocalDate period = month.atDay(1);
        String query = "SELECT e.id, e.full_name, e.monthly_salary, p.status, p.paid_at "
                + "FROM employees e LEFT JOIN payroll_entries p "
                + "ON p.employee_id = e.id AND p.period_start = ? "
                + (user.admin() ? "ORDER BY e.full_name" : "WHERE e.id = ?");
        StringBuilder entries = new StringBuilder("[");
        boolean first = true;
        try (Connection connection = Database.connection();
             PreparedStatement statement = connection.prepareStatement(query)) {
            statement.setDate(1, Date.valueOf(period));
            if (!user.admin()) statement.setLong(2, user.id);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    if (!first) entries.append(',');
                    first = false;
                    entries.append("{\"employeeId\":").append(result.getLong("id"))
                            .append(",\"name\":").append(quote(result.getString("full_name")))
                            .append(",\"monthlySalary\":").append(decimal(result.getBigDecimal("monthly_salary")))
                            .append(",\"status\":").append(quote(result.getString("status") == null
                                    ? "unpaid" : result.getString("status")))
                            .append(",\"paidAt\":").append(quote(result.getTimestamp("paid_at") == null
                                    ? null : result.getTimestamp("paid_at").toInstant().toString()))
                            .append('}');
                }
            }
        }
        entries.append(']');
        json(response, HttpServletResponse.SC_OK,
                "{\"month\":" + quote(month.toString()) + ",\"entries\":" + entries + "}");
    }

    private void employees(HttpServletResponse response) throws SQLException, IOException {
        StringBuilder items = new StringBuilder("[");
        boolean first = true;
        try (Connection connection = Database.connection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(
                     "SELECT id, full_name, email, role, monthly_salary, "
                             + "EXISTS (SELECT 1 FROM attendance_sessions a "
                             + "WHERE a.employee_id = employees.id AND a.clock_out IS NULL) AS clocked_in "
                             + "FROM employees ORDER BY full_name")) {
            while (result.next()) {
                if (!first) items.append(',');
                first = false;
                items.append("{\"id\":").append(result.getLong("id"))
                        .append(",\"name\":").append(quote(result.getString("full_name")))
                        .append(",\"email\":").append(quote(result.getString("email")))
                        .append(",\"role\":").append(quote(result.getString("role")))
                        .append(",\"monthlySalary\":").append(decimal(result.getBigDecimal("monthly_salary")))
                        .append(",\"clockedIn\":").append(result.getBoolean("clocked_in")).append('}');
            }
        }
        items.append(']');
        json(response, HttpServletResponse.SC_OK, "{\"employees\":" + items + "}");
    }

    private void setSalary(HttpServletRequest request, HttpServletResponse response)
            throws SQLException, IOException {
        long employeeId;
        BigDecimal amount;
        try {
            employeeId = Long.parseLong(request.getParameter("employeeId"));
            amount = new BigDecimal(request.getParameter("monthlySalary"));
        } catch (RuntimeException exception) {
            error(response, HttpServletResponse.SC_BAD_REQUEST, "Enter a valid employee and salary.");
            return;
        }
        if (employeeId < 1 || amount.signum() < 0 || amount.scale() > 2
                || amount.compareTo(new BigDecimal("9999999999.99")) > 0) {
            error(response, HttpServletResponse.SC_BAD_REQUEST, "Salary must be a non-negative amount with up to 2 decimals.");
            return;
        }
        try (Connection connection = Database.connection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE employees SET monthly_salary = ? WHERE id = ? AND role = 'employee'")) {
            statement.setBigDecimal(1, amount);
            statement.setLong(2, employeeId);
            if (statement.executeUpdate() == 0) {
                error(response, HttpServletResponse.SC_NOT_FOUND, "Employee not found.");
                return;
            }
        }
        json(response, HttpServletResponse.SC_OK, "{\"ok\":true}");
    }

    private void markPaid(HttpServletRequest request, HttpServletResponse response)
            throws SQLException, IOException {
        long employeeId;
        YearMonth month;
        try {
            employeeId = Long.parseLong(request.getParameter("employeeId"));
            month = YearMonth.parse(request.getParameter("month"));
        } catch (RuntimeException exception) {
            error(response, HttpServletResponse.SC_BAD_REQUEST, "Enter a valid employee and month (YYYY-MM).");
            return;
        }
        String query = "INSERT INTO payroll_entries (employee_id, period_start, amount, status) "
                + "SELECT id, ?, monthly_salary, 'paid' FROM employees "
                + "WHERE id = ? AND role = 'employee' AND monthly_salary IS NOT NULL "
                + "ON CONFLICT (employee_id, period_start) DO UPDATE "
                + "SET amount = EXCLUDED.amount, status = 'paid', paid_at = now()";
        try (Connection connection = Database.connection();
             PreparedStatement statement = connection.prepareStatement(query)) {
            statement.setDate(1, Date.valueOf(month.atDay(1)));
            statement.setLong(2, employeeId);
            if (statement.executeUpdate() == 0) {
                error(response, HttpServletResponse.SC_CONFLICT,
                        "Set the employee's monthly salary before marking payroll paid.");
                return;
            }
        }
        json(response, HttpServletResponse.SC_OK, "{\"ok\":true}");
    }

    private boolean isClockedIn(long employeeId) throws SQLException {
        try (Connection connection = Database.connection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT EXISTS (SELECT 1 FROM attendance_sessions "
                             + "WHERE employee_id = ? AND clock_out IS NULL)")) {
            statement.setLong(1, employeeId);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getBoolean(1);
            }
        }
    }

    private void startSession(HttpServletRequest request, HttpServletResponse response, User user) {
        HttpSession existing = request.getSession(false);
        if (existing != null) existing.invalidate();
        HttpSession session = request.getSession(true);
        session.setMaxInactiveInterval(SESSION_TIMEOUT_SECONDS);
        session.setAttribute("userId", user.id);
        session.setAttribute("name", user.name);
        session.setAttribute("email", user.email);
        session.setAttribute("role", user.role);
        session.setAttribute("csrfToken", PasswordHasher.csrfToken());
    }

    private User requireUser(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute("userId") instanceof Long)) return null;
        return new User((Long) session.getAttribute("userId"),
                (String) session.getAttribute("name"),
                (String) session.getAttribute("email"),
                (String) session.getAttribute("role"));
    }

    private boolean validCsrf(HttpServletRequest request, User user) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute("userId") instanceof Long)
                || ((Long) session.getAttribute("userId")) != user.id) return false;
        String expected = (String) session.getAttribute("csrfToken");
        String supplied = request.getHeader("X-CSRF-Token");
        return expected != null && supplied != null
                && java.security.MessageDigest.isEqual(
                        expected.getBytes(StandardCharsets.UTF_8),
                        supplied.getBytes(StandardCharsets.UTF_8));
    }

    private void requireAdmin(User user, HttpServletResponse response) throws IOException {
        if (!user.admin()) error(response, HttpServletResponse.SC_FORBIDDEN, "Admin access is required.");
    }

    private static String path(HttpServletRequest request) {
        String path = request.getPathInfo();
        return path == null ? "/" : path;
    }

    private static boolean validEmail(String email) {
        return email.length() <= 254 && email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    }

    private static boolean validAdminToken(String supplied) {
        String expected = System.getenv("ADMIN_BOOTSTRAP_TOKEN");
        return expected != null && !expected.isBlank() && supplied != null
                && java.security.MessageDigest.isEqual(
                        expected.getBytes(StandardCharsets.UTF_8),
                        supplied.getBytes(StandardCharsets.UTF_8));
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String decimal(BigDecimal value) {
        return value == null ? "null" : value.toPlainString();
    }

    private static String csrf(HttpSession session) {
        return session == null ? "" : (String) session.getAttribute("csrfToken");
    }

    private static String userJson(User user) {
        return "{\"id\":" + user.id + ",\"name\":" + quote(user.name)
                + ",\"email\":" + quote(user.email) + ",\"role\":" + quote(user.role) + "}";
    }

    private static String quote(String value) {
        if (value == null) return "null";
        StringBuilder result = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            switch (character) {
                case '"': result.append("\\\""); break;
                case '\\': result.append("\\\\"); break;
                case '\b': result.append("\\b"); break;
                case '\f': result.append("\\f"); break;
                case '\n': result.append("\\n"); break;
                case '\r': result.append("\\r"); break;
                case '\t': result.append("\\t"); break;
                default:
                    if (character < 0x20) {
                        result.append(String.format("\\u%04x", (int) character));
                    } else {
                        result.append(character);
                    }
            }
        }
        return result.append('"').toString();
    }

    private static void json(HttpServletResponse response, int status, String body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write(body);
    }

    private static void error(HttpServletResponse response, int status, String message) throws IOException {
        json(response, status, "{\"error\":" + quote(message) + "}");
    }

    private static void serverError(HttpServletResponse response, SQLException exception) throws IOException {
        exception.printStackTrace();
        error(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                "The request could not be completed. Check the server configuration.");
    }

    private static final class User {
        final long id;
        final String name;
        final String email;
        final String role;

        User(long id, String name, String email, String role) {
            this.id = id;
            this.name = name;
            this.email = email;
            this.role = role;
        }

        boolean admin() {
            return "admin".equals(role);
        }
    }
}
