import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';

const cssDir = resolve('src/main/resources/static/css');
const manifest = join(cssDir, 'style.imports.css');
const output = join(cssDir, 'style.css');
const entry = readFileSync(manifest, 'utf8').replace(/\r\n/g, '\n');
const importPattern = /^@import url\("(\.\/[^"\n]+)"\);\s*$/gm;
function minifyCss(css) {
    // Preserve quoted strings & data URIs while stripping comments and redundant whitespace.
    const strings = [];
    const masked = css
        .replace(/("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')/g, (match) => {
            const idx = strings.push(match) - 1;
            return `__CSS_STR_${idx}__`;
        })
        .replace(/\/\*[\s\S]*?\*\//g, '')
        .replace(/\s+/g, ' ')
        .replace(/\s*([{};,>~])\s*/g, '$1')
        .replace(/:\s+/g, ':')
        .replace(/;}/g, '}')
        // Restore required space after media query / logical keywords (and/or/not/only) before '('
        .replace(/\b(and|or|not|only)\(/gi, '$1 (')
        .trim();
    return masked.replace(/__CSS_STR_(\d+)__/g, (_m, idx) => strings[Number(idx)]) + '\n';
}

const bundle = entry.replace(importPattern, (_line, relativePath) => {
    const source = resolve(dirname(manifest), relativePath);
    if (!source.startsWith(cssDir + '\\') && !source.startsWith(cssDir + '/')) {
        throw new Error(`CSS import escapes static/css: ${relativePath}`);
    }
    const minified = minifyCss(readFileSync(source, 'utf8').replace(/\r\n/g, '\n')).trimEnd();
    return `/* ${relativePath} */\n${minified}\n`;
}).replace(/^\s+/, '');

if (process.argv.includes('--check')) {
    if (readFileSync(output, 'utf8') !== bundle) {
        throw new Error('style.css is stale; run node scripts/build-css.mjs');
    }
} else {
    writeFileSync(output, bundle, 'utf8');
    console.log(`Bundled CSS: ${Buffer.byteLength(bundle)} bytes`);
}
