"use strict";

const fs = require("fs");
const path = require("path");
const express = require("express");

if (typeof process.loadEnvFile === "function") {
  try {
    process.loadEnvFile(path.join(__dirname, ".env"));
  } catch (_) {}
}

const sendCodeHandler = require("./api/customer-phone/send-code");
const verifyCodeHandler = require("./api/customer-phone/verify-code");

const app = express();
const PORT = Number(process.env.PORT) || 3000;
const HOST = "0.0.0.0";
const ROOT_DIR = __dirname;

app.disable("x-powered-by");

// Match vercel.json cache headers
app.use((req, res, next) => {
  res.setHeader("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0");
  res.setHeader("Pragma", "no-cache");
  res.setHeader("Expires", "0");
  next();
});

// Parse JSON bodies for API routes (matches Vercel req.body behavior)
app.use("/api", express.json({ limit: "64kb" }));
app.use("/api", (err, req, res, next) => {
  if (err && err.type === "entity.parse.failed") {
    return res.status(400).json({ error: "Invalid request body." });
  }
  if (err && err.type === "entity.too.large") {
    return res.status(413).json({ error: "Request is too large." });
  }
  next(err);
});

// API routes migrated from Vercel serverless functions
app.all("/api/customer-phone/send-code", sendCodeHandler);
app.all("/api/customer-phone/send-code.js", sendCodeHandler);
app.all("/api/customer-phone/verify-code", verifyCodeHandler);
app.all("/api/customer-phone/verify-code.js", verifyCodeHandler);

// Block unknown /api routes from falling through to static files
app.use("/api", (req, res) => {
  res.status(404).json({ error: "API route not found." });
});

// Protect server-side files, SQL migrations, and configs from static download
const BLOCKED_PREFIXES = ["/lib/", "/supabase/", "/node_modules/", "/android/"];
const BLOCKED_EXACT = new Set([
  "/server.js",
  "/package.json",
  "/package-lock.json",
  "/vercel.json"
]);
app.use((req, res, next) => {
  const reqPath = req.path.toLowerCase();
  if (
    BLOCKED_PREFIXES.some((prefix) => reqPath === prefix.slice(0, -1) || reqPath.startsWith(prefix)) ||
    BLOCKED_EXACT.has(reqPath) ||
    reqPath.startsWith("/.env") ||
    reqPath.endsWith(".sql")
  ) {
    return res.status(404).send("Not found");
  }
  next();
});

// Explicit rewrites from vercel.json (supporting optional trailing slashes)
const REWRITES = {
  "/app": "app.html",
  "/app/": "app.html",
  "/admin": "admin.html",
  "/admin/": "admin.html",
  "/contractor": "contractor.html",
  "/contractor/": "contractor.html",
  "/customer": "customer.html",
  "/customer/": "customer.html",
  "/customer-chat": "customer-chat.html",
  "/customer-chat/": "customer-chat.html",
  "/browse-jobs": "browse-jobs.html",
  "/browse-jobs/": "browse-jobs.html",
  "/map-view": "map-view.html",
  "/map-view/": "map-view.html"
};

app.use((req, res, next) => {
  if (req.method !== "GET" && req.method !== "HEAD") return next();
  const targetFile = REWRITES[req.path];
  if (targetFile) {
    return res.sendFile(path.join(ROOT_DIR, targetFile));
  }
  // Support trailing-slash clean URLs for any other root .html file (e.g., /home/)
  if (req.path.length > 1 && req.path.endsWith("/")) {
    const cleanName = req.path.slice(1, -1);
    if (!cleanName.includes("/") && !cleanName.includes("..")) {
      const htmlPath = path.join(ROOT_DIR, `${cleanName}.html`);
      if (fs.existsSync(htmlPath)) {
        return res.sendFile(htmlPath);
      }
    }
  }
  next();
});

// Serve static assets, .well-known/assetlinks.json, and clean .html extensions
app.use(
  express.static(ROOT_DIR, {
    extensions: ["html"],
    index: "index.html",
    dotfiles: "allow",
    etag: false,
    lastModified: false
  })
);

app.use((req, res) => {
  res.status(404).send("Not found");
});

app.listen(PORT, HOST, () => {
  console.log(`ZELPX server listening on http://${HOST}:${PORT}`);
});
