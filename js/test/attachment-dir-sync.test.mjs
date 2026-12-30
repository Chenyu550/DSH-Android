// Regression for patch 13 (issues #7, #99): saving an image fsyncs the directories it may have
// created, and only those. An ancestor the app uid cannot open (`/data/user/0` on Android) and a
// directory whose filesystem has no directory fsync (erofs `/` answers EINVAL) must not fail it;
// directories this uid does not own (`/data`, `/`) are never synced; a real I/O error still fails
// the save, and does not stick to the process.
// Usage: node js/test/attachment-dir-sync.test.mjs <stage>/node_modules/@deepseek-ai/dsh-attachment-local/lib/index.js
import { mkdirSync, chmodSync, rmSync, mkdtempSync, statSync } from "node:fs";
import fsp from "node:fs/promises";
import { syncBuiltinESMExports } from "node:module";
import { dirname, join, sep } from "node:path";
import { tmpdir } from "node:os";

const mod = process.argv[2];
Object.defineProperty(process, "platform", { value: "android" });

// Every directory fsync goes through fs/promises.open + FileHandle.sync: record them, inject errors.
const synced = []; let fault = () => undefined;
const realOpen = fsp.open;
fsp.open = async (path, ...rest) => {
	const handle = await realOpen(path, ...rest);
	if (statSync(path).isDirectory()) {
		const realSync = handle.sync.bind(handle);
		handle.sync = async () => {
			const code = fault(String(path));
			if (code) throw Object.assign(new Error(`${code}: injected, fsync`), { code });
			synced.push(String(path));
			return realSync();
		};
	}
	return handle;
};
syncBuiltinESMExports();
const { saveImageFile } = await import(mod);

const base = mkdtempSync(join(tmpdir(), "dsh-att-"));
const png = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==", "base64");
const limits = { maxImageBytes: 2e7, maxImagesPerMessage: 20, maxMessageImageBytes: 2e8, maxImagePixels: 64e6, maxImageDimension: 8192, mediaTypes: ["image/png", "image/jpeg"] };
const policy = { maxPixels: 4194304, maxDimension: 8192, maxBytes: 4194304 };
const save = (home) => saveImageFile(join(home, "attachments", "v1"), { name: "a.png", mediaType: "image/png", data: png }, limits, policy);
let failed = 0;
const check = (ok, what) => { console.log(`${ok ? "PASS" : "FAIL"} ${what}`); if (!ok) failed++; };
const within = (dir, top) => dir === top || dir.startsWith(top + sep);
/** The highest ancestor of `dir` this uid owns, as the patch computes it. */
function ownedTop(dir) {
	let level = dir;
	while (dirname(level) !== level && statSync(dirname(level)).uid === process.getuid()) level = dirname(level);
	return level;
}

const locked = join(base, "user0");
try {
	// 1. An unreadable ancestor (like /data/user/0: --x for the app uid) is skipped (#7).
	const home1 = join(locked, "app", "files", "dsh");
	mkdirSync(home1, { recursive: true }); chmodSync(locked, 0o311);
	try { await save(home1); check(true, "image saved under an unreadable ancestor"); }
	catch (e) { check(false, `unreadable ancestor: ${e.code} ${e.cause?.code ?? ""} ${e.message}`); }
	finally { chmodSync(locked, 0o755); }

	// 2. The durability walk stops at the highest directory this uid owns: never `/` or above (#99).
	synced.length = 0;
	const home2 = join(base, "b", "files", "dsh");
	await save(home2);
	const top = ownedTop(home2);
	const outside = synced.filter((d) => !within(d, top));
	check(top !== "/" && outside.length === 0, `no fsync above ${top} (outside: ${JSON.stringify(outside)})`);
	check(synced.includes(top) && synced.includes(dirname(home2)), "the owned ancestors of DSH_HOME are synced");

	// 3. Directories whose fsync is unsupported (EINVAL / EROFS / ENOTSUP) do not fail the save (#99).
	for (const code of ["EINVAL", "EROFS", "ENOTSUP"]) {
		const home = join(base, code, "files", "dsh");
		fault = () => code;
		try { await save(home); check(true, `image saved when every directory fsync answers ${code}`); }
		catch (e) { check(false, `${code}: ${e.code} ${e.cause?.code ?? ""} ${e.message}`); }
		finally { fault = () => undefined; }
	}

	// 4. A real I/O error still fails the save; the next save in the same process works again.
	const home4 = join(base, "eio", "files", "dsh");
	fault = (p) => (p === dirname(home4) ? "EIO" : undefined);
	try { await save(home4); check(false, "EIO on a directory fsync must fail the save"); }
	catch (e) { check((e.cause?.code ?? e.code) === "EIO", `EIO fails the save (${e.code}/${e.cause?.code})`); }
	fault = () => undefined;
	try { await save(home4); check(true, "the next save after a failed one succeeds"); }
	catch (e) { check(false, `after EIO: ${e.code} ${e.cause?.code ?? ""} ${e.message}`); }
} finally {
	chmodSync(locked, 0o755);
	rmSync(base, { recursive: true, force: true });
}
process.exitCode = failed ? 1 : 0;
