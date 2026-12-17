// Fills in "out" for every case in editing.json by running the desktop's own
// src/AlibiEditing.js, so the Android port (android/.../EditingTest.kt) and the
// desktop (tests/vault_tests.cpp, editingVectors) are held to the same answers.
// Run after adding cases: node tests/vectors/fill-expected.mjs
// Then read the diff: an answer that looks wrong is a bug in the desktop code.
import fs from "node:fs";
import vm from "node:vm";

const here = new URL(".", import.meta.url).pathname;
const source = fs.readFileSync(here + "../../src/AlibiEditing.js", "utf8").replace(/^\.pragma library$/m, "");
const context = {};
vm.createContext(context);
vm.runInContext(source, context);

// toggleWrap, through the stand-in editor both test suites use.
vm.runInContext(fs.readFileSync(here + "../../src/EditorMutations.js", "utf8").replace(/^\.pragma library$/m, ""), context);
vm.runInContext(fs.readFileSync(here + "toggle-wrap-on.js", "utf8"), context);

const file = here + "editing.json";
const cases = JSON.parse(fs.readFileSync(file, "utf8"));
for (const c of cases) {
    const result = context[c.fn](...c.args);
    c.out = result === undefined ? null : JSON.parse(JSON.stringify(result));
}
fs.writeFileSync(file, "[\n" + cases.map(c => "  " + JSON.stringify(c)).join(",\n") + "\n]\n");
console.log(`${cases.length} cases`);
