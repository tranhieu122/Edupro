import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';

const cssDir = resolve('src/main/resources/static/css');
const manifest = join(cssDir, 'style.imports.css');
const output = join(cssDir, 'style.css');
const entry = readFileSync(manifest, 'utf8').replace(/\r\n/g, '\n');
const importPattern = /^@import url\("(\.\/[^"\n]+)"\);\s*$/gm;
const bundle = entry.replace(importPattern, (_line, relativePath) => {
    const source = resolve(dirname(manifest), relativePath);
    if (!source.startsWith(cssDir + '\\') && !source.startsWith(cssDir + '/')) {
        throw new Error(`CSS import escapes static/css: ${relativePath}`);
    }
    return `\n/* ${relativePath} */\n${readFileSync(source, 'utf8').replace(/\r\n/g, '\n')}\n`;
}).replace(/[ \t]+$/gm, '').replace(/\s*$/, '\n');

if (process.argv.includes('--check')) {
    if (readFileSync(output, 'utf8') !== bundle) {
        throw new Error('style.css is stale; run node scripts/build-css.mjs');
    }
} else {
    writeFileSync(output, bundle, 'utf8');
    console.log(`Bundled CSS: ${Buffer.byteLength(bundle)} bytes`);
}
