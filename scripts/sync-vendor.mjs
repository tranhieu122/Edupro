import { copyFileSync, cpSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';

const files = [
  ['node_modules/gsap/dist/gsap.min.js', 'src/main/resources/static/js/vendor/gsap.min.js'],
  ['node_modules/gsap/dist/ScrollTrigger.min.js', 'src/main/resources/static/js/vendor/ScrollTrigger.min.js'],
  ['node_modules/three/build/three.module.min.js', 'src/main/resources/static/js/vendor/three.module.min.js'],
  ['node_modules/three/build/three.core.min.js', 'src/main/resources/static/js/vendor/three.core.min.js'],
  ['node_modules/lucide/dist/umd/lucide.min.js', 'src/main/resources/static/js/vendor/lucide.min.js'],
  ['node_modules/mermaid/dist/mermaid.min.js', 'src/main/resources/static/js/vendor/mermaid.min.js'],
  ['node_modules/marked/lib/marked.esm.js', 'src/main/resources/static/js/vendor/marked.esm.js'],
  ['node_modules/katex/dist/katex.min.js', 'src/main/resources/static/js/vendor/katex.min.js'],
  ['node_modules/katex/LICENSE', 'src/main/resources/static/js/vendor/KATEX-LICENSE.txt'],
  ['node_modules/katex/dist/katex-swap.min.css', 'src/main/resources/static/css/vendor/katex/katex.min.css'],
  ['node_modules/monaco-editor/LICENSE', 'src/main/resources/static/js/vendor/MONACO-LICENSE.txt']
];

for (const fontFile of readdirSync(resolve('node_modules/katex/dist/fonts'))) {
  if (fontFile.endsWith('.woff2')) {
    files.push([
      `node_modules/katex/dist/fonts/${fontFile}`,
      `src/main/resources/static/css/vendor/katex/fonts/${fontFile}`
    ]);
  }
}

const fontWeights = [400, 500, 600, 700, 800];
for (const subset of ['latin', 'vietnamese']) {
  for (const weight of fontWeights) {
    const fileName = `be-vietnam-pro-${subset}-${weight}-normal.woff2`;
    files.push([
      `node_modules/@fontsource/be-vietnam-pro/files/${fileName}`,
      `src/main/resources/static/css/fonts/be-vietnam-pro/${fileName}`
    ]);
  }
}

for (const [src, dest] of files) {
  const from = resolve(src);
  const to = resolve(dest);
  mkdirSync(dirname(to), { recursive: true });
  copyFileSync(from, to);
}

// Copy Three.js addons with bare 'three' specifier rewritten to local vendor ESM
const threeAddons = [
  ['node_modules/three/examples/jsm/controls/OrbitControls.js', 'src/main/resources/static/js/vendor/OrbitControls.js'],
  ['node_modules/three/examples/jsm/loaders/GLTFLoader.js', 'src/main/resources/static/js/vendor/GLTFLoader.js'],
  ['node_modules/three/examples/jsm/environments/RoomEnvironment.js', 'src/main/resources/static/js/vendor/RoomEnvironment.js'],
  ['node_modules/three/examples/jsm/utils/BufferGeometryUtils.js', 'src/main/resources/static/js/vendor/BufferGeometryUtils.js']
];

for (const [src, dest] of threeAddons) {
  const from = resolve(src);
  const to = resolve(dest);
  mkdirSync(dirname(to), { recursive: true });
  const content = readFileSync(from, 'utf8')
    .replace(/from\s+['"]three['"]/g, "from './three.module.min.js'")
    .replace(/from\s+['"]\.\.\/utils\/BufferGeometryUtils\.js['"]/g, "from './BufferGeometryUtils.js'");
  writeFileSync(to, content, 'utf8');
}

// Copy Monaco Editor local AMD bundle (lazy-loaded only when user opens Edit / Diff mode)
cpSync(resolve('node_modules/monaco-editor/min/vs'), resolve('src/main/resources/static/js/vendor/monaco/vs'), { recursive: true, force: true });

console.log(`Synced ${files.length + threeAddons.length} local vendor, Three.js addon, font assets + Monaco Editor AMD bundle.`);
