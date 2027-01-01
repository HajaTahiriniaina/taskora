// Serveur factice de l'application mobile, pour la CI (jobs mobile-browser et mobile-e2e) : session, lecture des
// tableaux et fichiers, selon docs/specs/application-mobile.md (lots 2 et 3). Aucune écriture de tableau.
// Les en-têtes CORS reproduisent ceux de la gateway (MobileCorsFilter, G-ADR-17) pour https://localhost : un
// écart ferait passer en CI une application que la gateway refuserait.
// Identifiants synthétiques lus dans l'environnement. Journal sur la sortie standard : ni mot de passe ni jeton.
// TLS_CERT et TLS_KEY (fichiers PEM) : HTTPS, pour la version release.
// JETON_S : durée du jeton d'accès en secondes (3600 par défaut).
import { createHash, randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import { createServer } from "node:http";
import { createServer as createSecureServer } from "node:https";

import {
  attachmentContent,
  boards,
  publicFiles,
  snapshots,
} from "./donnees-factices.mjs";

const {
  TASKORA_EMAIL: email,
  TASKORA_NAME: name,
  TASKORA_PASSWORD: password,
} = process.env;
if (!email || !name || !password) {
  console.error(
    "TASKORA_EMAIL, TASKORA_NAME et TASKORA_PASSWORD sont obligatoires.",
  );
  process.exit(2);
}

const ALLOWED_ORIGINS = ["https://localhost", "capacitor://localhost"];
const ALLOWED_METHODS = "GET, HEAD, POST, PUT, PATCH, DELETE";
const ALLOWED_HEADERS =
  "Authorization, Content-Type, Idempotency-Key, If-Match, If-None-Match";
const EXPOSED_HEADERS = "ETag, Retry-After";

const user = { avatarColor: "#0f766e", email, id: 1, name };
// Forme d'un JWT avec « exp » : l'application écarte un jeton illisible ou expiré au redémarrage.
const encode = (value) =>
  Buffer.from(JSON.stringify(value)).toString("base64url");
const LIFETIME = Number(process.env.JETON_S ?? 3600);
const accessTokens = new Map();
// Une session par connexion : jeton présenté → jeton suivant, comme le contrat du lot 2.
const sessions = new Map();

function issueAccess(session) {
  const expiresAt = Date.now() + LIFETIME * 1000;
  const token = [
    encode({ alg: "RS256", typ: "JWT" }),
    encode({ exp: Math.floor(expiresAt / 1000) }),
    randomBytes(32).toString("base64url"),
  ].join(".");
  accessTokens.set(token, { expiresAt, session });
  return token;
}

function issueSession(session) {
  const refreshToken = randomBytes(32).toString("base64url");
  const refreshExpiresAt = new Date(Date.now() + 90 * 86400_000).toISOString();
  session.pending = refreshToken;
  sessions.set(refreshToken, session);
  return { refreshExpiresAt, refreshToken, token: issueAccess(session), user };
}

/** Jeton courant, ou précédent tant que son remplaçant n'a pas servi ; autre réemploi : session révoquée. */
function renew(refreshToken) {
  const session = sessions.get(refreshToken);
  if (!session || session.revoked) return null;
  if (refreshToken === session.pending) {
    session.current = refreshToken;
  } else if (refreshToken !== session.current) {
    session.revoked = true;
    return null;
  }
  return issueSession(session);
}

function isAuthenticated(request) {
  const token = /^Bearer (.+)$/.exec(request.headers.authorization ?? "")?.[1];
  const access = accessTokens.get(token);
  return !!access && !access.session?.revoked && access.expiresAt > Date.now();
}

function send(response, status, body) {
  response.writeHead(status, { "Content-Type": "application/json" });
  response.end(body === undefined ? undefined : JSON.stringify(body));
}

async function readJson(request) {
  let raw = "";
  for await (const chunk of request) {
    raw += chunk;
  }
  try {
    return JSON.parse(raw);
  } catch {
    return {};
  }
}

const etags = new Map(
  [...snapshots].map(([id, body]) => [
    id,
    `W/"${createHash("sha256").update(JSON.stringify(body)).digest("hex").slice(0, 32)}"`,
  ]),
);

function sendSnapshot(request, response, id) {
  const etag = etags.get(id);
  response.setHeader("Cache-Control", "private, no-cache");
  response.setHeader("ETag", etag);
  const weak = (value) => value.trim().replace(/^W\//, "");
  const known = (request.headers["if-none-match"] ?? "").split(",").map(weak);
  if (known.includes(weak(etag))) {
    response.writeHead(304);
    response.end();
  } else {
    send(response, 200, snapshots.get(id));
  }
}

/** Fichiers publics, comme nginx et le stockage : ni jeton ni en-tête CORS, plages acceptées. */
function sendFile(request, response, { bytes, mime }) {
  const range = /^bytes=0-(\d+)$/.exec(request.headers.range ?? "");
  const headers = { "Accept-Ranges": "bytes", "Content-Type": mime };
  if (range) {
    const end = Math.min(Number(range[1]), bytes.length - 1);
    headers["Content-Range"] = `bytes 0-${end}/${bytes.length}`;
    headers["Content-Length"] = end + 1;
    response.writeHead(206, headers);
    response.end(bytes.subarray(0, end + 1));
  } else {
    headers["Content-Length"] = bytes.length;
    response.writeHead(200, headers);
    response.end(bytes);
  }
}

async function handle(request, response) {
  const path = (request.url ?? "").split("?")[0];
  const origin = request.headers.origin;
  response.on("finish", () => {
    console.log(
      `${request.method} ${path} ${response.statusCode} origine=${origin ?? "-"}` +
        (request.headers.authorization ? " jeton=oui" : ""),
    );
  });

  if (path.startsWith("/api/") && ALLOWED_ORIGINS.includes(origin)) {
    response.setHeader("Access-Control-Allow-Origin", origin);
    response.setHeader("Access-Control-Expose-Headers", EXPOSED_HEADERS);
    response.setHeader("Vary", "Origin");
    if (
      request.method === "OPTIONS" &&
      request.headers["access-control-request-method"]
    ) {
      response.writeHead(204, {
        "Access-Control-Allow-Headers": ALLOWED_HEADERS,
        "Access-Control-Allow-Methods": ALLOWED_METHODS,
      });
      response.end();
      return;
    }
  }

  if (request.method === "POST" && path === "/api/auth/login") {
    const body = await readJson(request);
    if (body.email === email && body.password === password) {
      if (body.refresh === true) {
        send(response, 200, issueSession({ revoked: false }));
      } else {
        send(response, 200, { token: issueAccess(null), user });
      }
    } else {
      send(response, 401, { error: "Identifiants invalides." });
    }
  } else if (request.method === "POST" && path === "/api/auth/refresh") {
    const answer = renew((await readJson(request)).refreshToken);
    send(
      response,
      answer ? 200 : 401,
      answer ?? { code: 401, message: "Invalid refresh token" },
    );
  } else if (request.method === "POST" && path === "/api/auth/logout") {
    const session = sessions.get((await readJson(request)).refreshToken);
    if (session) session.revoked = true;
    response.writeHead(204);
    response.end();
  } else if (request.method === "GET" && path === "/api/health") {
    send(response, 200, { status: "ok" });
  } else if (request.method === "GET" && publicFiles.has(path)) {
    const file = publicFiles.get(path);
    if (file.location) {
      // Comme le stockage S3 : adresse signée, sur un autre chemin.
      response.writeHead(302, {
        Location: `${scheme}://${request.headers.host}${file.location}`,
      });
      response.end();
    } else {
      sendFile(request, response, file);
    }
  } else if (path.startsWith("/api/") && !isAuthenticated(request)) {
    send(response, 401, { code: 401, message: "Expired JWT Token" });
  } else if (request.method === "GET" && path === "/api/me") {
    send(response, 200, user);
  } else if (request.method === "GET" && path === "/api/boards") {
    send(response, 200, boards);
  } else {
    const [, kind, id, rest = ""] =
      /^\/api\/(boards|attachments)\/(\d+)(\/\w+)?$/.exec(path) ?? [];
    const snapshot = kind === "boards" ? snapshots.get(Number(id)) : undefined;
    const file =
      kind === "attachments" ? attachmentContent.get(Number(id)) : undefined;
    if (request.method === "GET" && snapshot && rest === "/snapshot") {
      sendSnapshot(request, response, Number(id));
    } else if (request.method === "GET" && snapshot && rest === "") {
      send(response, 200, snapshot.board);
    } else if (request.method === "GET" && file && rest === "/content") {
      sendFile(request, response, file);
    } else {
      send(response, 404, { error: "Ressource introuvable." });
    }
  }
}

const { TLS_CERT, TLS_KEY } = process.env;
const scheme = TLS_CERT && TLS_KEY ? "https" : "http";
const server =
  scheme === "https"
    ? createSecureServer(
        { cert: readFileSync(TLS_CERT), key: readFileSync(TLS_KEY) },
        handle,
      )
    : createServer(handle);
server.listen(
  Number(process.env.PORT ?? 8080),
  "127.0.0.1",
  function listening() {
    console.log(
      `serveur factice sur ${scheme}://127.0.0.1:${this.address().port}`,
    );
  },
);
