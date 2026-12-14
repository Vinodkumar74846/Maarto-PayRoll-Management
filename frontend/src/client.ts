import axios from "axios";
export type Session = { role: "ADMIN" | "EMPLOYEE"; access: string; refresh: string };
export const api = axios.create({ baseURL: "/api/v1" });
function checkSiteAccess(data: unknown) {
  if (typeof data === "string" && data.includes("app.netlify.com") && data.includes("edge-access")) {
    throw Error("Netlify requires site access. Open the published site in a new browser tab and complete Netlify sign-in before signing in to Maarto.");
  }
}
export async function checkLoginService() {
  try {
    const { data } = await axios.get("/api/health", { timeout: 30000, params: { t: Date.now() } });
    return data?.status === "UP";
  } catch {
    return false;
  }
}
let session: Session | null = null;
let rotating: Promise<void> | undefined;
export function setSession(s: Session | null) {
  session = s;
}
api.interceptors.request.use((c) => {
  if (session && !c.url?.startsWith("/auth")) c.headers.Authorization = "Bearer " + session.access;
  return c;
});
api.interceptors.response.use(
  (r) => {
    if (["/auth/login", "/auth/refresh"].includes(r.config.url ?? "")) {
      const s = r.data;
      checkSiteAccess(s);
      if (!["ADMIN", "EMPLOYEE"].includes(s?.role) ||
          typeof s.access !== "string" || !s.access ||
          typeof s.refresh !== "string" || !s.refresh) {
        throw Error("The sign-in service returned an unexpected response. Check the site's API routing.");
      }
    }
    return r;
  },
  async (error) => {
    const c = error.config;
    if (c?.url === "/auth/login") checkSiteAccess(error.response?.data);
    if (session && error.response?.status === 401 && !c.retry && !c.url.startsWith("/auth")) {
      c.retry = true;
      const previous = session;
      rotating ??= api
        .post("/auth/refresh", { token: session.refresh })
        .then((r) => {
          if (session === previous) session = r.data;
        })
        .catch((e) => {
          if (session === previous) location.replace("/");
          throw e;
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
    if (c?.url === "/auth/login") {
      if (status === 404 || status === 405)
        throw Error(`Sign-in is unavailable on this site (HTTP ${status}). Check the Netlify API route.`);
      if (status === 403 && String(data).includes("Invalid CORS"))
        throw Error("This site address is blocked. Open the published payroll site or ask your administrator to check APP_ORIGIN.");
      if (status === 429) throw Error("Too many sign-in attempts. Please wait before trying again.");
      if (status >= 500) {
        if (status === 504) throw error;
        throw Error(`Sign-in service unavailable (HTTP ${status}). Try again in a minute.`);
      }
      if (status === 401 && typeof data === "string" && /<html\b/i.test(data))
        throw Error("The hosting service requires access (HTTP 401). Open the published site and check your site access.");
      if (status === 401) throw Error("Email or password was not accepted.");
      if (!status) {
        if (!navigator.onLine) throw Error("You are offline. Reconnect before signing in.");
        if (error.code === "ECONNABORTED" || error.code === "ETIMEDOUT")
          throw Error("Sign-in timed out. Please try again in a minute.");
        throw Error("No response from the sign-in service. Check your connection and site address.");
      }
    }
    throw Error(data?.message || (status ? `Request failed (HTTP ${status}).` : "Unable to reach Maarto. Please retry."));
  },
);
export async function logout() {
  try {
    await rotating;
    if (session) await api.post("/auth/logout", { token: session.refresh });
  } finally {
    session = null;
    location.replace("/");
  }
}
export async function download(url: string, name: string, params = {}) {
  const res = await api.get(url, { params, responseType: "blob" });
  const link = document.createElement("a");
  link.href = URL.createObjectURL(res.data);
  link.download = name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 5000);
}
