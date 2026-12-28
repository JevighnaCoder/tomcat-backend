const onboardingShell = document.querySelector("#onboarding-shell");
const loginShell = document.querySelector("#login-shell");
const dashboard = document.querySelector("#dashboard");
const form = document.querySelector("#onboarding-form");
const steps = [...document.querySelectorAll(".step")];
const progressBars = [...document.querySelectorAll(".progress span")];
const stepNumber = document.querySelector("#step-number");
const backLink = document.querySelector("#back-link");
const nameInput = document.querySelector("#name");
const emailInput = document.querySelector("#email");
const passwordInput = document.querySelector("#password");
const nameError = document.querySelector("#name-error");
const emailError = document.querySelector("#email-error");
const passwordError = document.querySelector("#password-error");
const roleError = document.querySelector("#role-error");
const goalError = document.querySelector("#goal-error");
const loginMessage = document.querySelector("#login-message");
const onboardingMessage = document.querySelector("#onboarding-message");
const dashboardMessage = document.querySelector("#dashboard-message");
let currentStep = 1;
let currentUser = null;
let csrfToken = "";
let attendanceState = { sessions: [], clockedIn: false };
let payrollState = { entries: [] };
let employeeState = { employees: [] };

function showStep(step) {
  currentStep = step;
  steps.forEach((section) => {
    section.classList.toggle("active", Number(section.dataset.step) === step);
  });
  if (step <= 3) {
    stepNumber.textContent = String(step);
    progressBars.forEach((bar, index) => {
      bar.classList.toggle("progress-active", index < step);
    });
  } else {
    stepNumber.textContent = "3";
    document.querySelector("#show-login").hidden = true;
  }
  backLink.hidden = step === 1 || step === 4;
}

function showLogin() {
  onboardingShell.hidden = true;
  dashboard.hidden = true;
  loginShell.hidden = false;
  document.querySelector("#login-email").value = emailInput.value.trim();
  loginMessage.textContent = "";
  document.querySelector("#login-email").focus();
}

function showSignup() {
  loginShell.hidden = true;
  onboardingShell.hidden = false;
  document.querySelector("#show-login").hidden = false;
}

async function api(path, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (options.body instanceof URLSearchParams) {
    headers["Content-Type"] = "application/x-www-form-urlencoded;charset=UTF-8";
  }
  if (options.method === "POST"
      && path !== "/auth/login"
      && path !== "/auth/register"
      && csrfToken) {
    headers["X-CSRF-Token"] = csrfToken;
  }
  const response = await fetch(`./api${path}`, {
    credentials: "same-origin",
    ...options,
    headers,
  });
  const body = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(body.error || "The request could not be completed.");
  return body;
}

function validateProfile() {
  const nameValid = nameInput.value.trim().length > 0;
  const emailValid = /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(emailInput.value.trim());
  const passwordValid = passwordInput.value.length >= 12;

  nameInput.classList.toggle("invalid", !nameValid);
  emailInput.classList.toggle("invalid", !emailValid);
  passwordInput.classList.toggle("invalid", !passwordValid);
  nameError.classList.toggle("visible", !nameValid);
  emailError.classList.toggle("visible", !emailValid);
  passwordError.classList.toggle("visible", !passwordValid);
  return nameValid && emailValid && passwordValid;
}

function validateSelection(name, errorElement) {
  const selected = form.querySelector(`input[name="${name}"]:checked`);
  errorElement.classList.toggle("visible", !selected);
  return Boolean(selected);
}

function setMessage(element, message, isError = true) {
  element.textContent = message;
  element.classList.toggle("success-message", !isError && Boolean(message));
  element.classList.toggle("error-message", isError && Boolean(message));
}

function showDashboard(user, token) {
  currentUser = user;
  csrfToken = token || "";
  onboardingShell.hidden = true;
  loginShell.hidden = true;
  dashboard.hidden = false;
  document.querySelector("#sidebar-name").textContent = user.name;
  document.querySelector("#sidebar-role").textContent = user.role === "admin" ? "Administrator" : "Employee";
  document.querySelector("#user-avatar").textContent = user.name.trim().charAt(0).toUpperCase();
  document.querySelector("#welcome-user").textContent = user.name.split(/\s+/)[0];
  document.querySelectorAll(".admin-only").forEach((element) => {
    element.hidden = user.role !== "admin";
  });
  document.querySelector("#header-date").textContent =
    new Date().toLocaleDateString(undefined, { weekday: "long", month: "long", day: "numeric" });
  document.querySelector("#payroll-month").value = currentMonth();
  document.querySelectorAll(".current-month").forEach((element) => {
    element.textContent = new Date().toLocaleDateString(undefined, { month: "long", year: "numeric" });
  });
  setMessage(dashboardMessage, "");
  loadDashboard().catch((error) => setMessage(dashboardMessage, error.message));
}

