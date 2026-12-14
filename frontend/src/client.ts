import axios from "axios";
export type Session = { role: "ADMIN" | "EMPLOYEE"; access: string; refresh: string };
export const api = axios.create({ baseURL: "/api/v1" });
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
  (r) => r,
  async (error) => {
    const c = error.config;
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
    throw Error(error.response?.data?.message || "Unable to reach Maarto. Please retry.");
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
