import * as esbuild from "esbuild";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";

const rootDir = resolve(import.meta.dirname, "..");
const testsDir = resolve(rootDir, "tests");
const tempOutDir = mkdtempSync(join(tmpdir(), "mlt-tests-"));

try {
  const testFiles = readdirSync(testsDir)
    .filter((file) => file.endsWith(".test.ts"))
    .map((file) => resolve(testsDir, file));

  if (testFiles.length === 0) {
    console.log("Nenhum arquivo de teste encontrado.");
    process.exit(0);
  }

  await esbuild.build({
    entryPoints: testFiles,
    outdir: tempOutDir,
    bundle: true,
    format: "esm",
    platform: "node",
    target: ["node22"],
    outExtension: { ".js": ".mjs" },
  });

  const compiledTests = readdirSync(tempOutDir)
    .filter((file) => file.endsWith(".mjs"))
    .map((file) => join(tempOutDir, file));

  const result = spawnSync(process.execPath, ["--test", ...compiledTests], {
    stdio: "inherit",
  });

  process.exit(result.status ?? 1);
} finally {
  rmSync(tempOutDir, { recursive: true, force: true });
}