function currentMonth() {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}`;
}

function money(amount) {
  if (amount === null || amount === undefined) return "Not set";
  return new Intl.NumberFormat(undefined, { style: "currency", currency: "USD" }).format(Number(amount));
}

function formatTime(value) {
  if (!value) return "—";
  return new Date(value).toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" });
}

function formatDate(value) {
  return new Date(value).toLocaleDateString(undefined, { month: "short", day: "numeric", year: "numeric" });
}

function duration(start, end) {
  if (!end) return "In progress";
  const minutes = Math.max(0, Math.floor((new Date(end) - new Date(start)) / 60000));
  return `${Math.floor(minutes / 60)}h ${minutes % 60}m`;
}

function addCell(row, value, className = "") {
  const cell = document.createElement("td");
  cell.textContent = value;
  if (className) cell.className = className;
  row.append(cell);
  return cell;
}

function renderAttendance() {
  const rows = document.querySelector("#attendance-rows");
  rows.replaceChildren();
  document.querySelector("#attendance-empty").hidden = attendanceState.sessions.length > 0;
  attendanceState.sessions.forEach((session) => {
    const row = document.createElement("tr");
    addCell(row, formatDate(session.clockIn));
    addCell(row, formatTime(session.clockIn));
    addCell(row, formatTime(session.clockOut));
    addCell(row, duration(session.clockIn, session.clockOut));
    rows.append(row);
  });

  const active = attendanceState.sessions.find((session) => !session.clockOut);
  const button = document.querySelector("#clock-button");
  button.textContent = attendanceState.clockedIn ? "Clock out" : "Clock in";
  document.querySelector("#today-status").textContent = attendanceState.clockedIn ? "Clocked in" : "Not clocked in";
  document.querySelector("#today-clock").textContent = active
    ? `Session started at ${formatTime(active.clockIn)}`
    : "Start a session when you’re ready";
  const pill = document.querySelector("#attendance-pill");
  pill.textContent = attendanceState.clockedIn ? "ON THE CLOCK" : "OFF THE CLOCK";
  pill.classList.toggle("status-on", attendanceState.clockedIn);
}

function renderPayroll() {
  const rows = document.querySelector("#payroll-rows");
  rows.replaceChildren();
  const entries = payrollState.entries || [];
  document.querySelector("#payroll-empty").hidden = entries.length > 0;
  entries.forEach((entry) => {
    const row = document.createElement("tr");
    addCell(row, entry.name);
    addCell(row, money(entry.monthlySalary));
    const status = addCell(row, entry.status === "paid" ? "Paid" : "Unpaid");
    status.className = `payroll-status ${entry.status === "paid" ? "paid" : "unpaid"}`;
    if (currentUser.role === "admin") {
      const action = document.createElement("td");
      if (entry.status !== "paid" && entry.monthlySalary !== null) {
        const button = document.createElement("button");
        button.type = "button";
        button.className = "table-button mark-paid";
        button.dataset.employeeId = entry.employeeId;
        button.textContent = "Mark paid";
        action.append(button);
      } else {
        action.textContent = entry.monthlySalary === null ? "Set salary first" : "Complete";
      }
      row.append(action);
    }
    rows.append(row);
  });

  const ownEntry = entries.find((entry) => entry.employeeId === currentUser.id);
  document.querySelector("#monthly-pay").textContent = ownEntry ? money(ownEntry.monthlySalary) : "—";
  document.querySelector("#pay-status").textContent = ownEntry
    ? `This month: ${ownEntry.status}`
    : "Payroll status for this month";
}

function renderEmployees() {
  const rows = document.querySelector("#employee-rows");
  rows.replaceChildren();
  const employees = employeeState.employees.filter((employee) => employee.role === "employee");
  document.querySelector("#employees-empty").hidden = employees.length > 0;
  document.querySelector("#team-count").textContent = String(employees.length);
  employees.forEach((employee) => {
    const row = document.createElement("tr");
    const nameCell = document.createElement("td");
    const name = document.createElement("strong");
    name.textContent = employee.name;
    const email = document.createElement("small");
    email.className = "table-subtext";
    email.textContent = employee.email;
    nameCell.append(name, email);
    row.append(nameCell);
    const status = addCell(row, employee.clockedIn ? "Clocked in" : "Off the clock");
    status.className = employee.clockedIn ? "employee-status status-on-text" : "employee-status";
    const salaryCell = document.createElement("td");
    const input = document.createElement("input");
    input.type = "number";
    input.min = "0";
    input.step = "0.01";
    input.placeholder = "Monthly amount";
    input.value = employee.monthlySalary ?? "";
    input.className = "salary-input";
    input.dataset.employeeId = employee.id;
    input.setAttribute("aria-label", `Monthly salary for ${employee.name}`);
    salaryCell.append(input);
    row.append(salaryCell);
    const action = document.createElement("td");
    const save = document.createElement("button");
    save.type = "button";
    save.className = "table-button save-salary";
    save.dataset.employeeId = employee.id;
    save.textContent = "Save";
    action.append(save);
    row.append(action);
    rows.append(row);
  });
}

async function loadAttendance() {
  attendanceState = await api("/attendance");
  renderAttendance();
}

async function loadPayroll() {
  payrollState = await api(`/payroll?month=${encodeURIComponent(document.querySelector("#payroll-month").value)}`);
  renderPayroll();
}

async function loadEmployees() {
  if (currentUser.role !== "admin") return;
  employeeState = await api("/employees");
  renderEmployees();
}

async function loadDashboard() {
  const results = await Promise.all([loadAttendance(), loadPayroll()]);
  if (currentUser.role === "admin") await loadEmployees();
  return results;
}

function activateView(viewName) {
  document.querySelectorAll(".dashboard-view").forEach((section) => {
    section.classList.toggle("active", section.dataset.panel === viewName);
  });
  document.querySelectorAll(".nav-item").forEach((button) => {
    button.classList.toggle("active", button.dataset.view === viewName);
  });
  const titles = { overview: "Overview", attendance: "Attendance", payroll: "Payroll", employees: "Employees" };
  document.querySelector("#dashboard-title").textContent = titles[viewName] || "Overview";
  if (viewName === "attendance") loadAttendance().catch((error) => setMessage(dashboardMessage, error.message));
  if (viewName === "payroll") loadPayroll().catch((error) => setMessage(dashboardMessage, error.message));
  if (viewName === "employees") loadEmployees().catch((error) => setMessage(dashboardMessage, error.message));
}

document.querySelectorAll("[data-next]").forEach((button) => {
  button.addEventListener("click", () => {
    if (currentStep === 1 && !validateProfile()) return;
    if (currentStep === 2 && !validateSelection("role", roleError)) return;
    setMessage(onboardingMessage, "");
    showStep(currentStep + 1);
  });
});

backLink.addEventListener("click", (event) => {
  event.preventDefault();
  if (currentStep > 1) showStep(currentStep - 1);
});

document.querySelector("#show-login").addEventListener("click", (event) => {
  event.preventDefault();
  showLogin();
});

document.querySelector("#show-signup").addEventListener("click", showSignup);

form.addEventListener("submit", async (event) => {
  event.preventDefault();
  if (!validateSelection("goal", goalError)) return;
  const button = document.querySelector("#create-button");
  button.disabled = true;
  setMessage(onboardingMessage, "Creating your account…", false);
  try {
    const result = await api("/auth/register", {
      method: "POST",
      body: new URLSearchParams({
        name: nameInput.value.trim(),
        email: emailInput.value.trim(),
        password: passwordInput.value,
        adminToken: document.querySelector("#admin-token").value,
      }),
    });
    currentUser = result.user;
    csrfToken = result.csrfToken;
    document.querySelector("#welcome-name").textContent = currentUser.name.split(/\s+/)[0];
    setMessage(onboardingMessage, "");
    document.querySelector("#show-login").hidden = true;
    showStep(4);
    const roleNote = currentUser.role === "admin" ? " You’re the workspace administrator." : "";
    document.querySelector(".success-step .step-heading > p:last-child").textContent =
      `Your Orbit workspace is ready for lift-off.${roleNote}`;
  } catch (error) {
    setMessage(onboardingMessage, error.message);
  } finally {
    button.disabled = false;
  }
});

document.querySelector("#login-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  const button = event.currentTarget.querySelector("button[type=submit]");
  button.disabled = true;
  setMessage(loginMessage, "Signing in…", false);
  try {
    const result = await api("/auth/login", {
      method: "POST",
      body: new URLSearchParams({
        email: document.querySelector("#login-email").value.trim(),
        password: document.querySelector("#login-password").value,
      }),
    });
    showDashboard(result.user, result.csrfToken);
  } catch (error) {
    setMessage(loginMessage, error.message);
  } finally {
    button.disabled = false;
  }
});

document.querySelector("#finish-button").addEventListener("click", () => {
  if (currentUser) showDashboard(currentUser, csrfToken);
});

document.querySelectorAll(".dashboard-nav [data-view]").forEach((button) => {
  button.addEventListener("click", () => activateView(button.dataset.view));
});

document.querySelector("#payroll-month").addEventListener("change", () => {
  loadPayroll().catch((error) => setMessage(dashboardMessage, error.message));
});

document.querySelectorAll("[data-refresh]").forEach((button) => {
  button.addEventListener("click", async () => {
    try {
      if (button.dataset.refresh === "attendance") await loadAttendance();
      if (button.dataset.refresh === "employees") await loadEmployees();
      setMessage(dashboardMessage, "Updated.", false);
    } catch (error) {
      setMessage(dashboardMessage, error.message);
    }
  });
});

document.querySelector("#clock-button").addEventListener("click", async (event) => {
  const button = event.currentTarget;
  button.disabled = true;
  try {
    await api(attendanceState.clockedIn ? "/attendance/clock-out" : "/attendance/clock-in", {
      method: "POST",
      body: new URLSearchParams(),
    });
    await loadAttendance();
    if (currentUser.role === "admin") await loadEmployees();
    setMessage(dashboardMessage, attendanceState.clockedIn ? "You’re clocked in." : "You’re clocked out.", false);
  } catch (error) {
    setMessage(dashboardMessage, error.message);
  } finally {
    button.disabled = false;
  }
});

document.querySelector("#payroll-rows").addEventListener("click", async (event) => {
  const button = event.target.closest(".mark-paid");
  if (!button) return;
  button.disabled = true;
  try {
    await api("/payroll/paid", {
      method: "POST",
      body: new URLSearchParams({
        employeeId: button.dataset.employeeId,
        month: document.querySelector("#payroll-month").value,
      }),
    });
    await loadPayroll();
    setMessage(dashboardMessage, "Payroll marked as paid.", false);
  } catch (error) {
    setMessage(dashboardMessage, error.message);
    button.disabled = false;
  }
});

document.querySelector("#employee-rows").addEventListener("click", async (event) => {
  const button = event.target.closest(".save-salary");
  if (!button) return;
  const input = document.querySelector(`.salary-input[data-employee-id="${button.dataset.employeeId}"]`);
  button.disabled = true;
  try {
    await api("/employees/salary", {
      method: "POST",
      body: new URLSearchParams({
        employeeId: button.dataset.employeeId,
        monthlySalary: input.value,
      }),
    });
    await Promise.all([loadEmployees(), loadPayroll()]);
    setMessage(dashboardMessage, "Monthly salary saved.", false);
  } catch (error) {
    setMessage(dashboardMessage, error.message);
    button.disabled = false;
  }
});

document.querySelector("#signout-button").addEventListener("click", async (event) => {
  const button = event.currentTarget;
  button.disabled = true;
  try {
    await api("/auth/logout", { method: "POST", body: new URLSearchParams() });
    currentUser = null;
    csrfToken = "";
    dashboard.hidden = true;
    showSignup();
    showStep(1);
    passwordInput.value = "";
  } catch (error) {
    setMessage(dashboardMessage, error.message);
  } finally {
    button.disabled = false;
  }
});

[nameInput, emailInput, passwordInput].forEach((input) => {
  input.addEventListener("input", () => {
    input.classList.remove("invalid");
    const errors = new Map([
      [nameInput, nameError],
      [emailInput, emailError],
      [passwordInput, passwordError],
    ]);
    errors.get(input).classList.remove("visible");
  });
});

form.querySelectorAll('input[name="role"]').forEach((input) => {
  input.addEventListener("change", () => roleError.classList.remove("visible"));
});

form.querySelectorAll('input[name="goal"]').forEach((input) => {
  input.addEventListener("change", () => goalError.classList.remove("visible"));
});

document.querySelectorAll(".admin-only").forEach((element) => {
  if (element.tagName === "TH") element.hidden = true;
});

api("/session")
  .then((result) => {
    if (result.authenticated) showDashboard(result.user, result.csrfToken);
  })
  .catch((error) => setMessage(onboardingMessage, error.message));
