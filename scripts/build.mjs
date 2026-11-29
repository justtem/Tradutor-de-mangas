import * as esbuild from "esbuild";
import { cpSync, mkdirSync, rmSync } from "node:fs";
import { resolve } from "node:path";

const rootDir = resolve(import.meta.dirname, "..");
const distDir = resolve(rootDir, "dist");
const isWatch = process.argv.includes("--watch");

const staticFiles = [
  ["manifest.json", "manifest.json"],
  ["icons/icon.svg", "icons/icon.svg"],
  ["src/options/options.html", "options/options.html"],
  ["src/options/options.css", "options/options.css"],
];

function copyStaticAssets() {
  for (const [fromRelative, toRelative] of staticFiles) {
    const fromPath = resolve(rootDir, fromRelative);
    const toPath = resolve(distDir, toRelative);
    mkdirSync(resolve(toPath, ".."), { recursive: true });
    cpSync(fromPath, toPath);
  }
}

/** @type {import("esbuild").BuildOptions} */
const buildOptions = {
  entryPoints: {
    "background/index": resolve(rootDir, "src/background/index.ts"),
    "content/index": resolve(rootDir, "src/content/index.ts"),
    "options/options": resolve(rootDir, "src/options/options.ts"),
  },
  outdir: distDir,
  bundle: true,
  format: "iife",
  platform: "browser",
  target: ["firefox121"],
  sourcemap: false,
  minify: false,
  logLevel: "info",
};

async function runBuild() {
  rmSync(distDir, { recursive: true, force: true });
  mkdirSync(distDir, { recursive: true });
  copyStaticAssets();

  if (isWatch) {
    const ctx = await esbuild.context(buildOptions);
    await ctx.watch();
    console.log("Observando alterações em src/...");
    return;
  }

  await esbuild.build(buildOptions);
  console.log("Build concluído em dist/ (pronto para Firefox Desktop e Android).");
}

runBuild().catch((error) => {
  console.error("Falha ao compilar a extensão:", error instanceof Error ? error.message : String(error));
  process.exit(1);
});
