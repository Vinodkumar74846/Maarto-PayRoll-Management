import axios from "axios";
export type Session = { role: "ADMIN" | "EMPLOYEE"; access: string };
export const api = axios.create({ baseURL: "/api/v1" });
let session: Session | null = null;
let rotating: Promise<void> | undefined;
const marker = "maarto.signin";
const activityKey = "maarto.lastActivity";
export const idleLimit = 180_000;
let lastActivity = Date.now();
export function idleRemaining() {
  let time = lastActivity;
  try { time = Number(localStorage.getItem(activityKey) || current || time); } catch {}
  const elapsed = Date.now() - time;
  return Number.isFinite(elapsed) && elapsed >= 0 ? Math.max(0, idleLimit - elapsed) : 0;
}
export function recordActivity() {
  lastActivity = Date.now();
  try { localStorage.setItem(activityKey, String(lastActivity)); } catch {}
}
const options = { headers: { "X-Maarto": "1" }, timeout: 90000 };
async function exclusive<T>(work: () => Promise<T>, signal?: AbortSignal): Promise<T> {
  if (!navigator.locks) return work();
  const queue = new AbortController();
  const cancel = () => queue.abort();
  const timer = window.setTimeout(cancel, 8000);
  signal?.addEventListener("abort", cancel);
  try {
    return await navigator.locks.request(marker, { signal: queue.signal }, () => {
      window.clearTimeout(timer);
      return work();
    });
  } catch (error) {
    if (queue.signal.aborted) throw Error("Another Maarto tab is busy. Close it and try again.");
    throw error;
  } finally {
    window.clearTimeout(timer);
    signal?.removeEventListener("abort", cancel);
  }
}
function remembered() {
  try { return localStorage.getItem(marker); } catch { return null; }
}
let current = remembered();
function remember(value: string | null) {
  current = value;
  try {
    if (value) {
      recordActivity();
      localStorage.setItem(marker, value);
    } else {
      localStorage.removeItem(marker);
      localStorage.removeItem(activityKey);
    }
  } catch { current = null; }
}
window.addEventListener("storage", (event) => {
  if ((event.key === marker || event.key === null) && remembered() !== current) location.reload();
});
export const shouldRestore = !!current && !new URLSearchParams(location.hash.slice(1)).has("reset");
export function signIn(email: string, password: string) {
  return exclusive(async () => {
    const { data } = await api.post<Session>("/auth/browser/login", { email, password }, options);
    remember(String(Date.now()));
    return session = data;
  });
}
export function restore(signal?: AbortSignal) {
  return exclusive(async () => {
    if (remembered() !== current) throw Error("Sign-in changed in another tab.");
    if (!idleRemaining()) {
      remember(null);
      return session = null;
    }
    try {
      const { data } = await api.post<Session>("/auth/browser/refresh", null, { ...options, signal });
      if (signal?.aborted || !idleRemaining()) return null;
      return session = data;
    } catch (e) {
      if (!axios.isAxiosError(e) || e.response?.status !== 401) throw e;
      remember(null);
      return session = null;
    }
  }, signal);
}
api.interceptors.request.use((c) => {
  const changingPassword = c.url === "/auth/browser/change-password";
  if (session && (!c.url?.startsWith("/auth") || changingPassword))
    c.headers.Authorization = "Bearer " + session.access;
  return c;
});
api.interceptors.response.use(
  (r) => {
    if (["/auth/browser/login", "/auth/browser/refresh", "/auth/browser/change-password"].includes(r.config.url ?? "")) {
      const s = r.data;
      if (!["ADMIN", "EMPLOYEE"].includes(s?.role) ||
          typeof s.access !== "string" || !s.access) {
        throw Error("The sign-in service returned an unexpected response. Check the site's API routing.");
      }
    }
    return r;
  },
  async (error) => {
    const c = error.config;
    if (session && error.response?.status === 401 && !c.retry && !c.url.startsWith("/auth")) {
      if (current !== remembered()) throw Error("Sign-in changed in another tab.");
      c.retry = true;
      if (c.headers.Authorization !== "Bearer " + session.access) return api(c);
      rotating ??= restore()
        .then((next) => {
          if (!next) {
            location.reload();
            throw Error("Please sign in.");
          }
        })
        .finally(() => (rotating = undefined));
      await rotating;
      return api(c);
    }
    if (error.response?.data instanceof Blob)
      try {
        error.response.data = JSON.parse(await error.response.data.text());
      } catch {}
    const { status, data } = error.response ?? {};
    if (c?.url === "/auth/browser/refresh" && status === 401) throw error;
    if (c?.url === "/auth/browser/login") {
      if (status === 404 || status === 405)
        throw Error(`Sign-in is unavailable on this site (HTTP ${status}). Check the application deployment.`);
      if (status === 403 && String(data).includes("Invalid CORS"))
        throw Error("This site address is blocked. Open the published payroll site or ask your administrator to check APP_ORIGIN.");
      if (status === 429) throw Error(data?.message || "Too many sign-in attempts. Please wait before trying again.");
      if (status >= 500) {
        if (status === 504) throw error;
        throw Error(`Sign-in service temporarily unavailable (HTTP ${status}).`);
      }
      if (status === 401 && typeof data === "string" && /<html\b/i.test(data))
        throw Error("The hosting service requires access (HTTP 401). Open the published site and check your site access.");
      if (status === 401) throw Error("Invalid credentials");
      if (!status) {
        if (!navigator.onLine) throw Error("You are offline. Reconnect before signing in.");
        if (error.code === "ECONNABORTED" || error.code === "ETIMEDOUT")
          throw Error("Sign-in service is temporarily unavailable.");
        throw Error("Cannot connect to the sign-in service.");
      }
    }
    throw Error(data?.message || (status ? `Request failed (HTTP ${status}).` : "Cannot connect to Maarto."));
  },
);
export async function logout() {
  try {
    const installation = localStorage.getItem("maarto-fcm");
    if (installation && session?.role === "EMPLOYEE") {
      localStorage.removeItem("maarto-fcm");
      await api.delete("/employee/device/" + encodeURIComponent(installation), {timeout: 4000}).catch(() => {});
    }
    await exclusive(async () => {
      if (current !== remembered()) return;
      remember(null);
      session = null;
      await api.post("/auth/browser/logout", null, { ...options, timeout: 10000 });
    });
  } finally {
    session = null;
    location.replace("/");
  }
}
export async function changePassword(currentPassword: string, newPassword: string, phone: string, pin: string) {
  const { data } = await api.post<Session>(
    "/auth/browser/change-password",
    { currentPassword, newPassword, phone, pin },
    options,
  );
  remember(String(Date.now()));
  return (session = data);
}
export async function download(url: string, name: string, params = {}) {
  const res = await api.get(url, { params, responseType: "blob" });
  const link = document.createElement("a");
  link.href = URL.createObjectURL(res.data);
  link.download = name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 5000);
}
