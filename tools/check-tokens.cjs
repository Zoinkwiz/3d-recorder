// Developer check only. Run from the repo root with Node 20 or newer.
const fs = require("node:fs");
const path = require("node:path");
const { getEncoding } = require("js-tiktoken");

const root = path.resolve(__dirname, "..", "src", "main", "java");
const files = fs.readdirSync(root, { recursive: true })
	.filter(name => name.endsWith(".java"))
	.map(name => fs.readFileSync(path.join(root, name), "utf8"));

if (!files.length) throw new Error("No production Java sources found");
const budget = 200_000;
const reserve = 10_000;

for (const encoding of ["cl100k_base", "o200k_base"]) {
	const tokenizer = getEncoding(encoding);
	const size = source => tokenizer.encode(source, [], []).length;
	const total = files.reduce((sum, source) => sum + size(source), 0);
	console.log(encoding, files.length, "files including comments and notices,", total, "tokens,", budget - total, "remaining");
	if (total > budget - reserve) {
		console.error(encoding, "exceeds the local target by", total - (budget - reserve),
			"tokens. Keep", reserve, "tokens free for auto-review.");
		process.exitCode = 1;
	}
}
