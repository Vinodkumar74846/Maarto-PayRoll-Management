import { writeFile } from "node:fs/promises";

const value = process.env.BACKEND_URL?.trim();
const backend = URL.canParse(value) ? new URL(value) : null;
if (!backend || backend.protocol !== "https:" || backend.href !== backend.origin + "/") {
  throw new Error("Set BACKEND_URL to the public HTTPS origin of the Java service, without /api or credentials.");
}

await writeFile(
  new URL("./dist/_redirects", import.meta.url),
  `/api/health  ${backend.origin}/actuator/health  200!
/api/*  ${backend.origin}/api/:splat  200!
/*  /index.html  200
`,
);
